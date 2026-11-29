package com.sss.projectecrypto.economy;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class FuturesBook {
    record Limit(UUID id, UUID owner, MarketAsset asset, FuturesPosition.Side side, int leverage,
                 BigDecimal margin, BigDecimal price, FuturesProtection protection) {
        Limit(UUID id, UUID owner, MarketAsset asset, FuturesPosition.Side side, int leverage, BigDecimal margin, BigDecimal price) {
            this(id, owner, asset, side, leverage, margin, price, FuturesProtection.EMPTY);
        }

        int reservedSlots() { return Math.max(1, protection.count()); }
        boolean executable(BigDecimal current) {
            return side == FuturesPosition.Side.LONG ? current.compareTo(price) <= 0 : current.compareTo(price) >= 0;
        }
    }

    record Update(FuturesPosition position, Limit limit, UUID removePosition, UUID removeLimit,
                  BigDecimal debit, BigDecimal credit) {}

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final int POSITION_LIMIT = 20, ORDER_LIMIT = 20;
    private final Map<UUID, LinkedHashMap<UUID, FuturesPosition>> positions = new HashMap<>();
    private final Map<MarketAsset, LinkedHashMap<UUID, FuturesPosition>> byMarket = new EnumMap<>(MarketAsset.class);
    private final Map<UUID, LinkedHashMap<UUID, Limit>> limits = new HashMap<>();
    private final Map<MarketAsset, LinkedHashMap<UUID, Limit>> limitsByMarket = new EnumMap<>(MarketAsset.class);

    List<FuturesPosition> positions(UUID owner) { return values(positions.get(owner)); }
    List<FuturesPosition> positions(MarketAsset asset) { return values(byMarket.get(asset)); }
    List<Limit> limits(UUID owner) { return values(limits.get(owner)); }
    List<Limit> limits(MarketAsset asset) { return values(limitsByMarket.get(asset)); }

    private static <T> List<T> values(Map<UUID, T> map) {
        return map == null ? List.of() : List.copyOf(map.values());
    }

    FuturesPosition position(UUID owner, UUID id) {
        var map = positions.get(owner);
        FuturesPosition position = map == null ? null : map.get(id);
        if (position == null) {
            throw new IllegalArgumentException("Unknown futures position");
        }
        return position;
    }

    Limit limit(UUID owner, UUID id) {
        var map = limits.get(owner);
        Limit limit = map == null ? null : map.get(id);
        if (limit == null) {
            throw new IllegalArgumentException("Unknown futures limit");
        }
        return limit;
    }

    BigDecimal reserved(UUID owner, UUID except) {
        return limits(owner).stream().filter(limit -> !limit.id().equals(except))
                .map(Limit::margin).reduce(ZERO, BigDecimal::add);
    }

    int orders(UUID owner) {
        return limits(owner).stream().mapToInt(Limit::reservedSlots).sum() + positions(owner).stream().mapToInt(position -> position.protection().count()).sum();
    }

    boolean hasPositionSpace(UUID owner) {
        var owned = positions.get(owner);
        return owned == null || owned.size() < POSITION_LIMIT;
    }

    int orderSlots(UUID owner, int spotOrders) {
        return ORDER_LIMIT - spotOrders - orders(owner);
    }

    Update evaluate(UsdtLedger.Entry entry, BigDecimal free, int spotOrders) {
        String[] details = entry.details().split(":", -1);
        UUID owner = entry.player();
        UUID id = UUID.fromString(details[0]);
        BigDecimal amount = entry.amount();
        return switch (entry.operation()) {
            case FUT_OPEN -> {
                ensurePositionSpace(owner, id);
                var position = FuturesPosition.open(id, owner, MarketAsset.valueOf(details[1]),
                        FuturesPosition.Side.valueOf(details[2]), Integer.parseInt(details[3]), amount, price(details[4]));
                if (details.length == 7) {
                    var rules = position.protection()
                            .with(FuturesPosition.Rule.STOP_LOSS, threshold(details[5]), position.entryPrice())
                            .with(FuturesPosition.Rule.TAKE_PROFIT, threshold(details[6]), position.entryPrice());
                    if (rules.count() > orderSlots(owner, spotOrders)) {
                        throw new IllegalArgumentException("Maximum active orders reached");
                    }
                    position = position.withProtection(rules);
                }
                yield positionUpdate(position, amount);
            }
            case FUT_INCREASE -> {
                FuturesPosition existing = position(owner, id);
                yield positionUpdate(existing.increase(amount, price(details[1])), amount);
            }
            case FUT_MARGIN -> positionUpdate(position(owner, id).addMargin(amount), amount);
            case FUT_CLOSE, FUT_AUTO_CLOSE, FUT_LIQUIDATE -> {
                var position = position(owner, id);
                var price = price(details[1]);
                var payout = entry.operation() == UsdtLedger.Operation.FUT_LIQUIDATE ? ZERO : position.payout(price);
                if (amount.compareTo(payout) != 0 || (entry.operation() == UsdtLedger.Operation.FUT_LIQUIDATE
                        && !position.liquidatable(price))) {
                    throw new IllegalArgumentException("Invalid futures settlement");
                }
                yield new Update(null, null, id, null, ZERO, payout);
            }
            case FUT_PROTECT -> {
                var position = position(owner, id);
                var rule = FuturesPosition.Rule.valueOf(details[1]);
                var mark = price(details[2]);
                var threshold = threshold(details[3]);
                if (rule == FuturesPosition.Rule.TRAILING_PERCENT && threshold.compareTo(BigDecimal.valueOf(100)) >= 0) {
                    throw new IllegalArgumentException("Invalid trailing percentage");
                }
                var updated = position.withProtection(position.protection().with(rule, threshold, mark));
                if (updated.protection().count() - position.protection().count() > orderSlots(owner, spotOrders)) {
                    throw new IllegalArgumentException("Maximum active orders reached");
                }
                yield positionUpdate(updated, ZERO);
            }
            case FUT_TRAIL -> {
                var position = position(owner, id);
                var mark = price(details[1]);
                if (!position.advancesTrail(mark)) {
                    throw new IllegalArgumentException("Invalid trailing reference");
                }
                yield positionUpdate(position.withProtection(position.protection().advance(mark)), ZERO);
            }
            case FUT_LIMIT -> {
                var limit = new Limit(id, owner, MarketAsset.valueOf(details[1]), FuturesPosition.Side.valueOf(details[2]),
                        Integer.parseInt(details[3]), amount, price(details[4]), details.length == 7
                                ? new FuturesProtection(details[5], details[6]) : FuturesProtection.EMPTY);
                limit.protection().apply(FuturesPosition.open(id, owner, limit.asset(), limit.side(), limit.leverage(), amount, limit.price()));
                var accountLimits = limits.get(owner);
                var existing = accountLimits == null ? null : accountLimits.get(id);
                if (limit.reservedSlots() - (existing == null ? 0 : existing.reservedSlots()) > orderSlots(owner, spotOrders)
                        || (existing != null && (existing.asset() != limit.asset() || existing.side() != limit.side()
                        || existing.leverage() != limit.leverage()))
                        || free.add(existing == null ? ZERO : existing.margin()).compareTo(amount) < 0) {
                    throw new IllegalArgumentException("Maximum order count or insufficient margin");
                }
                yield new Update(null, limit, null, null, ZERO, ZERO);
            }
            case FUT_CANCEL_LIMIT -> {
                limit(owner, id);
                yield new Update(null, null, null, id, ZERO, ZERO);
            }
            case FUT_FILL_LIMIT -> {
                var limit = limit(owner, id);
                var price = price(details[1]);
                ensurePositionSpace(owner, id);
                if (!limit.executable(price) || amount.compareTo(limit.margin()) != 0) {
                    throw new IllegalArgumentException("Futures limit and fill do not match");
                }
                yield new Update(limit.protection().apply(FuturesPosition.open(id, owner, limit.asset(), limit.side(), limit.leverage(), amount, price)),
                        null, null, id, amount, ZERO);
            }
            default -> throw new IllegalArgumentException("Unexpected futures journal operation");
        };
    }

    private void ensurePositionSpace(UUID owner, UUID id) {
        var owned = positions.get(owner);
        if (!hasPositionSpace(owner) || owned != null && owned.containsKey(id)) {
            throw new IllegalArgumentException("Maximum positions reached or duplicate position");
        }
    }

    private static Update positionUpdate(FuturesPosition position, BigDecimal debit) {
        return new Update(position, null, null, null, debit, ZERO);
    }

    static BigDecimal price(String text) {
        if (text.length() > 110) {
            throw new IllegalArgumentException("Invalid futures price");
        }
        BigDecimal price = new BigDecimal(text);
        if (price.signum() <= 0 || price.precision() > 60 || Math.abs((long) price.scale()) > 60) {
            throw new IllegalArgumentException("Invalid futures price");
        }
        return price;
    }

    private static BigDecimal threshold(String text) {
        return text.equals("0") ? ZERO : price(text);
    }

    void publish(UUID owner, Update update) {
        if (update.removePosition() != null) {
            var removed = remove(positions, owner, update.removePosition());
            remove(byMarket, removed.asset(), removed.id());
        }
        if (update.removeLimit() != null) {
            var removed = remove(limits, owner, update.removeLimit());
            remove(limitsByMarket, removed.asset(), removed.id());
        }
        if (update.position() != null) {
            var position = update.position();
            put(positions, owner, position.id(), position);
            put(byMarket, position.asset(), position.id(), position);
        }
        if (update.limit() != null) {
            var limit = update.limit();
            put(limits, owner, limit.id(), limit);
            put(limitsByMarket, limit.asset(), limit.id(), limit);
        }
    }

    private static <K, T> void put(Map<K, LinkedHashMap<UUID, T>> index, K key, UUID id, T value) {
        index.computeIfAbsent(key, ignored -> new LinkedHashMap<>()).put(id, value);
    }

    private static <K, T> T remove(Map<K, LinkedHashMap<UUID, T>> index, K key, UUID id) {
        var bucket = index.get(key);
        T value = bucket.remove(id);
        if (bucket.isEmpty()) {
            index.remove(key);
        }
        return value;
    }
}
