package com.sss.projectecrypto.network;

import com.google.gson.Gson;
import com.sss.projectecrypto.ProjectECrypto;
import com.sss.projectecrypto.client.ClientExchangePackets;
import com.sss.projectecrypto.economy.ExchangeQueries;
import com.sss.projectecrypto.economy.MarketAsset;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.math.BigDecimal;
import java.util.List;

public final class ExchangeWire {
    private static final int MAX_PAYLOAD = 768_000;
    private static final Gson JSON = new Gson();

    public enum Query { QUOTES, ACCOUNT, CANDLES, HISTORY }
    public record Request(int menu, Query query, MarketAsset asset, String interval, long offset, boolean futures) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ProjectECrypto.MOD_ID, "request"));
        @Override public Type<Request> type() { return TYPE; }
    }
    public record Action(int menu, String command) implements CustomPacketPayload {
        public static final Type<Action> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ProjectECrypto.MOD_ID, "action"));
        @Override public Type<Action> type() { return TYPE; }
    }
    public record Notice(int menu, Component text) implements CustomPacketPayload {
        public static final Type<Notice> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ProjectECrypto.MOD_ID, "notice"));
        @Override public Type<Notice> type() { return TYPE; }
    }
    public record Activity(MarketAsset asset, String kind, Component text) implements CustomPacketPayload {
        public static final Type<Activity> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ProjectECrypto.MOD_ID, "activity"));
        @Override public Type<Activity> type() { return TYPE; }
    }
    public record Quote(MarketAsset asset, BigDecimal price, BigDecimal mark, BigDecimal change, BigDecimal high,
                        BigDecimal low, BigDecimal volume, BigDecimal supply, BigDecimal cap, String status, long ageMillis) {
        public Quote(MarketAsset asset, BigDecimal price, BigDecimal mark, BigDecimal change, BigDecimal high,
                     BigDecimal low, BigDecimal volume, BigDecimal supply, BigDecimal cap, String status) {
            this(asset, price, mark, change, high, low, volume, supply, cap, status, 0);
        }
    }
    public record Holding(MarketAsset asset, BigDecimal total, BigDecimal free, BigDecimal worldTotal, BigDecimal availableSupply) {}
    public record Position(String id, MarketAsset asset, String side, int leverage, BigDecimal margin,
                           BigDecimal size, BigDecimal entry, BigDecimal liquidation, BigDecimal stop, BigDecimal take,
                           BigDecimal unrealized, BigDecimal quantity) {}
    public record Order(String id, MarketAsset asset, String kind, String side, BigDecimal amount, BigDecimal trigger) {}
    public record Stats(long trades, long wins, long exits, long liquidations, BigDecimal turnover, BigDecimal realized,
                        BigDecimal unrealized, BigDecimal deposits, BigDecimal withdrawals,
                        BigDecimal fees, boolean legacyFees, long losses) {
        public Stats(long trades, long wins, long exits, long liquidations, BigDecimal turnover, BigDecimal realized,
                     BigDecimal unrealized, BigDecimal deposits, BigDecimal withdrawals, BigDecimal fees, boolean legacyFees) {
            this(trades, wins, exits, liquidations, turnover, realized, unrealized, deposits, withdrawals, fees, legacyFees, 0);
        }
    }
    public record Rates(BigDecimal emcPerUsdt, BigDecimal withdrawalFee, BigDecimal minimum) {}
    public record Allocation(String name, BigDecimal value) {}
    public record PortfolioValues(BigDecimal spot, BigDecimal futures, BigDecimal reserved) {}
    public record ValuePoint(long time, BigDecimal value) {}
    public record TradeMarker(long time, BigDecimal price, boolean buy) {}
    public record Health(String spot, String futures, String supply, boolean spotFresh, boolean futuresFresh) {
        public Health(String spot, String futures, String supply) { this(spot, futures, supply, false, false); }
    }
    public record FuturesCapacity(BigDecimal margin, boolean positionSpace, int orderSlots) {}
    public record Account(String emc, BigDecimal free, BigDecimal total, BigDecimal pending, BigDecimal equity,
                          boolean partial, List<Holding> holdings, List<Position> positions, List<Order> spotOrders,
                          List<Order> futuresOrders, Stats stats, List<ValuePoint> series,
                          MarketAsset markerAsset, List<TradeMarker> markers, Rates rates, List<Allocation> allocation, PortfolioValues portfolio,
                          FuturesCapacity futuresCapacity) {
        public Account(String emc, BigDecimal free, BigDecimal total, BigDecimal pending, BigDecimal equity,
                       boolean partial, List<Holding> holdings, List<Position> positions, List<Order> spotOrders,
                       List<Order> futuresOrders, Stats stats, List<ValuePoint> series, MarketAsset markerAsset,
                       List<TradeMarker> markers) {
            this(emc, free, total, pending, equity, partial, holdings, positions, spotOrders, futuresOrders,
                    stats, series, markerAsset, markers, null, List.of(), null, null);
        }
    }
    public record Candle(long opened, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close, BigDecimal volume) {}
    public record History(long time, String operation, BigDecimal amount, BigDecimal profit, boolean alternate,
                          String currency, String counterparty, BigDecimal usdtValue, MarketAsset tradeAsset, BigDecimal tradeQuantity) {}
    public record Reply(int menu, Query query, MarketAsset asset, String interval, long offset, boolean futures,
                        List<Quote> quotes, Account account, List<Candle> candles, List<History> history, Health health,
                        String candleState) implements CustomPacketPayload {
        public static final Type<Reply> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ProjectECrypto.MOD_ID, "reply"));
        @Override public Type<Reply> type() { return TYPE; }

        public Reply(int menu, Query query, MarketAsset asset, String interval, long offset, boolean futures,
                     List<Quote> quotes, Account account, List<Candle> candles, List<History> history, Health health) {
            this(menu, query, asset, interval, offset, futures, quotes, account, candles, history, health, null);
        }
    }

    private ExchangeWire() {}

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("8");
        registrar.playToServer(Request.TYPE, StreamCodec.ofMember(ExchangeWire::encodeRequest, ExchangeWire::decodeRequest),
                (message, context) -> {
                    if (context.player() instanceof ServerPlayer player) ExchangeQueries.handle(player, message);
                });
        registrar.playToServer(Action.TYPE, StreamCodec.ofMember(
                (message, buffer) -> { buffer.writeVarInt(message.menu()); buffer.writeUtf(message.command(), 240); },
                buffer -> new Action(buffer.readVarInt(), buffer.readUtf(240))),
                (message, context) -> {
                    if (context.player() instanceof ServerPlayer player) ExchangeQueries.action(player, message);
                });
        registrar.playToClient(Reply.TYPE, StreamCodec.ofMember(
                (message, buffer) -> buffer.writeUtf(JSON.toJson(message), MAX_PAYLOAD),
                buffer -> JSON.fromJson(buffer.readUtf(MAX_PAYLOAD), Reply.class)),
                (message, context) -> ClientExchangePackets.receive(message));
        registrar.playToClient(Notice.TYPE, StreamCodec.ofMember(
                (message, buffer) -> {
                    buffer.writeVarInt(message.menu());
                    ComponentSerialization.STREAM_CODEC.encode(buffer, message.text());
                },
                buffer -> new Notice(buffer.readVarInt(), ComponentSerialization.STREAM_CODEC.decode(buffer))),
                (message, context) -> ClientExchangePackets.show(message));
        registrar.playToClient(Activity.TYPE, StreamCodec.ofMember(
                (message, buffer) -> {
                    buffer.writeBoolean(message.asset() != null);
                    if (message.asset() != null) buffer.writeEnum(message.asset());
                    buffer.writeUtf(message.kind(), 32);
                    ComponentSerialization.STREAM_CODEC.encode(buffer, message.text());
                },
                buffer -> new Activity(buffer.readBoolean() ? buffer.readEnum(MarketAsset.class) : null,
                        buffer.readUtf(32), ComponentSerialization.STREAM_CODEC.decode(buffer))),
                (message, context) -> ClientExchangePackets.activity(message));
    }

    public static void request(Request request) {
        PacketDistributor.sendToServer(request);
    }

    public static void send(ServerPlayer player, Reply reply) {
        PacketDistributor.sendToPlayer(player, reply);
    }

    public static void action(Action action) {
        PacketDistributor.sendToServer(action);
    }

    public static void notice(ServerPlayer player, Notice notice) {
        PacketDistributor.sendToPlayer(player, notice);
    }

    public static void activity(ServerPlayer player, Activity activity) {
        PacketDistributor.sendToPlayer(player, activity);
    }

    private static void encodeRequest(Request request, FriendlyByteBuf buffer) {
        buffer.writeVarInt(request.menu());
        buffer.writeEnum(request.query());
        buffer.writeEnum(request.asset());
        buffer.writeUtf(request.interval(), 3);
        buffer.writeLong(request.offset());
        buffer.writeBoolean(request.futures());
    }

    private static Request decodeRequest(FriendlyByteBuf buffer) {
        return new Request(buffer.readVarInt(), buffer.readEnum(Query.class), buffer.readEnum(MarketAsset.class),
                buffer.readUtf(3), buffer.readLong(), buffer.readBoolean());
    }
}
