package com.sss.projectecrypto.economy;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import static com.sss.projectecrypto.economy.EconomyCommands.plain;

final class SpotCommands {
    private static final SimpleCommandExceptionType BAD_ORDER = new SimpleCommandExceptionType(
            Component.translatable("command.projecte_crypto.spot_failed"));

    private SpotCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> orders() {
        var type = Commands.argument("type", StringArgumentType.word()).suggests((context, builder) -> {
            for (SpotOrder.Kind kind : SpotOrder.Kind.values()) {
                String value = kind.name().toLowerCase(Locale.ROOT);
                if (value.startsWith(builder.getRemainingLowerCase())) {
                    builder.suggest(value);
                }
            }
            return builder.buildFuture();
        }).then(Commands.literal("buy").then(amounts(context -> create(context, true))))
          .then(Commands.literal("sell").then(amounts(context -> create(context, false))));
        return Commands.literal("order")
                .then(Commands.literal("create").then(EconomyCommands.assetArgument().then(type)))
                .then(Commands.literal("edit").then(Commands.argument("id", StringArgumentType.word())
                        .then(amounts(SpotCommands::edit))))
                .then(Commands.literal("cancel").then(Commands.argument("id", StringArgumentType.word())
                        .executes(SpotCommands::cancel)))
                .then(Commands.literal("list").executes(SpotCommands::list));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> amounts(Command<CommandSourceStack> action) {
        return Commands.argument("quantity", StringArgumentType.word()).then(
                Commands.argument("trigger", StringArgumentType.word()).executes(action));
    }

    static int balance(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var source = context.getSource();
        var owner = source.getPlayerOrException().getUUID();
        var market = EconomyCommands.asset(context);
        var economy = EconomyLifecycle.get(source.getServer());
        return submit(source, economy, ledger -> Component.translatable("command.projecte_crypto.spot_balance",
                market.name(), plain(ledger.freeTokens(owner, market)), plain(ledger.spotBalance(owner, market)),
                plain(ledger.freeUsdt(owner)), plain(ledger.balance(owner).available())));
    }

    private static int create(CommandContext<CommandSourceStack> context, boolean buy) throws CommandSyntaxException {
        var source = context.getSource();
        var player = source.getPlayerOrException().getUUID();
        var economy = EconomyLifecycle.get(source.getServer());
        var asset = EconomyCommands.asset(context);
        var quantity = EconomyCommands.readDecimal(context, "quantity");
        var trigger = readTrigger(context);
        SpotOrder.Kind kind;
        try {
            kind = SpotOrder.Kind.valueOf(StringArgumentType.getString(context, "type").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw BAD_ORDER.create();
        }
        return submit(source, economy, ledger ->
                save(economy, ledger, UUID.randomUUID(), player, asset, kind, buy, quantity, trigger));
    }

    private static int edit(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var source = context.getSource();
        var owner = source.getPlayerOrException().getUUID();
        var economy = EconomyLifecycle.get(source.getServer());
        UUID id = id(context);
        var quantity = EconomyCommands.readDecimal(context, "quantity");
        var trigger = readTrigger(context);
        return submit(source, economy, ledger -> {
            var order = ledger.spotOrder(owner, id);
            return save(economy, ledger, id, owner, order.asset(), order.kind(), order.buy(), quantity, trigger);
        });
    }

    private static Component save(WorldEconomy economy, UsdtLedger ledger, UUID id, UUID owner, MarketAsset asset,
                                  SpotOrder.Kind kind, boolean buy, BigDecimal quantity, BigDecimal trigger)
            throws IOException {
        var quote = economy.markets.quote(asset, Instant.now());
        if (quote == null) {
            throw new IllegalArgumentException("Market quote unavailable");
        }
        var order = new SpotOrder(id, owner, asset, kind, buy, quantity, trigger, quote.price());
        BigDecimal minimumPrice = kind == SpotOrder.Kind.LIMIT ? trigger : quote.price();
        if (minimumPrice.multiply(quantity).compareTo(BigDecimal.valueOf(5)) < 0) {
            throw new IllegalArgumentException("Spot minimum not met");
        }
        if (buy) {
            var supply = economy.markets.supply(asset);
            ledger.requireSpotSupply(asset, quantity, supply == null ? null : supply.circulating());
        }
        ledger.saveSpotOrder(order);
        economy.processSpotOrders(ledger, asset);
        return Component.translatable("command.projecte_crypto.order_saved", id.toString());
    }

    private static int cancel(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var source = context.getSource();
        var owner = source.getPlayerOrException().getUUID();
        var economy = EconomyLifecycle.get(source.getServer());
        UUID id = id(context);
        return submit(source, economy, ledger -> {
            ledger.cancelSpotOrder(owner, id);
            return Component.translatable("command.projecte_crypto.order_cancelled", id.toString());
        });
    }

    private static int list(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var source = context.getSource();
        var owner = source.getPlayerOrException().getUUID();
        var economy = EconomyLifecycle.get(source.getServer());
        return submit(source, economy, ledger -> {
            var orders = ledger.spotOrders(owner);
            var message = Component.translatable("command.projecte_crypto.order_count", orders.size());
            for (SpotOrder order : orders) {
                message.append("\n").append(Component.translatable("command.projecte_crypto.order_line",
                        order.id().toString(), order.asset().name(), order.buy() ? "Buy" : "Sell",
                        order.kind().name(), plain(order.quantity()), plain(order.trigger())));
            }
            return message;
        });
    }

    private static UUID id(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        try {
            return UUID.fromString(StringArgumentType.getString(context, "id"));
        } catch (IllegalArgumentException invalid) {
            throw BAD_ORDER.create();
        }
    }

    private static BigDecimal readTrigger(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var input = StringArgumentType.getString(context, "trigger");
        if (input.length() > 50 || !input.matches("[0-9]{1,25}(\\.[0-9]{1,24})?")) throw BAD_ORDER.create();
        return new BigDecimal(input);
    }

    private static int submit(CommandSourceStack source, WorldEconomy economy, WorldEconomy.Task<Component> action) {
        if (economy == null) {
            source.sendFailure(Component.translatable("command.projecte_crypto.storage_unavailable"));
            return 0;
        }
        economy.submit(action).whenComplete((message, error) -> source.getServer().execute(() -> {
            if (error != null) {
                source.sendFailure(Component.translatable("command.projecte_crypto.spot_failed"));
            } else {
                source.sendSuccess(() -> message, false);
            }
        }));
        return 1;
    }
}
