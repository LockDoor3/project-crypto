package com.sss.projectecrypto.economy;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.EnumMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.zip.CRC32;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;

/** World-scoped USDT journal. Run opening, mutations and closing on the storage worker. */
public final class UsdtLedger implements AutoCloseable {
    private static final int MAGIC = 0x50454331; // PEC1
    private static final int HEADER_SIZE = 3 * Integer.BYTES;
    private static final int MAX_RECORD_SIZE = 512;
    static final int HISTORY_LIMIT = 1000;
    private static final Duration MINUTE = Duration.ofMinutes(1);
    private static final Duration HOUR = Duration.ofHours(1);

    public enum Operation { SET, GIVE, TAKE, TRANSFER, PAYOUT, BUY_USDT, SELL_USDT, COMMIT_EMC, ABORT_EMC,
        CHAT_DELIVERED, SPOT_BUY, SPOT_SELL, SPOT_LIMIT, SPOT_ORDER, SPOT_CANCEL, SPOT_PEAK,
        FUT_OPEN, FUT_INCREASE, FUT_MARGIN, FUT_CLOSE, FUT_AUTO_CLOSE, FUT_LIQUIDATE, FUT_PROTECT,
        FUT_TRAIL, FUT_LIMIT, FUT_CANCEL_LIMIT, FUT_FILL_LIMIT, SPOT_TRANSFER }

    public record Balance(BigDecimal available, BigDecimal pending) {
        private static final Balance EMPTY = new Balance(BigDecimal.ZERO, BigDecimal.ZERO);

        private Balance credit(BigDecimal amount) {
            BigDecimal next = available.add(amount);
            if (next.compareTo(ExchangeRates.MAX_USDT) > 0) {
                throw new IllegalArgumentException("USDT balance limit exceeded");
            }
            return new Balance(next, pending);
        }

        private Balance fill(BigDecimal next) {
            BigDecimal moved = pending.min(ExchangeRates.MAX_USDT.subtract(next));
            return new Balance(next.add(moved), pending.subtract(moved));
        }

        private Balance debit(BigDecimal amount) {
            if (available.compareTo(amount) < 0) {
                throw new IllegalArgumentException("Insufficient available USDT");
            }
            return fill(available.subtract(amount));
        }
    }

    public record Entry(UUID id, Instant time, Operation operation, UUID player, UUID other, BigDecimal amount,
                        String details) {
        public Entry(UUID id, Instant time, Operation operation, UUID player, UUID other, BigDecimal amount) {
            this(id, time, operation, player, other, amount, null);
        }
    }

    private record Change(Entry entry, Balance first, Balance second, FuturesBook.Update futures) {
        Change(Entry entry, Balance first, Balance second) {
            this(entry, first, second, null);
        }
    }

    private final FileChannel journal;
    private final FileLock lock;
    private final Clock clock;
    private final Map<UUID, Balance> balances = new HashMap<>();
    private final Map<UUID, TradingStats> statistics = new HashMap<>();
    record HistoryRow(Entry entry, boolean alternate, MarketAsset asset, BigDecimal turnover, BigDecimal signedQuantity) {}

    private final Map<UUID, ArrayDeque<HistoryRow>> history = new HashMap<>();
    private final Map<UUID, BigDecimal> historyProfit = new HashMap<>();
    private final Map<UUID, Entry> entries = new HashMap<>();
    private final Map<UUID, LinkedHashMap<UUID, Entry>> unreadTransfers = new HashMap<>();
    private final Map<UUID, EnumMap<MarketAsset, BigDecimal>> spotHoldings = new HashMap<>();
    private final Map<MarketAsset, BigDecimal> spotTotals = new EnumMap<>(MarketAsset.class);
    private final Map<MarketAsset, BigDecimal> spotLimits = new EnumMap<>(MarketAsset.class);
    private final Map<UUID, LinkedHashMap<UUID, SpotOrder>> playerOrders = new HashMap<>();
    private final Map<MarketAsset, LinkedHashMap<UUID, SpotOrder>> marketOrders = new EnumMap<>(MarketAsset.class);
    private final FuturesBook futures = new FuturesBook();
    private final Map<UUID, Entry> prepared = new HashMap<>();
    private final Map<UUID, UUID> committedMarkers = new HashMap<>();
    private final Map<UUID, Entry> decisions = new HashMap<>();
    private final Map<UUID, ArrayDeque<Instant>> userOperations = new HashMap<>();
    private boolean unusable;

    public UsdtLedger(Path path) throws IOException {
        this(path, Clock.systemUTC());
    }

    UsdtLedger(Path path, Clock clock) throws IOException {
        this.clock = clock;
        journal = FileChannel.open(path, CREATE, READ, WRITE);
        try {
            lock = journal.tryLock();
            if (lock == null) {
                throw new IOException("Exchange journal is already locked");
            }
            replay();
            for (var iterator = userOperations.values().iterator(); iterator.hasNext();) {
                ArrayDeque<Instant> timestamps = iterator.next();
                expire(timestamps, clock.instant());
                if (timestamps.isEmpty()) {
                    iterator.remove();
                }
            }
        } catch (IOException | RuntimeException error) {
            try {
                journal.close();
            } catch (IOException closeError) {
                error.addSuppressed(closeError);
            }
            throw error;
        }
    }

    public synchronized Balance balance(UUID player) {
        ensureReadable();
        return balances.getOrDefault(player, Balance.EMPTY);
    }

    public synchronized List<Entry> history(UUID player, int offset, int limit) {
        return history(player, offset, limit, entry -> true);
    }

    synchronized List<Entry> history(UUID player, int offset, int limit, java.util.function.Predicate<Entry> filter) {
        return historyRows(player, offset, limit, filter).stream().map(HistoryRow::entry).toList();
    }

    synchronized List<HistoryRow> historyRows(UUID player, int offset, int limit, java.util.function.Predicate<Entry> filter) {
        ensureReadable();
        if (offset < 0 || limit < 1 || limit > HISTORY_LIMIT) {
            throw new IllegalArgumentException("Invalid history page");
        }
        ArrayDeque<HistoryRow> available = history.get(player);
        return available == null ? List.of() : available.stream().filter(row -> filter.test(row.entry())).skip(offset).limit(limit).toList();
    }

    synchronized BigDecimal historyProfit(UUID entry) { return historyProfit.get(entry); }

    synchronized TradingStats.View stats(UUID player) {
        ensureReadable();
        var values = statistics.get(player);
        return values == null ? new TradingStats().view() : values.view();
    }

    synchronized BigDecimal spotCostBasis(UUID player, MarketAsset asset) {
        ensureReadable();
        var values = statistics.get(player);
        return values == null ? BigDecimal.ZERO : values.costBasis(asset);
    }

    private void ensureReadable() {
        if (unusable || !journal.isOpen()) {
            throw new IllegalStateException("Exchange journal is unavailable");
        }
    }

    public synchronized boolean apply(UUID id, Operation operation, UUID player, UUID other, BigDecimal amount)
            throws IOException {
        if (operation.ordinal() >= Operation.BUY_USDT.ordinal()) {
            throw new IllegalArgumentException("EMC transactions require a player checkpoint");
        }
        if (unusable || !journal.isOpen()) {
            throw new IOException("Exchange journal is unavailable");
        }
        Entry entry = new Entry(Objects.requireNonNull(id), clock.instant(), Objects.requireNonNull(operation),
                Objects.requireNonNull(player), other, normalize(operation, amount));
        return record(entry);
    }

    synchronized boolean transfer(UUID id, UUID sender, String senderName, UUID recipient, String recipientName,
                                  MarketAsset asset, BigDecimal amount, BigDecimal price) throws IOException {
        var operation = asset == null ? Operation.TRANSFER : Operation.SPOT_TRANSFER;
        BigDecimal gross = normalize(operation, amount);
        var details = new TransferRecord(asset, senderName, recipientName, TransferTerms.of(gross, asset).fee(), price);
        return record(new Entry(id, clock.instant(), operation, sender, recipient, gross, details.encode()));
    }

    synchronized boolean transferAsset(UUID id, UUID sender, UUID recipient, MarketAsset asset, BigDecimal amount)
            throws IOException {
        return record(new Entry(id, clock.instant(), Operation.SPOT_TRANSFER, sender, recipient,
                tokenQuantity(amount, false).setScale(8), asset.name()));
    }

    public synchronized BigDecimal spotBalance(UUID player, MarketAsset asset) {
        ensureReadable();
        var holdings = spotHoldings.get(player);
        return holdings == null ? BigDecimal.ZERO : holdings.getOrDefault(asset, BigDecimal.ZERO);
    }

    synchronized BigDecimal serverSpotHoldings(MarketAsset asset) {
        ensureReadable();
        return spotTotals.getOrDefault(asset, BigDecimal.ZERO);
    }

    synchronized BigDecimal availableSpotSupply(MarketAsset asset, BigDecimal circulating) {
        ensureReadable();
        BigDecimal limit = spotLimits.getOrDefault(asset, circulating);
        return limit == null ? null : limit.subtract(serverSpotHoldings(asset)).max(BigDecimal.ZERO);
    }

    synchronized BigDecimal freeUsdt(UUID player) {
        return balance(player).available().subtract(reservedUsdt(player, null));
    }

    synchronized List<FuturesPosition> futuresPositions(UUID owner) {
        ensureReadable();
        return futures.positions(owner);
    }

    synchronized List<FuturesBook.Limit> futuresLimits(UUID owner) {
        ensureReadable();
        return futures.limits(owner);
    }

    synchronized FuturesPosition futuresPosition(UUID owner, UUID id) {
        ensureReadable();
        return futures.position(owner, id);
    }

    synchronized FuturesBook.Limit futuresLimit(UUID owner, UUID id) {
        ensureReadable();
        return futures.limit(owner, id);
    }

    synchronized FuturesPosition openFuture(UUID owner, UUID id, MarketAsset asset, FuturesPosition.Side side,
                                            int leverage, BigDecimal margin, BigDecimal lastPrice) throws IOException {
        return openFuture(owner, id, asset, side, leverage, margin, lastPrice, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    synchronized FuturesPosition openFuture(UUID owner, UUID id, MarketAsset asset, FuturesPosition.Side side,
                                            int leverage, BigDecimal margin, BigDecimal lastPrice, BigDecimal stop,
                                            BigDecimal take) throws IOException {
        record(futureEntry(id, owner, Operation.FUT_OPEN, margin, id, asset, side, leverage, lastPrice, stop, take));
        return futures.position(owner, id);
    }

    synchronized FuturesPosition increaseFuture(UUID owner, UUID id, BigDecimal amount, BigDecimal lastPrice)
            throws IOException {
        record(futureEntry(UUID.randomUUID(), owner, Operation.FUT_INCREASE, amount, id, lastPrice));
        return futures.position(owner, id);
    }

    synchronized FuturesPosition addFutureMargin(UUID owner, UUID id, BigDecimal amount) throws IOException {
        record(futureEntry(UUID.randomUUID(), owner, Operation.FUT_MARGIN, amount, id));
        return futures.position(owner, id);
    }

    synchronized void protectFuture(UUID owner, UUID id, FuturesPosition.Rule rule, BigDecimal threshold,
                                    BigDecimal mark) throws IOException {
        record(futureEntry(UUID.randomUUID(), owner, Operation.FUT_PROTECT, BigDecimal.ZERO, id, rule, mark, threshold));
    }

    synchronized void saveFutureLimit(FuturesBook.Limit limit) throws IOException {
        record(futureEntry(UUID.randomUUID(), limit.owner(), Operation.FUT_LIMIT, limit.margin(), limit.id(),
                limit.asset(), limit.side(), limit.leverage(), limit.price(), limit.protection().stop(), limit.protection().take()));
    }

    synchronized void cancelFutureLimit(UUID owner, UUID id) throws IOException {
        record(futureEntry(UUID.randomUUID(), owner, Operation.FUT_CANCEL_LIMIT, BigDecimal.ZERO, id));
    }

    synchronized Entry closeFuture(UUID owner, UUID id, BigDecimal lastPrice, BigDecimal mark) throws IOException {
        FuturesPosition position = futures.position(owner, id);
        return settleFuture(position, position.liquidatable(mark) ? Operation.FUT_LIQUIDATE : Operation.FUT_CLOSE,
                position.liquidatable(mark) ? mark : lastPrice);
    }

    private Entry settleFuture(FuturesPosition position, Operation operation, BigDecimal price) throws IOException {
        return settleFuture(position, operation, price, null);
    }

    private Entry settleFuture(FuturesPosition position, Operation operation, BigDecimal price, FuturesPosition.Rule reason)
            throws IOException {
        BigDecimal payout = operation == Operation.FUT_LIQUIDATE ? BigDecimal.ZERO : position.payout(price);
        Entry entry = reason == null ? futureEntry(UUID.randomUUID(), position.owner(), operation, payout, position.id(), price)
                : futureEntry(UUID.randomUUID(), position.owner(), operation, payout, position.id(), price, reason);
        record(entry);
        return entry;
    }

    synchronized List<Entry> processFutures(MarketAsset asset, java.util.function.Supplier<BigDecimal> markPrice,
                                           java.util.function.Supplier<BigDecimal> lastPrice) throws IOException {
        var results = new java.util.ArrayList<Entry>();
        for (FuturesPosition position : futures.positions(asset)) {
            BigDecimal mark = markPrice.get();
            if (mark == null) {
                break;
            }
            var protection = position.triggeredRule(mark);
            if (position.liquidatable(mark)) {
                results.add(settleFuture(position, Operation.FUT_LIQUIDATE, mark));
            } else if (protection != null) {
                BigDecimal last = lastPrice.get();
                if (last != null && !prepared.containsKey(position.owner())) {
                    results.add(settleFuture(position, Operation.FUT_AUTO_CLOSE, last, protection));
                }
            } else if (position.advancesTrail(mark)) {
                record(futureEntry(UUID.randomUUID(), position.owner(), Operation.FUT_TRAIL, BigDecimal.ZERO,
                        position.id(), mark));
            }
        }
        for (FuturesBook.Limit limit : futures.limits(asset)) {
            BigDecimal mark = markPrice.get();
            BigDecimal last = lastPrice.get();
            if (mark == null || last == null) {
                break;
            }
            if (!limit.executable(last) || prepared.containsKey(limit.owner()) || !futures.hasPositionSpace(limit.owner())) {
                continue;
            }
            var preview = FuturesPosition.open(limit.id(), limit.owner(), limit.asset(), limit.side(), limit.leverage(),
                    limit.margin(), last);
            try {
                preview = limit.protection().apply(preview);
            } catch (IllegalArgumentException invalidProtection) {
                continue;
            }
            if (!preview.liquidatable(mark) && !preview.protectedExit(mark)) {
                Entry fill = futureEntry(UUID.randomUUID(), limit.owner(), Operation.FUT_FILL_LIMIT, limit.margin(),
                        limit.id(), last);
                record(fill);
                results.add(fill);
            }
        }
        return results;
    }

    private Entry futureEntry(UUID event, UUID owner, Operation operation, BigDecimal amount, Object... details) {
        String payload = java.util.Arrays.stream(details).map(detail -> detail instanceof BigDecimal decimal
                ? decimal.stripTrailingZeros().toPlainString() : detail.toString())
                .collect(java.util.stream.Collectors.joining(":"));
        return new Entry(event, clock.instant(), operation, owner, null, normalize(operation, amount), payload);
    }

    private static boolean isFutures(Operation operation) {
        return operation.ordinal() >= Operation.FUT_OPEN.ordinal() && operation.ordinal() <= Operation.FUT_FILL_LIMIT.ordinal();
    }

    private static boolean futuresUserOperation(Operation operation) {
        return switch (operation) {
            case FUT_OPEN, FUT_INCREASE, FUT_MARGIN, FUT_CLOSE, FUT_PROTECT, FUT_LIMIT, FUT_CANCEL_LIMIT -> true;
            default -> false;
        };
    }

    synchronized BigDecimal freeTokens(UUID player, MarketAsset asset) {
        return spotBalance(player, asset).subtract(reservedTokens(player, asset, null));
    }

    synchronized SpotOrder spotOrder(UUID owner, UUID id) {
        ensureReadable();
        return requireOrder(owner, id);
    }

    synchronized void requireSpotSupply(MarketAsset asset, BigDecimal quantity, BigDecimal circulating) {
        BigDecimal available = availableSpotSupply(asset, circulating);
        if (available == null || quantity.compareTo(available) > 0) {
            throw new IllegalArgumentException("Spot asset supply limit exceeded or unknown");
        }
    }

    synchronized boolean hasFuturePositionSpace(UUID owner) {
        return futures.hasPositionSpace(owner);
    }

    synchronized int freeOrderSlots(UUID owner) {
        return futures.orderSlots(owner, spotOrders(owner).size());
    }

    synchronized void setSpotLimit(UUID id, UUID administrator, MarketAsset asset, BigDecimal limit) throws IOException {
        record(new Entry(id, clock.instant(), Operation.SPOT_LIMIT, administrator, null,
                tokenQuantity(limit, true), asset.name()));
    }

    synchronized BigDecimal spotTrade(UUID id, UUID player, MarketAsset asset, boolean buy, BigDecimal quantity,
                                     BigDecimal price, BigDecimal circulating) throws IOException {
        return spotTrade(id, player, asset, buy, quantity, price, circulating, null);
    }

    private BigDecimal spotTrade(UUID id, UUID player, MarketAsset asset, boolean buy, BigDecimal quantity,
                                 BigDecimal price, BigDecimal circulating, UUID order) throws IOException {
        BigDecimal tokens = tokenQuantity(quantity, false);
        BigDecimal value = tokens.multiply(price);
        if (value.compareTo(BigDecimal.valueOf(5)) < 0) {
            throw new IllegalArgumentException("Spot trade minimum is 5 USDT");
        }
        BigDecimal settlement = value.setScale(8, buy ? RoundingMode.CEILING : RoundingMode.FLOOR);
        Operation operation = buy ? Operation.SPOT_BUY : Operation.SPOT_SELL;
        Entry entry = new Entry(id, clock.instant(), operation, player, null, normalize(operation, settlement),
                asset.name() + ":" + tokens.toPlainString() + (order == null ? "" : ":" + order));
        if (buy && !entries.containsKey(id)) {
            requireSpotSupply(asset, tokens, circulating);
        }
        record(entry);
        return settlement;
    }

    synchronized List<SpotOrder> spotOrders(UUID player) {
        ensureReadable();
        var owned = playerOrders.get(player);
        return owned == null ? List.of() : List.copyOf(owned.values());
    }

    synchronized void saveSpotOrder(SpotOrder order) throws IOException {
        record(new Entry(UUID.randomUUID(), clock.instant(), Operation.SPOT_ORDER, order.owner(), null,
                tokenQuantity(order.quantity(), false), order.journalDetails()));
    }

    synchronized void cancelSpotOrder(UUID player, UUID id) throws IOException {
        record(new Entry(UUID.randomUUID(), clock.instant(), Operation.SPOT_CANCEL, player, null,
                BigDecimal.ZERO, id.toString()));
    }

    synchronized void processSpotOrders(MarketAsset asset, BigDecimal price, BigDecimal circulating) throws IOException {
        processSpotOrders(asset, () -> price, circulating);
    }

    synchronized List<Entry> processSpotOrders(MarketAsset asset, java.util.function.Supplier<BigDecimal> currentPrice,
                                        BigDecimal circulating) throws IOException {
        var listed = marketOrders.get(asset);
        if (listed == null) {
            return List.of();
        }
        var events = new java.util.ArrayList<Entry>();
        for (SpotOrder order : List.copyOf(listed.values())) {
            if (prepared.containsKey(order.owner())) {
                continue;
            }
            BigDecimal price = currentPrice.get();
            if (price == null) {
                break;
            }
            if (order.trailing() && price.compareTo(order.peak()) > 0) {
                SpotOrder updated = order.withPeak(price);
                record(new Entry(UUID.randomUUID(), clock.instant(), Operation.SPOT_PEAK, updated.owner(), null,
                        updated.quantity(), updated.journalDetails()));
            } else if (order.executable(price)) {
                try {
                    UUID event = UUID.randomUUID();
                    spotTrade(event, order.owner(), asset, order.buy(), order.quantity(), price,
                            circulating, order.id());
                    events.add(entries.get(event));
                } catch (IllegalArgumentException unavailable) {
                    // Supply or minimum trade value can temporarily prevent an otherwise triggered order.
                }
            }
        }
        return events;
    }

    private static BigDecimal tokenQuantity(BigDecimal amount, boolean allowZero) {
        BigDecimal value = amount.stripTrailingZeros();
        if (value.signum() < 0 || (!allowZero && value.signum() == 0) || value.scale() > 8
                || value.compareTo(ExchangeRates.MAX_USDT) > 0) {
            throw new IllegalArgumentException("Invalid token quantity");
        }
        return value;
    }

    record SpotAmount(MarketAsset asset, BigDecimal tokens, UUID order) {}

    static SpotAmount spotAmount(Entry entry) {
        String[] parts = entry.details().split(":", -1);
        return new SpotAmount(MarketAsset.valueOf(parts[0]), tokenQuantity(new BigDecimal(parts[1]), false),
                parts.length == 3 ? UUID.fromString(parts[2]) : null);
    }

    private static boolean isSpotTrade(Operation operation) {
        return operation == Operation.SPOT_BUY || operation == Operation.SPOT_SELL;
    }

    synchronized List<Entry> unreadTransfers(UUID recipient) {
        ensureReadable();
        var unread = unreadTransfers.get(recipient);
        return unread == null ? List.of() : unread.values().stream().limit(25).toList();
    }

    synchronized void acknowledgeTransfer(UUID recipient, UUID id) throws IOException {
        var unread = unreadTransfers.get(recipient);
        if (unread == null || !unread.containsKey(id)) {
            return;
        }
        Entry acknowledgment = new Entry(id, clock.instant(), Operation.CHAT_DELIVERED, recipient, null, BigDecimal.ZERO);
        append(acknowledgment);
        removeUnread(acknowledgment);
    }

    private void removeUnread(Entry entry) {
        var unread = unreadTransfers.get(entry.player());
        if (unread == null || unread.remove(entry.id()) == null) {
            throw new IllegalArgumentException("Unknown transfer notice");
        }
        if (unread.isEmpty()) {
            unreadTransfers.remove(entry.player());
        }
    }

    private boolean record(Entry entry) throws IOException {
        Entry previous = entries.get(entry.id());
        if (previous != null) {
            if (previous.operation() != entry.operation() || !previous.player().equals(entry.player())
                    || !Objects.equals(previous.other(), entry.other()) || !previous.amount().equals(entry.amount())
                    || !Objects.equals(previous.details(), entry.details())) {
                throw new IllegalArgumentException("Operation ID is already in use");
            }
            return false;
        }

        Change change = evaluate(entry);
        if (entry.operation() == Operation.TRANSFER || entry.operation() == Operation.SPOT_TRANSFER
                || entry.operation() == Operation.SPOT_ORDER
                || entry.operation() == Operation.SPOT_CANCEL
                || (isSpotTrade(entry.operation()) && spotAmount(entry).order() == null)
                || futuresUserOperation(entry.operation())) {
            checkRate(entry.player(), entry.time());
        }
        append(entry);
        publish(change);
        return true;
    }

    synchronized Entry prepareExchange(UUID id, UUID player, boolean buy, BigDecimal amount) throws IOException {
        return prepareExchange(id, player, buy, amount, null);
    }

    synchronized Entry prepareExchange(UUID id, UUID player, boolean buy, BigDecimal amount,
                                       BigDecimal withdrawalFee) throws IOException {
        Operation operation = buy ? Operation.BUY_USDT : Operation.SELL_USDT;
        Entry entry = new Entry(Objects.requireNonNull(id), clock.instant(), operation,
                Objects.requireNonNull(player), null, normalize(operation, amount),
                buy || withdrawalFee == null ? null : "fee:" + withdrawalFee.toPlainString());
        if (entries.containsKey(id) || decisions.containsKey(id)) {
            throw new IllegalArgumentException("Operation ID is already in use");
        }
        evaluate(entry);
        checkRate(player, entry.time());
        append(entry);
        registerPreparation(entry);
        return entry;
    }

    synchronized void finishExchange(Entry entry, boolean commit) throws IOException {
        Entry previous = decisions.get(entry.id());
        Operation outcome = commit ? Operation.COMMIT_EMC : Operation.ABORT_EMC;
        if (previous != null && previous.operation() == outcome && entry.equals(entries.get(entry.id()))) {
            return;
        }
        Entry decision = new Entry(entry.id(), clock.instant(), outcome, entry.player(), null, BigDecimal.ZERO);
        Entry pending = validateDecision(decision);
        if (!pending.equals(entry)) {
            throw new IllegalArgumentException("EMC preparation does not match");
        }
        append(decision);
        publishDecision(decision, pending);
    }

    synchronized Entry pendingExchange(UUID player) {
        ensureReadable();
        return prepared.get(player);
    }

    synchronized UUID committedMarker(UUID player) {
        ensureReadable();
        return committedMarkers.get(player);
    }

    private void append(Entry entry) throws IOException {
        if (unusable || !journal.isOpen()) {
            throw new IOException("Exchange journal is unavailable");
        }
        byte[] bytes = encode(entry);
        ByteBuffer record = ByteBuffer.allocate(HEADER_SIZE + bytes.length);
        record.putInt(MAGIC).putInt(bytes.length).putInt(checksum(bytes)).put(bytes).flip();
        try {
            while (record.hasRemaining()) {
                journal.write(record);
            }
            journal.force(true);
        } catch (IOException error) {
            unusable = true;
            throw error;
        }
    }

    private Change evaluate(Entry entry) {
        boolean transfer = entry.operation() == Operation.TRANSFER || entry.operation() == Operation.SPOT_TRANSFER;
        if (transfer != (entry.other() != null) || entry.player().equals(entry.other())) {
            throw new IllegalArgumentException("Invalid transfer recipient");
        }
        if (entry.operation() != Operation.SPOT_LIMIT && entry.operation() != Operation.FUT_LIQUIDATE
                && entry.operation() != Operation.FUT_TRAIL
                && (prepared.containsKey(entry.player()) || (transfer && prepared.containsKey(entry.other())))) {
            throw new IllegalArgumentException("An EMC exchange is awaiting recovery");
        }
        Balance first = balance(entry.player());
        BigDecimal amount = entry.amount();
        if (isFutures(entry.operation())) {
            BigDecimal free = first.available().subtract(reservedUsdt(entry.player(), null));
            var update = futures.evaluate(entry, free, spotOrders(entry.player()).size());
            Balance next = first;
            if (update.debit().signum() > 0) {
                BigDecimal allowance = update.removeLimit() == null ? BigDecimal.ZERO
                        : futures.limit(entry.player(), update.removeLimit()).margin();
                next = debit(first, free.add(allowance), update.debit());
            } else if (update.credit().signum() > 0) {
                next = new Balance(first.available(), first.pending().add(update.credit())).fill(first.available());
            }
            return new Change(entry, next, null, update);
        }
        SpotAmount spot = isSpotTrade(entry.operation()) ? spotAmount(entry) : null;
        UUID matchingOrder = spot == null ? null : spot.order();
        if (matchingOrder != null) {
            SpotOrder order = requireOrder(entry.player(), matchingOrder);
            if (order.asset() != spot.asset() || order.quantity().compareTo(spot.tokens()) != 0
                    || order.buy() != (entry.operation() == Operation.SPOT_BUY)) {
                throw new IllegalArgumentException("Order and settlement do not match");
            }
        }
        BigDecimal available = first.available().subtract(reservedUsdt(entry.player(), matchingOrder));
        return switch (entry.operation()) {
            case SET -> {
                if (amount.compareTo(reservedUsdt(entry.player(), null)) < 0) {
                    throw new IllegalArgumentException("USDT is reserved in spot orders");
                }
                yield new Change(entry, first.fill(amount), null);
            }
            case GIVE, BUY_USDT -> new Change(entry, first.credit(amount), null);
            case TAKE, SELL_USDT, SPOT_BUY -> new Change(entry, debit(first, available, amount), null);
            case SPOT_SELL -> {
                if (spotBalance(entry.player(), spot.asset()).subtract(reservedTokens(entry.player(), spot.asset(), matchingOrder))
                        .compareTo(spot.tokens()) < 0) {
                    throw new IllegalArgumentException("Insufficient token quantity");
                }
                yield new Change(entry, new Balance(first.available(), first.pending().add(amount))
                        .fill(first.available()), null);
            }
            case SPOT_LIMIT -> new Change(entry, first, null);
            case SPOT_ORDER, SPOT_PEAK -> {
                verifyOrder(entry);
                yield new Change(entry, first, null);
            }
            case SPOT_CANCEL -> {
                requireOrder(entry.player(), UUID.fromString(entry.details()));
                yield new Change(entry, first, null);
            }
            case TRANSFER -> new Change(entry, debit(first, available, amount),
                    balance(entry.other()).credit(TransferRecord.read(entry).net(amount)));
            case SPOT_TRANSFER -> {
                MarketAsset asset = TransferRecord.read(entry).asset();
                if (freeTokens(entry.player(), asset).compareTo(amount) < 0) {
                    throw new IllegalArgumentException("Insufficient free tokens");
                }
                yield new Change(entry, first, balance(entry.other()));
            }
            case PAYOUT -> new Change(entry, new Balance(first.available(), first.pending().add(amount))
                    .fill(first.available()), null);
            default -> throw new IllegalArgumentException("Unexpected journal entry");
        };
    }

    private static Balance debit(Balance balance, BigDecimal available, BigDecimal amount) {
        if (amount.compareTo(available) > 0) {
            throw new IllegalArgumentException("Insufficient unreserved USDT");
        }
        return balance.debit(amount);
    }

    private BigDecimal reservedUsdt(UUID owner, UUID except) {
        return spotOrders(owner).stream().filter(order -> !order.id().equals(except))
                .map(SpotOrder::reservedUsdt).reduce(futures.reserved(owner, null), BigDecimal::add);
    }

    private BigDecimal reservedTokens(UUID owner, MarketAsset asset, UUID except) {
        return spotOrders(owner).stream().filter(order -> !order.id().equals(except) && !order.buy() && order.asset() == asset)
                .map(SpotOrder::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private SpotOrder requireOrder(UUID owner, UUID id) {
        var owned = playerOrders.get(owner);
        SpotOrder order = owned == null ? null : owned.get(id);
        if (order == null) {
            throw new IllegalArgumentException("Unknown spot order");
        }
        return order;
    }

    private void verifyOrder(Entry entry) {
        SpotOrder order = SpotOrder.fromJournal(entry);
        var owned = playerOrders.get(order.owner());
        SpotOrder previous = owned == null ? null : owned.get(order.id());
        if (previous == null && (entry.operation() == Operation.SPOT_PEAK
                || freeOrderSlots(order.owner()) <= 0)
                || previous != null && (previous.asset() != order.asset() || previous.kind() != order.kind()
                || previous.buy() != order.buy())) {
            throw new IllegalArgumentException("Invalid order change or maximum order count reached");
        }
        if (order.buy()) {
            if (balance(order.owner()).available().subtract(reservedUsdt(order.owner(), order.id()))
                    .compareTo(order.reservedUsdt()) < 0) {
                throw new IllegalArgumentException("Insufficient USDT for spot order");
            }
        } else if (spotBalance(order.owner(), order.asset()).subtract(reservedTokens(order.owner(), order.asset(), order.id()))
                .compareTo(order.quantity()) < 0) {
            throw new IllegalArgumentException("Insufficient tokens for spot order");
        }
    }

    private void removeOrder(UUID owner, UUID id) {
        SpotOrder removed = playerOrders.get(owner).remove(id);
        marketOrders.get(removed.asset()).remove(id);
    }

    private void registerPreparation(Entry entry) {
        prepared.put(entry.player(), entry);
        entries.put(entry.id(), entry);
    }

    private Entry validateDecision(Entry decision) {
        Entry pending = prepared.get(decision.player());
        if (pending == null || !pending.id().equals(decision.id()) || decision.other() != null
                || decision.amount().signum() != 0) {
            throw new IllegalArgumentException("Exchange decision without matching preparation");
        }
        return pending;
    }

    private void publishDecision(Entry decision, Entry pending) {
        prepared.remove(pending.player());
        decisions.put(pending.id(), decision);
        if (decision.operation() == Operation.COMMIT_EMC) {
            publish(evaluate(pending));
            committedMarkers.put(pending.player(), pending.id());
        }
    }

    private void publish(Change change) {
        Entry entry = change.entry();
        entries.put(entry.id(), entry);
        if (change.futures() != null) {
            var update = change.futures();
            var next = update.position();
            var oldId = update.removePosition();
            var previous = oldId != null ? futures.position(entry.player(), oldId)
                    : entry.operation() == Operation.FUT_INCREASE ? futures.position(entry.player(), next.id()) : null;
            BigDecimal turnover = next == null && previous == null ? null
                    : statistics.computeIfAbsent(entry.player(), unused -> new TradingStats()).futures(entry, next, previous);
            if (previous != null && (entry.operation() == Operation.FUT_CLOSE
                    || entry.operation() == Operation.FUT_AUTO_CLOSE || entry.operation() == Operation.FUT_LIQUIDATE)) {
                historyProfit.put(entry.id(), entry.amount().subtract(previous.margin()));
            }
            MarketAsset asset = next != null ? next.asset() : previous != null ? previous.asset()
                    : update.limit() != null ? update.limit().asset()
                    : update.removeLimit() != null ? futures.limit(entry.player(), update.removeLimit()).asset() : null;
            futures.publish(entry.player(), update);
            balances.put(entry.player(), change.first());
            if (futuresUserOperation(entry.operation())) {
                addUserOperation(entry);
            }
            if (entry.operation() != Operation.FUT_TRAIL) {
                var traded = next == null ? previous : next;
                BigDecimal quantity = null;
                if (turnover != null) {
                    quantity = traded.quantity();
                    if (entry.operation() == Operation.FUT_INCREASE) quantity = quantity.subtract(previous.quantity());
                    if (traded.side() == FuturesPosition.Side.SHORT) quantity = quantity.negate();
                }
                addHistory(entry.player(), entry, asset, turnover, quantity);
            }
            return;
        }
        if (entry.operation() == Operation.SPOT_LIMIT) {
            spotLimits.put(MarketAsset.valueOf(entry.details()), entry.amount());
            return;
        }
        if (entry.operation() == Operation.SPOT_ORDER || entry.operation() == Operation.SPOT_PEAK) {
            SpotOrder order = SpotOrder.fromJournal(entry);
            playerOrders.computeIfAbsent(order.owner(), unused -> new LinkedHashMap<>()).put(order.id(), order);
            marketOrders.computeIfAbsent(order.asset(), unused -> new LinkedHashMap<>()).put(order.id(), order);
            if (entry.operation() == Operation.SPOT_ORDER) {
                addUserOperation(entry);
            }
            return;
        }
        if (entry.operation() == Operation.SPOT_CANCEL) {
            removeOrder(entry.player(), UUID.fromString(entry.details()));
            addUserOperation(entry);
            return;
        }
        if (isSpotTrade(entry.operation())) {
            SpotAmount traded = spotAmount(entry);
            BigDecimal profit = statistics.computeIfAbsent(entry.player(), unused -> new TradingStats()).spot(traded.asset(),
                    spotBalance(entry.player(), traded.asset()), traded.tokens(),
                    entry.operation() == Operation.SPOT_BUY, entry.amount());
            if (profit != null) historyProfit.put(entry.id(), profit);
            BigDecimal changeInQuantity = entry.operation() == Operation.SPOT_BUY ? traded.tokens() : traded.tokens().negate();
            spotHoldings.computeIfAbsent(entry.player(), unused -> new EnumMap<>(MarketAsset.class))
                    .merge(traded.asset(), changeInQuantity, BigDecimal::add);
            spotTotals.merge(traded.asset(), changeInQuantity, BigDecimal::add);
            if (traded.order() != null) {
                removeOrder(entry.player(), traded.order());
            }
        }
        if (entry.operation() == Operation.TRANSFER || entry.operation() == Operation.SPOT_TRANSFER) {
            var transfer = TransferRecord.read(entry);
            if (transfer.fee().signum() > 0) {
                statistics.computeIfAbsent(entry.player(), unused -> new TradingStats()).transferFee(transfer.feeUsdt());
            }
            if (transfer.asset() != null) {
                MarketAsset asset = transfer.asset();
                BigDecimal net = transfer.net(entry.amount());
                BigDecimal basis = statistics.computeIfAbsent(entry.player(), unused -> new TradingStats()).takeBasis(
                        asset, spotBalance(entry.player(), asset), entry.amount());
                BigDecimal receivedBasis = transfer.fee().signum() == 0 ? basis
                        : basis.multiply(net).divide(entry.amount(), 16, RoundingMode.HALF_EVEN);
                statistics.computeIfAbsent(entry.other(), unused -> new TradingStats()).receiveBasis(asset, receivedBasis);
                spotHoldings.get(entry.player()).merge(asset, entry.amount().negate(), BigDecimal::add);
                spotHoldings.computeIfAbsent(entry.other(), unused -> new EnumMap<>(MarketAsset.class))
                        .merge(asset, net, BigDecimal::add);
                if (transfer.fee().signum() > 0) spotTotals.merge(asset, transfer.fee().negate(), BigDecimal::add);
            }
        }
        balances.put(entry.player(), change.first());
        if (entry.operation() == Operation.BUY_USDT || entry.operation() == Operation.SELL_USDT) {
            statistics.computeIfAbsent(entry.player(), unused -> new TradingStats()).exchange(entry);
        }
        addHistory(entry.player(), entry);
        if (change.second() != null) {
            balances.put(entry.other(), change.second());
            addHistory(entry.other(), entry);
            if (entry.operation() == Operation.TRANSFER && entry.details() != null) {
                unreadTransfers.computeIfAbsent(entry.other(), unused -> new LinkedHashMap<>()).put(entry.id(), entry);
            }
        }
        if (change.second() != null || entry.operation() == Operation.BUY_USDT || entry.operation() == Operation.SELL_USDT
                || (isSpotTrade(entry.operation()) && spotAmount(entry).order() == null)) {
            addUserOperation(entry);
        }
    }

    private void addUserOperation(Entry entry) {
        ArrayDeque<Instant> timestamps = userOperations.computeIfAbsent(entry.player(), unused -> new ArrayDeque<>());
        Instant time = effectiveTime(timestamps, entry.time());
        expire(timestamps, time);
        timestamps.addLast(time);
    }

    private void checkRate(UUID sender, Instant now) {
        ArrayDeque<Instant> timestamps = userOperations.get(sender);
        if (timestamps == null) {
            return;
        }
        Instant time = effectiveTime(timestamps, now);
        expire(timestamps, time);
        Instant minuteAgo = time.minus(MINUTE);
        if (timestamps.size() >= 500 || timestamps.stream().filter(at -> at.isAfter(minuteAgo)).count() >= 20) {
            throw new IllegalArgumentException("USDT transfer rate limit exceeded");
        }
    }

    private static Instant effectiveTime(ArrayDeque<Instant> timestamps, Instant now) {
        Instant latest = timestamps.peekLast();
        return latest != null && latest.isAfter(now) ? latest : now;
    }

    private static void expire(ArrayDeque<Instant> timestamps, Instant now) {
        Instant hourAgo = now.minus(HOUR);
        while (!timestamps.isEmpty() && !timestamps.peekFirst().isAfter(hourAgo)) {
            timestamps.removeFirst();
        }
    }

    private void addHistory(UUID player, Entry entry) { addHistory(player, entry, null, null, null); }

    private void addHistory(UUID player, Entry entry, MarketAsset asset, BigDecimal turnover, BigDecimal signedQuantity) {
        ArrayDeque<HistoryRow> recent = history.computeIfAbsent(player, unused -> new ArrayDeque<>());
        var newest = recent.peekFirst();
        recent.addFirst(new HistoryRow(entry, newest != null && !newest.alternate(), asset, turnover, signedQuantity));
        if (recent.size() > HISTORY_LIMIT) {
            historyProfit.remove(recent.removeLast().entry().id());
        }
    }

    private void replay() throws IOException {
        long end = journal.size();
        long offset = 0;
        ByteBuffer header = ByteBuffer.allocate(HEADER_SIZE);
        while (offset < end) {
            if (end - offset < HEADER_SIZE) {
                break;
            }
            header.clear();
            readFully(header);
            int magic = header.getInt();
            int length = header.getInt();
            int crc = header.getInt();
            if (magic != MAGIC || length < 1 || length > MAX_RECORD_SIZE) {
                throw new IOException("Invalid exchange journal header at " + offset);
            }
            if (end - offset - HEADER_SIZE < length) {
                break;
            }
            ByteBuffer payload = ByteBuffer.allocate(length);
            readFully(payload);
            if (checksum(payload.array()) != crc) {
                throw new IOException("Exchange journal checksum mismatch at " + offset);
            }
            try {
                Entry entry = decode(payload.array());
                if (entry.operation() == Operation.CHAT_DELIVERED) {
                    removeUnread(entry);
                } else if (entry.operation() == Operation.COMMIT_EMC || entry.operation() == Operation.ABORT_EMC) {
                    publishDecision(entry, validateDecision(entry));
                } else {
                    if (entries.containsKey(entry.id())) {
                        throw new IllegalArgumentException("Repeated journal operation ID");
                    }
                    Change change = evaluate(entry);
                    if (entry.operation() == Operation.BUY_USDT || entry.operation() == Operation.SELL_USDT) {
                        registerPreparation(entry);
                    } else {
                        publish(change);
                    }
                }
            } catch (RuntimeException error) {
                throw new IOException("Invalid exchange journal record at " + offset, error);
            }
            offset += HEADER_SIZE + length;
        }
        if (offset < end) {
            journal.truncate(offset);
            journal.force(true);
        }
        journal.position(offset);
    }

    private void readFully(ByteBuffer buffer) throws IOException {
        while (buffer.hasRemaining()) {
            if (journal.read(buffer) < 0) {
                throw new IOException("Unexpected end of exchange journal");
            }
        }
        buffer.flip();
    }

    private static BigDecimal normalize(Operation operation, BigDecimal amount) {
        BigDecimal canonical = amount.stripTrailingZeros();
        int sign = canonical.signum();
        BigDecimal maximum = operation == Operation.FUT_CLOSE || operation == Operation.FUT_AUTO_CLOSE
                ? BigDecimal.TEN.pow(180) : operation == Operation.PAYOUT || operation == Operation.SPOT_SELL
                ? BigDecimal.TEN.pow(100) : ExchangeRates.MAX_USDT;
        if (sign < 0 || (sign == 0 && operation != Operation.SET && operation != Operation.SPOT_LIMIT
                && operation != Operation.SPOT_CANCEL && operation != Operation.FUT_CLOSE
                && operation != Operation.FUT_AUTO_CLOSE && operation != Operation.FUT_LIQUIDATE
                && operation != Operation.FUT_PROTECT && operation != Operation.FUT_TRAIL
                && operation != Operation.FUT_CANCEL_LIMIT) || canonical.scale() > 8
                || canonical.compareTo(maximum) > 0) {
            throw new IllegalArgumentException("Invalid USDT amount");
        }
        return canonical.setScale(8, RoundingMode.UNNECESSARY);
    }

    private static byte[] encode(Entry entry) {
        String base = String.join("\t", entry.id().toString(), Long.toString(entry.time().toEpochMilli()),
                entry.operation().name(), entry.player().toString(), Objects.toString(entry.other(), ""),
                entry.amount().toPlainString());
        return (entry.details() == null ? base : base + "\t" + entry.details()).getBytes(StandardCharsets.US_ASCII);
    }

    private static Entry decode(byte[] bytes) {
        String[] fields = new String(bytes, StandardCharsets.US_ASCII).split("\t", -1);
        if (fields.length != 6 && fields.length != 7) {
            throw new IllegalArgumentException("Invalid journal fields");
        }
        Operation operation = Operation.valueOf(fields[2]);
        String details = fields.length == 7 ? fields[6] : null;
        if (details != null && operation != Operation.TRANSFER && operation != Operation.SPOT_TRANSFER
                && !(isSpotTrade(operation) && details.matches("[A-Z]+:[0-9]+(\\.[0-9]{1,8})?(:[0-9a-f-]{36})?"))
                && !(operation == Operation.SPOT_LIMIT && details.matches("[A-Z]+"))
                && !(operation == Operation.SELL_USDT && details.matches("fee:[0-9]+(\\.[0-9]+)?"))
                && operation != Operation.SPOT_ORDER && operation != Operation.SPOT_PEAK && operation != Operation.SPOT_CANCEL
                && !isFutures(operation)) {
            throw new IllegalArgumentException("Invalid journal details");
        }
        BigDecimal amount = new BigDecimal(fields[5]);
        if (operation != Operation.COMMIT_EMC && operation != Operation.ABORT_EMC && operation != Operation.CHAT_DELIVERED) {
            amount = normalize(operation, amount);
        }
        return new Entry(UUID.fromString(fields[0]), Instant.ofEpochMilli(Long.parseLong(fields[1])), operation,
                UUID.fromString(fields[3]), fields[4].isEmpty() ? null : UUID.fromString(fields[4]),
                amount, details);
    }

    private static int checksum(byte[] bytes) {
        CRC32 checksum = new CRC32();
        checksum.update(bytes);
        return (int) checksum.getValue();
    }

    @Override
    public synchronized void close() throws IOException {
        try (journal) {
            lock.release();
        }
    }
}
