package com.sss.projectecrypto.economy;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.logging.LogUtils;
import com.sss.projectecrypto.market.MarketData;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static com.sss.projectecrypto.economy.EconomyCommands.plain;

final class FuturesCommands {
    private static final Logger LOG = LogUtils.getLogger();
    private static final String PREFIX = "command.projecte_crypto.futures.";
    private static final SimpleCommandExceptionType INVALID = new SimpleCommandExceptionType(
            Component.translatable(PREFIX + "invalid"));

    record Draft(UUID token, long expiresAt, FuturesPosition position, BigDecimal limit, boolean closing, FuturesProtection protection) {}
    private record Session(CommandSourceStack source, ServerPlayer player, WorldEconomy economy) {
        UUID owner() { return player.getUUID(); }
        boolean online() { return source.getServer().getPlayerList().getPlayer(owner()) == player; }
    }

    private FuturesCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("futures")
                .then(entry("open", false))
                .then(Commands.literal("close").then(Commands.argument("id", StringArgumentType.word())
                        .executes(FuturesCommands::previewClose)))
                .then(Commands.literal("confirm").then(Commands.argument("token", StringArgumentType.word())
                        .executes(context -> finishDraft(context, true))))
                .then(Commands.literal("decline").then(Commands.argument("token", StringArgumentType.word())
                        .executes(context -> finishDraft(context, false))))
                .then(changeSize("increase", true))
                .then(changeSize("margin", false))
                .then(Commands.literal("protect").then(Commands.argument("id", StringArgumentType.word())
                        .then(Commands.argument("rule", StringArgumentType.word())
                                .suggests((context, suggestions) -> {
                                    for (var rule : FuturesPosition.Rule.values()) {
                                        String text = rule.name().toLowerCase(Locale.ROOT);
                                        if (text.startsWith(suggestions.getRemainingLowerCase())) {
                                            suggestions.suggest(text);
                                        }
                                    }
                                    return suggestions.buildFuture();
                                })
                                .then(Commands.argument("price", StringArgumentType.word()).executes(FuturesCommands::protect)))))
                .then(Commands.literal("list").executes(FuturesCommands::list))
                .then(Commands.literal("limit").then(entry("create", true))
                        .then(Commands.literal("edit").then(Commands.argument("id", StringArgumentType.word())
                                .then(Commands.argument("amount", StringArgumentType.word())
                                        .then(Commands.argument("price", StringArgumentType.word())
                                                .executes(FuturesCommands::editLimit)))))
                        .then(Commands.literal("cancel").then(Commands.argument("id", StringArgumentType.word())
                                .executes(FuturesCommands::cancelLimit))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> entry(String name, boolean limit) {
        var asset = EconomyCommands.assetArgument();
        for (var side : FuturesPosition.Side.values()) {
            var leverage = Commands.argument("leverage", IntegerArgumentType.integer(1, 125));
            var protection = Commands.literal("protection").then(Commands.argument("stop", StringArgumentType.word())
                    .then(Commands.argument("take", StringArgumentType.word())
                            .executes(context -> previewEntry(context, side, limit))));
            if (limit) leverage.then(Commands.argument("price", StringArgumentType.word())
                    .executes(context -> previewEntry(context, side, true)).then(protection));
            else leverage.executes(context -> previewEntry(context, side, false)).then(protection);
            asset.then(Commands.literal(side.name().toLowerCase(Locale.ROOT))
                    .then(Commands.argument("amount", StringArgumentType.word()).then(leverage)));
        }
        return Commands.literal(name).then(asset);
    }

    private static int previewEntry(CommandContext<CommandSourceStack> context, FuturesPosition.Side side,
                                    boolean isLimit) throws CommandSyntaxException {
        Session session = session(context);
        var asset = EconomyCommands.asset(context);
        var margin = EconomyCommands.readDecimal(context, "amount");
        var leverage = IntegerArgumentType.getInteger(context, "leverage");
        var limit = isLimit ? price(context, false) : null;
        try {
            var quote = quote(session.economy(), asset);
            var position = FuturesPosition.open(UUID.randomUUID(), session.owner(), asset, side, leverage,
                    margin, isLimit ? limit : quote.price());
            FuturesProtection rules = context.getNodes().stream().anyMatch(node -> node.getNode().getName().equals("stop"))
                    ? new FuturesProtection(StringArgumentType.getString(context, "stop"), StringArgumentType.getString(context, "take"))
                    : FuturesProtection.EMPTY;
            position = rules.apply(position);
            if (!isLimit && (position.liquidatable(quote.markPrice()) || position.protectedExit(quote.markPrice()))) {
                throw new IllegalArgumentException("New position would immediately exit");
            }
            offer(session, position, limit, false, quote, rules);
            return 1;
        } catch (IllegalArgumentException error) {
            throw INVALID.create();
        }
    }

    private static int previewClose(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        Session session = session(context);
        UUID id = id(context, "id");
        return submit(session, ledger -> ledger.futuresPosition(session.owner(), id), position -> {
            try {
                offer(session, position, null, true, quote(session.economy(), position.asset()), FuturesProtection.EMPTY);
            } catch (IllegalArgumentException error) {
                failure(session);
            }
        });
    }

    private static void offer(Session session, FuturesPosition position, BigDecimal limit, boolean closing,
                              MarketData.FuturesQuote quote, FuturesProtection protection) {
        UUID token = UUID.randomUUID();
        session.economy().futuresDrafts.put(session.owner(), new Draft(token,
                System.nanoTime() + TimeUnit.SECONDS.toNanos(30), position, limit, closing, protection));
        Component message = Component.translatable(PREFIX + (closing ? "close_preview" : limit == null
                        ? "open_preview" : "limit_preview"), summary(position));
        if (closing) {
            boolean liquidatable = position.liquidatable(quote.markPrice());
            BigDecimal payout = liquidatable ? BigDecimal.ZERO : position.payout(quote.price());
            BigDecimal pnl = payout.subtract(position.margin());
            BigDecimal percent = pnl.movePointRight(2).divide(position.margin(), 2, RoundingMode.DOWN);
            message = message.copy().append(" ").append(Component.translatable(PREFIX + "close_estimate",
                    display(quote.price()), money(payout), signed(pnl), signed(percent)));
        }
        Component confirmation = message.copy().append(" ")
                .append(button("confirm", token, ChatFormatting.GREEN)).append(" ")
                .append(button("decline", token, ChatFormatting.RED));
        session.source().sendSuccess(() -> confirmation, false);
    }

    private static Component button(String action, UUID token, ChatFormatting color) {
        return Component.translatable(PREFIX + action).withStyle(style -> style.withColor(color)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                        "/projecte_crypto futures " + action + " " + token)));
    }

    private static int finishDraft(CommandContext<CommandSourceStack> context, boolean confirm)
            throws CommandSyntaxException {
        Session session = session(context);
        var draft = session.economy().futuresDrafts.get(session.owner());
        if (draft == null || !draft.token().equals(id(context, "token")) || System.nanoTime() - draft.expiresAt() >= 0) {
            throw INVALID.create();
        }
        session.economy().futuresDrafts.remove(session.owner());
        if (!confirm) {
            session.source().sendSuccess(() -> Component.translatable(PREFIX + "declined"), false);
            return 1;
        }
        return submit(session, ledger -> executeDraft(session, ledger, draft),
                message -> session.source().sendSuccess(() -> message, false));
    }

    private static Component executeDraft(Session session, UsdtLedger ledger, Draft draft) throws java.io.IOException {
        var expected = draft.position();
        var quote = quote(session.economy(), expected.asset());
        if (draft.closing()) {
            var position = ledger.futuresPosition(session.owner(), expected.id());
            if (!position.quantity().equals(expected.quantity()) || !position.margin().equals(expected.margin())) {
                throw new IllegalArgumentException("Position changed after preview");
            }
            var entry = ledger.closeFuture(session.owner(), position.id(), quote.price(), quote.markPrice());
            LOG.info("ProjectE Crypto {} player={} position={} payout={}", entry.operation(), session.owner(),
                    position.id(), plain(entry.amount()));
            session.economy().notify(session.owner(), position.asset(), entry.operation() == UsdtLedger.Operation.FUT_LIQUIDATE
                    ? "liquidated" : "position_closed", Component.literal(position.asset().name()));
            return Component.translatable(PREFIX + "closed", position.id().toString(), money(entry.amount()),
                    signed(entry.amount().subtract(position.margin())));
        }
        if (draft.limit() != null) {
            ledger.saveFutureLimit(new FuturesBook.Limit(expected.id(), session.owner(), expected.asset(), expected.side(),
                    expected.leverage(), expected.margin(), draft.limit(), draft.protection()));
            session.economy().processFutures(ledger, expected.asset());
            return Component.translatable(PREFIX + "limit_saved", expected.id().toString());
        }
        var preview = draft.protection().apply(FuturesPosition.open(expected.id(), session.owner(), expected.asset(), expected.side(),
                expected.leverage(), expected.margin(), quote.price()));
        if (preview.liquidatable(quote.markPrice()) || preview.protectedExit(quote.markPrice())) {
            throw new IllegalArgumentException("New position would immediately exit");
        }
        var opened = ledger.openFuture(session.owner(), expected.id(), expected.asset(), expected.side(),
                expected.leverage(), expected.margin(), quote.price(), preview.protection().stop(),
                preview.protection().take());
        LOG.info("ProjectE Crypto FUT_OPEN player={} position={} asset={}", session.owner(), opened.id(), opened.asset());
        return Component.translatable(PREFIX + "opened", summary(opened));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> changeSize(String name, boolean increase) {
        return Commands.literal(name).then(Commands.argument("id", StringArgumentType.word())
                .then(Commands.argument("amount", StringArgumentType.word())
                        .executes(context -> changeSize(context, increase))));
    }

    private static int changeSize(CommandContext<CommandSourceStack> context, boolean increase)
            throws CommandSyntaxException {
        Session session = session(context);
        UUID id = id(context, "id");
        BigDecimal amount = EconomyCommands.readDecimal(context, "amount");
        return submit(session, ledger -> {
            var current = ledger.futuresPosition(session.owner(), id);
            var mark = session.economy().markets.futuresMark(current.asset(), Instant.now());
            if (mark != null && current.liquidatable(mark)) {
                throw new IllegalArgumentException("Position has reached liquidation");
            }
            if (!increase) {
                return ledger.addFutureMargin(session.owner(), id, amount);
            }
            var quote = quote(session.economy(), current.asset());
            if (current.increase(amount, quote.price()).liquidatable(quote.markPrice())) {
                throw new IllegalArgumentException("Increase would immediately liquidate the position");
            }
            return ledger.increaseFuture(session.owner(), id, amount, quote.price());
        }, position -> session.source().sendSuccess(() -> summary(position), false));
    }

    private static int protect(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        Session session = session(context);
        UUID id = id(context, "id");
        String input = StringArgumentType.getString(context, "price");
        FuturesPosition.Rule rule;
        try {
            rule = FuturesPosition.Rule.valueOf(StringArgumentType.getString(context, "rule").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            throw INVALID.create();
        }
        return submit(session, ledger -> {
            var position = ledger.futuresPosition(session.owner(), id);
            boolean fixed = rule == FuturesPosition.Rule.STOP_LOSS || rule == FuturesPosition.Rule.TAKE_PROFIT;
            BigDecimal threshold = fixed ? FuturesProtection.resolve(input, rule == FuturesPosition.Rule.STOP_LOSS, position)
                    : FuturesProtection.isZero(input) ? BigDecimal.ZERO : FuturesBook.price(input);
            var mark = threshold.signum() == 0 ? position.entryPrice()
                    : session.economy().markets.futuresMark(position.asset(), Instant.now());
            if (mark == null) {
                throw new IllegalArgumentException("Mark Price unavailable");
            }
            if (fixed && threshold.signum() > 0) {
                boolean longSide = position.side() == FuturesPosition.Side.LONG;
                boolean stop = rule == FuturesPosition.Rule.STOP_LOSS;
                if (stop && (position.liquidatable(threshold) || (longSide ? threshold.compareTo(mark) >= 0 : threshold.compareTo(mark) <= 0))
                        || !stop && (longSide ? threshold.compareTo(mark) <= 0 : threshold.compareTo(mark) >= 0)) {
                    throw new IllegalArgumentException("Invalid protection relative to mark/liquidation");
                }
            }
            ledger.protectFuture(session.owner(), id, rule, threshold, mark);
            session.economy().processFutures(ledger, position.asset());
            return Component.translatable(PREFIX + "protected", id.toString());
        }, message -> session.source().sendSuccess(() -> message, false));
    }

    private static int editLimit(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        Session session = session(context);
        UUID id = id(context, "id");
        var amount = EconomyCommands.readDecimal(context, "amount");
        var price = price(context, false);
        return submit(session, ledger -> {
            var previous = ledger.futuresLimit(session.owner(), id);
            quote(session.economy(), previous.asset());
            ledger.saveFutureLimit(new FuturesBook.Limit(id, session.owner(), previous.asset(), previous.side(),
                    previous.leverage(), amount, price, previous.protection()));
            session.economy().processFutures(ledger, previous.asset());
            return Component.translatable(PREFIX + "limit_saved", id.toString());
        }, message -> session.source().sendSuccess(() -> message, false));
    }

    private static int cancelLimit(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        Session session = session(context);
        UUID id = id(context, "id");
        return submit(session, ledger -> {
            ledger.cancelFutureLimit(session.owner(), id);
            return Component.translatable(PREFIX + "limit_cancelled", id.toString());
        }, message -> session.source().sendSuccess(() -> message, false));
    }

    private static int list(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        Session session = session(context);
        return submit(session, ledger -> {
            var positions = ledger.futuresPositions(session.owner());
            var limits = ledger.futuresLimits(session.owner());
            var message = Component.translatable(PREFIX + "list", positions.size(), limits.size());
            for (var position : positions) {
                message.append("\n").append(summary(position));
                var mark = session.economy().markets.futuresMark(position.asset(), Instant.now());
                if (mark != null) {
                    message.append(" ").append(Component.translatable(PREFIX + "pnl", signed(position.pnl(mark)
                            .max(position.margin().negate()).setScale(8, RoundingMode.DOWN))));
                }
            }
            for (var limit : limits) {
                message.append("\n").append(Component.translatable(PREFIX + "limit_line", limit.id().toString(),
                        limit.asset().name(), direction(limit.side()), limit.leverage(), money(limit.margin()), display(limit.price())));
            }
            return message;
        }, message -> session.source().sendSuccess(() -> message, false));
    }

    private static Component summary(FuturesPosition position) {
        var result = Component.translatable(PREFIX + "summary", position.id().toString(), position.asset().name(),
                direction(position.side()), position.leverage(), money(position.margin()), money(position.notional()),
                display(position.entryPrice()), plain(QuoteDisplay.rounded(position.liquidationPrice())));
        var protection = position.protection();
        if (protection.count() > 0) {
            result.append(" ").append(Component.translatable(PREFIX + "rules",
                    plain(protection.stop()), plain(protection.take()),
                    plain(protection.distance()) + (protection.trail() == FuturesPosition.Rule.TRAILING_PERCENT ? "%" : "")));
        }
        return result;
    }

    private static Component direction(FuturesPosition.Side side) {
        return Component.translatable(PREFIX + side.name().toLowerCase(Locale.ROOT));
    }

    private static String display(BigDecimal price) {
        var rounded = price.round(new java.math.MathContext(12, RoundingMode.HALF_EVEN));
        return plain(rounded);
    }

    private static String money(BigDecimal amount) {
        return plain(amount.setScale(2, RoundingMode.HALF_UP));
    }

    private static Component signed(BigDecimal amount) {
        return Component.literal((amount.signum() > 0 ? "+" : "") + money(amount))
                .withStyle(amount.signum() == 0 ? ChatFormatting.WHITE
                        : amount.signum() < 0 ? ChatFormatting.RED : ChatFormatting.GREEN);
    }

    private static MarketData.FuturesQuote quote(WorldEconomy economy, MarketAsset asset) {
        var data = economy.markets.futuresQuote(asset, Instant.now());
        if (data == null) {
            throw new IllegalArgumentException("Futures quotes unavailable");
        }
        return data;
    }

    private static BigDecimal price(CommandContext<CommandSourceStack> context, boolean allowZero)
            throws CommandSyntaxException {
        return price(context, "price", allowZero);
    }

    private static BigDecimal price(CommandContext<CommandSourceStack> context, String argument, boolean allowZero)
            throws CommandSyntaxException {
        String text = StringArgumentType.getString(context, argument);
        if (text.length() > 50 || !text.matches("[0-9]{1,25}(\\.[0-9]{1,24})?")) {
            throw INVALID.create();
        }
        var value = new BigDecimal(text);
        if (!allowZero && value.signum() == 0) {
            throw INVALID.create();
        }
        return value;
    }

    private static UUID id(CommandContext<CommandSourceStack> context, String name) throws CommandSyntaxException {
        try {
            return UUID.fromString(StringArgumentType.getString(context, name));
        } catch (IllegalArgumentException error) {
            throw INVALID.create();
        }
    }

    private static Session session(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var source = context.getSource();
        var economy = EconomyLifecycle.get(source.getServer());
        if (economy == null) {
            throw INVALID.create();
        }
        return new Session(source, source.getPlayerOrException(), economy);
    }

    private static void failure(Session session) {
        session.source().sendFailure(Component.translatable(PREFIX + "invalid"));
    }

    private static <T> int submit(Session session, WorldEconomy.Task<T> task, Consumer<T> success) {
        session.economy().submit(task).whenComplete((result, error) -> session.source().getServer().execute(() -> {
            if (session.online()) {
                if (error == null) {
                    success.accept(result);
                } else {
                    failure(session);
                }
            }
        }));
        return 1;
    }
}
