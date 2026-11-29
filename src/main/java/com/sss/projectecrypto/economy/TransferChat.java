package com.sss.projectecrypto.economy;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

final class TransferChat {
    private final Set<UUID> draining = new HashSet<>();
    private final Set<UUID> sentAwaitingAck = new HashSet<>();

    void deliver(MinecraftServer server, WorldEconomy economy, UUID recipient) {
        if (server.getPlayerList().getPlayer(recipient) == null || !draining.add(recipient)) {
            return;
        }
        economy.submit(ledger -> ledger.unreadTransfers(recipient)).whenComplete((entries, error) ->
                server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(recipient);
                    if (error != null || player == null || !player.connection.isAcceptingMessages() || entries.isEmpty()) {
                        draining.remove(recipient);
                        return;
                    }
                    for (var entry : entries) {
                        if (sentAwaitingAck.add(entry.id())) {
                            player.sendSystemMessage(message(entry));
                            economy.notify(recipient, null, "transfer", Component.literal(
                                    TransferRecord.read(entry).net(entry.amount()).stripTrailingZeros().toPlainString() + " USDT"));
                        }
                    }
                    economy.submit(ledger -> {
                        for (var entry : entries) {
                            ledger.acknowledgeTransfer(recipient, entry.id());
                        }
                        return null;
                    }).whenComplete((unused, ackError) -> server.execute(() -> {
                        draining.remove(recipient);
                        if (ackError == null) {
                            entries.forEach(entry -> sentAwaitingAck.remove(entry.id()));
                            deliver(server, economy, recipient);
                        }
                    }));
                }));
    }

    private static Component message(UsdtLedger.Entry entry) {
        var transfer = TransferRecord.read(entry);
        BigDecimal amount = transfer.net(entry.amount()).stripTrailingZeros();
        String exact = amount.toPlainString() + " USDT";
        int exponent = Math.max(0, (amount.precision() - amount.scale() - 1) / 3 * 3);
        var display = exponent == 0
                ? Component.literal(exact)
                : Component.translatable("chat.projecte_crypto.amount." + exponent,
                        amount.movePointLeft(exponent).setScale(2, RoundingMode.DOWN).toPlainString())
                        .withStyle(style -> style.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Component.literal(exact))));
        return Component.literal("[ProjectE Crypto] ").withStyle(ChatFormatting.AQUA)
                .append(Component.translatable("chat.projecte_crypto.transfer_received",
                        display.withStyle(ChatFormatting.GREEN),
                        Component.literal(transfer.senderName()).withStyle(ChatFormatting.YELLOW))
                        .withStyle(ChatFormatting.WHITE));
    }
}
