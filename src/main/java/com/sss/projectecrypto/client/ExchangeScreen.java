package com.sss.projectecrypto.client;

import com.sss.projectecrypto.ProjectECrypto;
import com.sss.projectecrypto.economy.MarketAsset;
import com.sss.projectecrypto.economy.FuturesMath;
import com.sss.projectecrypto.network.ExchangeWire;
import com.sss.projectecrypto.economy.TransferTerms;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import moze_intel.projecte.gameObjs.gui.GUITransmutation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.function.DoubleConsumer;
import java.util.function.Function;

import static com.sss.projectecrypto.client.ExchangeTheme.*;
import static com.sss.projectecrypto.network.ExchangeWire.Query;

public final class ExchangeScreen extends Screen {
    private enum Tab { SPOT, FUTURES, PORTFOLIO, HISTORY, SETTINGS }
    private enum Sort { NAME, PRICE, CHANGE, VOLUME }
    private enum Lower { POSITIONS, ORDERS, RECENT }
    private enum HistoryFilter { ALL, TRN, SPT, FUT, EMC }
    private record Choice(Component label, Runnable action, int color) {}
    private record Dialog(Component description, List<Choice> choices, Function<String, String> inputAction) {}

    private static final int MARKET_ROW = 27;
    private static final long QUOTE_TTL = 10_000_000_000L;
    private static final String KEY = "gui.projecte_crypto.";
    private static final ResourceLocation LOGO = new ResourceLocation(ProjectECrypto.MOD_ID, "textures/gui/logo.png");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter HISTORY_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final String[] HISTORY_HEADERS = {"history_date", "history_type", "history_action", "history_currency", "history_amount"};
    private static final int[] HISTORY_COLUMNS = {0, 24, 43, 68, 78, 100};
    private final GUITransmutation parent;
    private final int menu;
    private final ExchangeChart chart = new ExchangeChart();
    private final PortfolioRing portfolioRing = new PortfolioRing();
    private final ExchangeTransition transition = new ExchangeTransition();
    private final ExchangeChart.ChartText chartText = new ExchangeChart.ChartText() {
        @Override public int width(String value) { return textWidth(value, false); }
        @Override public boolean modernFont() { return prefs.modernFont; }
        @Override public void draw(GuiGraphics graphics, String value, int x, int y, int maxWidth, int color) {
            fitText(graphics, value, x, y, maxWidth, color);
        }
    };
    private int portfolioPeriod = 3;
    private int distributionScroll;
    private enum ListPane { MARKETS, ORDERS, POSITIONS, RECENT, HISTORY, ASSETS, STATISTICS, LEGEND, CURRENCIES, MODAL }
    private final EnumMap<ListPane, ListScroll> scrollBars = new EnumMap<>(ListPane.class);
    private final List<ListScroll> visibleLists = new ArrayList<>();
    private record ClosingOrder(ExchangeWire.Order row, int index, boolean futures, long started) {}
    private String pendingCancel;
    private int pendingCancelSince, pendingOrderIndex;
    private ExchangeWire.Order pendingOrder;
    private boolean cancelAcknowledged, pendingFutures;
    private ClosingOrder closingOrder;
    private Area orderBody;
    private final List<OrderTarget> orderTargets = new ArrayList<>();
    private record OrderTarget(ExchangeWire.Order order, Area row, Area cancel) {}
    private record PositionTarget(String id, Area row, Area close) {}
    private final List<PositionTarget> positionTargets = new ArrayList<>();
    private Area positionBody;
    private static final String[] POSITION_HEADINGS = {"table_asset", "direction", "leverage", "margin",
            "size_label", "entry", "liquidation", "P&L", "close"};
    private static final int[] POSITION_COLUMNS = {0, 8, 22, 29, 42, 57, 71, 87, 100};
    private final java.util.Map<String, Double> orderHover = new java.util.HashMap<>();
    private static final int ORDER_ROW = 19;
    private static final int[] ORDER_COLUMNS = {0, 10, 35, 60, 75, 85, 100};
    private final EnumMap<MarketAsset, ExchangeWire.Quote> spot = new EnumMap<>(MarketAsset.class);
    private final EnumMap<MarketAsset, ExchangeWire.Quote> future = new EnumMap<>(MarketAsset.class);
    private ExchangePreferences prefs = ExchangePreferences.load();
    private ExchangeWire.Account account;
    private ExchangeWire.Health health;
    private List<ExchangeWire.History> history = List.of();
    private List<ExchangeWire.History> recent = List.of();
    private List<ExchangeWire.Holding> ownedAssets = List.of();
    private Tab tab = Tab.SPOT;
    private Sort sort = Sort.NAME;
    private Lower lower = Lower.ORDERS;
    private HistoryFilter filter = HistoryFilter.ALL;
    private Area window, quoteBar, chartPanel, chartPlot, trade, lowerPanel, content;
    private EditBox amount, threshold, stop, take, search, modalInput, modalSecond, spotTotal;
    private boolean spotByTotal, updatingSpot;
    private String spotTotalText = "";
    private AbstractButton drawerSort;
    private AbstractSliderButton modalSlider;
    private enum CashForm { NONE, EXCHANGE, TRANSFER }
    private CashForm cashForm = CashForm.NONE;
    private boolean buyUsdt = true;
    private MarketAsset transferAsset, modalCoin;
    private ExchangeWire.Order editingOrder;
    private boolean currencyPicker;
    private int currencyScroll, modalScroll;
    private boolean assetDetails;
    private String candleState = "WAITING";
    private boolean chartDrag, chartMoved;
    private final double[] marketHover = new double[MarketAsset.values().length];
    private final double[] favoriteGlow = new double[MarketAsset.values().length];
    private double frameStep;
    private static final int PROTECTION_HEIGHT = 44, PANEL_GAP = 6;
    private static final int FUTURES_PREVIEW_HEIGHT = 91, MIN_FUTURES_PREVIEW_HEIGHT = 63;
    private static final int CARD_FRAME = 0xff494060;
    private int leverageThumb, protectionY, futuresControlsBottom;
    private BigDecimal stopReturn, takeReturn, modalReturn;
    private boolean updatingProtection, protectionForm, protectionForStop;
    private ExchangeWire.Position protectingPosition;
    private static final String[] STOP_OPTIONS = {"-0.01", "-0.05", "-0.1", "-0.25", "-0.5"};
    private static final String[] TAKE_OPTIONS = {"0.1", "0.25", "0.5", "1", "2"};
    private record FutureInput(String margin, BigDecimal entry, int leverage, boolean longSide) {}
    private FutureInput previewInput;
    private FuturePreview cachedPreview;
    private static final BigDecimal MIN_TRADE_USDT = BigDecimal.valueOf(5);
    private record TradeLimit(BigDecimal inputCap, BigDecimal coinCap, boolean exceeded, boolean canSubmit) {}
    private static final TradeLimit UNKNOWN_LIMIT = new TradeLimit(null, null, false, false);
    private TradeLimit tradeLimit = UNKNOWN_LIMIT;
    private record FuturePreview(BigDecimal margin, BigDecimal entry, BigDecimal size,
                                 BigDecimal quantity, BigDecimal liquidation, boolean longSide) {}
    private Area usdtBadge, emcBadge, tradeSubmitArea;
    private Dialog dialog;
    private boolean welcome;
    private int modalRevision;
    private Component statusText, modalError;
    private int statusUntil, tick, historyRetryAt, recentRetryAt, loadedPortfolioPeriod;
    private boolean accountUnavailable, historyLoaded, historyUnavailable, recentLoaded, recentUnavailable;
    private boolean buying = true, fullscreen, drawer, candlePending, portfolioStats;
    private int candleRequested, lastChart, drawerScroll, bodyScroll, saveAt;
    private long drawerTime = System.nanoTime(), spotNanos, futuresNanos;
    private double drawerProgress;
    private String kind = "market", selectedPosition, selectedOrder, searchText = "", amountText = "";
    private String thresholdText = "", stopText = "", takeText = "";
    private Component exactTooltip;
    private int mouseX, mouseY;
    private List<MarketAsset> drawerRows;

    ExchangeScreen(GUITransmutation parent) {
        super(Component.literal("ProjectE Crypto Exchange"));
        this.parent = parent;
        this.menu = parent.getMenu().containerId;
    }

    static net.minecraft.network.chat.MutableComponent label(String suffix, Object... args) { return Component.translatable(KEY + suffix, args); }
    ExchangePreferences preferences() { return prefs; }

    @Override
    protected void init() {
        if (minecraft.player == null) return;
        welcome = !prefs.welcomed.contains(minecraft.player.getUUID().toString());
        layout();
        buildWidgets();
        if (cashForm != CashForm.NONE) createCashFields(modalInput == null ? "" : modalInput.getValue(),
                modalSecond == null ? "" : modalSecond.getValue());
        else if (editingOrder != null || dialog != null && dialog.inputAction() != null) createModalInput();
        if (modalSlider != null) createLeverageSlider();
        if (tick == 0) {
            transition.configure(prefs.animationSpeed);
            request(Query.QUOTES, 0);
            request(Query.ACCOUNT, 0);
        }
    }

    private void layout() {
        int w = Math.min(1100, (int) (width * .95)), h = Math.min(660, (int) (height * .92));
        window = new Area((width - w) / 2, (height - h) / 2, w, h);
        int y = window.y() + 37;
        content = new Area(window.x() + 8, y, w - 16, h - 54);
        int actionWidth = fullscreen ? 0 : Math.min(225, Math.max(96, w / 4));
        int chartWidth = content.width() - (fullscreen ? 0 : actionWidth + 6);
        int bottomHeight = fullscreen ? 0 : Math.max(59, Math.min(101, h / 5));
        int quoteHeight = h < 265 ? 27 : 34;
        quoteBar = new Area(content.x(), y, chartWidth, quoteHeight);
        chartPanel = new Area(content.x(), y + quoteHeight + 4, chartWidth,
                Math.max(36, content.height() - quoteHeight - 4 - bottomHeight - (fullscreen ? 0 : 5)));
        int toolbar = chartPanel.width() < 288 ? 42 : 24;
        chartPlot = new Area(chartPanel.x() + 8, chartPanel.y() + toolbar, chartPanel.width() - 15,
                Math.max(0, chartPanel.height() - toolbar - 5));
        trade = new Area(content.right() - actionWidth, y, actionWidth, content.height());
        lowerPanel = new Area(content.x(), chartPanel.bottom() + 5, chartWidth, bottomHeight);
    }

    private void buildWidgets() {
        clearWidgets();
        visibleLists.clear();
        positionTargets.clear();
        amount = threshold = stop = take = search = spotTotal = null;
        drawerSort = null;
        tradeSubmitArea = null;
        int x = window.x(), y = window.y();
        button(new Area(window.right() - 23, y + 8, 17, 17), Component.literal("×"), "close", false, MUTED, this::beginClose);
        int logoWidth = window.width() < 480 ? 36 : 133;
        int walletWidth = window.width() >= 600 ? 207 : window.width() >= 360 ? 144 : 108;
        int oldTabWidth = Math.max(12, (window.width() - logoWidth - walletWidth - 27) / 5) - 4;
        int tabWidth = Math.max(7, Math.round(oldTabWidth * .85F));
        int tabStart = x + logoWidth - (window.width() < 480 ? 1 : 4);
        int badgeW = (walletWidth - 5) / 2;
        usdtBadge = new Area(window.right() - 27 - walletWidth, y + 7, badgeW, 21);
        emcBadge = new Area(usdtBadge.right() + 4, y + 7, badgeW, 21);
        headerButton(usdtBadge, Component.empty(), false, true, () -> cashExchange(false));
        headerButton(emcBadge, Component.empty(), false, true, () -> cashExchange(true));
        for (Tab value : Tab.values()) {
            headerButton(new Area(tabStart + value.ordinal() * (tabWidth + 4), y + 7, tabWidth, 21),
                    label(key(value)), tab == value, false, () -> switchTab(value));
        }
        if (trading()) {
            buildChartWidgets();
            if (!fullscreen) {
                buildTradeWidgets();
                buildLowerWidgets();
            }
        } else if (tab == Tab.SETTINGS) {
            buildSettings();
        } else if (tab == Tab.PORTFOLIO) {
            buildPortfolio();
        } else {
            buildHistory();
        }
    }

    private static String key(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }
    private boolean trading() { return tab == Tab.SPOT || tab == Tab.FUTURES; }
    private boolean futures() { return tab == Tab.FUTURES; }

    private void switchTab(Tab next) {
        if (tab == next) return;
        rememberForm();
        tab = next;
        if (next == Tab.PORTFOLIO) portfolioStats = false;
        selectedOrder = null;
        bodyScroll = drawerScroll = 0;
        historyRetryAt = 0;
        lower = next == Tab.FUTURES ? Lower.POSITIONS : Lower.ORDERS;
        drawer = fullscreen = false;
        kind = "market";
        chart.clear();
        candlePending = false;
        candleState = "WAITING";
        layout();
        buildWidgets();
        distributionScroll = 0;
        request(Query.QUOTES, 0);
        request(Query.ACCOUNT, 0);
        if (next == Tab.HISTORY) requestHistory();
    }

    private void buildChartWidgets() {
        button(new Area(quoteBar.x() + 7, quoteBar.y() + (quoteBar.height() - 18) / 2, 65, 18), label("markets"), null,
                drawer, VIOLET, () -> {
                    rememberForm();
                    drawer = !drawer;
                    buildWidgets();
                });
        int x = chartPanel.x() + 8;
        int y = chartPanel.y() + 4;
        boolean toolsSeparate = chartPanel.width() < 288;
        int intervalWidth = Math.max(6, Math.min(34, (chartPanel.width() - (toolsSeparate ? 15 : 110)) / ExchangeChart.INTERVALS.size()));
        for (String interval : ExchangeChart.INTERVALS) {
            button(new Area(x, y, intervalWidth - 1, 16), Component.literal(interval), null, prefs.interval.equals(interval),
                    VIOLET, () -> { prefs.interval = interval; changeChart(); });
            x += intervalWidth;
        }
        int toolsY = toolsSeparate ? y + 18 : y;
        if (toolsY != y) x = chartPanel.x() + 8;
        chartTool(x + 7, toolsY, "◈", "chart_type", prefs.line, () -> { prefs.line = !prefs.line; refreshWidgets(); });
        chartTool(x + 24, toolsY, "▥", "volume_bars", prefs.volumeBars, () -> { prefs.volumeBars = !prefs.volumeBars; refreshWidgets(); });
        chartTool(x + 41, toolsY, "↕", "auto_scale", prefs.autoScale, () -> { prefs.autoScale = !prefs.autoScale; refreshWidgets(); });
        chartTool(x + 58, toolsY, "↶", "reset_view", false, chart::reset);
        chartTool(x + 75, toolsY, "□", "fullscreen", fullscreen, () -> {
            fullscreen = !fullscreen;
            rememberForm();
            layout();
            buildWidgets();
        });
        button(new Area(quoteBar.right() - 49, quoteBar.y() + (quoteBar.height() - 18) / 2, 43, 18), label("info_button"), "asset_info",
                false, BLUE, this::assetInfo);
        if (drawer && drawerWidth() >= 80) {
            int sortWidth = Math.min(70, (drawerWidth() - 24) / 2);
            search = field(new Area(chartPlot.x() + 8, chartPlot.y() + 6, drawerWidth() - sortWidth - 24, 17),
                    label("search"), searchText);
            search.setResponder(value -> { searchText = value; drawerScroll = 0; drawerRows = null; });
            drawerSort = button(new Area(chartPlot.x() + drawerWidth() - sortWidth - 8, chartPlot.y() + 6, sortWidth, 17), label("sort_" + key(sort)),
                    "sort", false, VIOLET, () -> {
                        sort = Sort.values()[(sort.ordinal() + 1) % Sort.values().length];
                        drawerRows = null;
                        drawerScroll = 0;
                        refreshWidgets();
                    });
        }
    }

    private void chartTool(int x, int y, String icon, String name, boolean selected, Runnable action) {
        button(new Area(x, y, 16, 16), Component.literal(icon), name, selected, VIOLET, action);
    }

    private int tradeButtonHeight() { return trade.height() >= 230 ? 34 : trade.height() >= 185 ? 25 : 20; }

    private void buildTradeWidgets() {
        int x = trade.x() + 7, y = trade.y() + 7, w = trade.width() - 14;
        int half = w / 2;
        int buttonHeight = tradeButtonHeight();
        int actionY = trade.bottom() - buttonHeight - 5;
        boolean compact = trade.height() < 215;
        if (!futures()) y += compact ? 13 : 17;
        button(new Area(x, y, half - 2, buttonHeight), label(futures() ? "long" : "buy"), null,
                buying, GREEN, () -> { buying = true; if (!kind.equals("limit")) kind = "market"; refreshWidgets(); });
        button(new Area(x + half, y, w - half, buttonHeight), label(futures() ? "short" : "sell"), null,
                !buying, RED, () -> { buying = false; refreshWidgets(); });
        y += buttonHeight + 3;
        int fieldHeight = trade.height() < 185 ? 12 : compact ? 14 : 18;
        button(new Area(x, y, w, fieldHeight), label(kind), "order_type", false, VIOLET, this::changeKind);
        y += fieldHeight + 3;
        if (!futures() || !kind.equals("market")) {
            boolean market = kind.equals("market");
            threshold = field(new Area(x, y, w, fieldHeight), label(market || kind.equals("limit") ? "price_usdt" : "threshold"),
                    market ? "" : thresholdText);
            threshold.setFilter(ExchangeScreen::decimalInput);
            threshold.setEditable(!market);
            if (market) ((ExchangeField) threshold).setInformation();
            if (!futures() && (market || kind.equals("limit"))) ((ExchangeField) threshold).setUnit("USDT");
            threshold.setResponder(value -> { syncSpotForm(); syncProtection(); });
            y += fieldHeight + 3;
        }
        amount = field(new Area(x, y, w, fieldHeight), label(futures() ? "margin" : "quantity"), amountText);
        amount.setFilter(ExchangeScreen::amountInput);
        ((ExchangeField) amount).setInvalid(() -> tradeLimit.exceeded() && (futures() || !spotByTotal));
        amount.setResponder(value -> { if (!updatingSpot) spotByTotal = false; syncSpotForm(); syncProtection(); });
        y += fieldHeight + 3;
        int portionWidth = w / 5;
        int[] portions = {10, 25, 50, 75, 100};
        for (int i = 0; i < portions.length; i++) {
            int portion = portions[i];
            button(new Area(x + portionWidth * i, y, portionWidth - 2, 14),
                    Component.literal(portion == 100 ? "MAX" : portion + "%"), null, false, VIOLET,
                    () -> setPortion(portion), () -> tradeLimit.inputCap() != null && tradeLimit.inputCap().signum() > 0);
        }
        y += futures() ? 14 + PANEL_GAP : 18;
        leverageThumb = protectionY = 0;
        futuresControlsBottom = y;
        if (!futures()) {
            spotTotal = field(new Area(x, y + (compact ? 0 : 5), w, fieldHeight), label("total_usdt"), spotTotalText);
            spotTotal.setFilter(ExchangeScreen::amountInput);
            ((ExchangeField) spotTotal).setUnit("USDT");
            ((ExchangeField) spotTotal).setInvalid(() -> tradeLimit.exceeded() && spotByTotal);
            spotTotal.setResponder(value -> { if (!updatingSpot) spotByTotal = true; syncSpotForm(); });
            syncSpotForm();
        } else if (y + 68 + PANEL_GAP + 17 <= actionY) {
            leverageThumb = y;
            int[] presets = {1, 2, 5, 25, 50, 75, 100, 125};
            int cell = (w - 10) / 4;
            for (int index = 0; index < presets.length; index++) {
                int value = presets[index];
                button(new Area(x + 5 + index % 4 * cell, y + 17 + index / 4 * 15, cell - 1, 14),
                        Component.literal(value + "×"), null, false, VIOLET,
                        () -> { prefs.leverage = value; refreshWidgets(); }, () -> true, () -> prefs.leverage == value);
            }
            slider(new Area(x + 5, y + 48, w - 10, 15), () -> prefs.leverage + "×", (prefs.leverage - 1) / 124.0,
                    value -> { prefs.leverage = 1 + (int) Math.round(value * 124); syncProtection(); });
            buildOrOpenProtection(x, y + 68 + PANEL_GAP, w, actionY);
        } else if (y + 14 < actionY) {
            button(new Area(x, y, w, 14), Component.literal(prefs.leverage + "×"), "leverage",
                    false, VIOLET, this::leverageDialog);
            buildOrOpenProtection(x, y + 17, w, actionY);
        }
        syncProtection();
        tradeSubmitArea = new Area(x, actionY, w, buttonHeight);
        button(tradeSubmitArea, label(futures() ? buying ? "open_long" : "open_short"
                : buying ? "buy" : "sell"), null, true, buying ? GREEN : RED, this::trade, () -> tradeLimit.canSubmit());
    }

    private void buildOrOpenProtection(int x, int y, int width, int actionY) {
        futuresControlsBottom = y;
        int inlineHeight = 2 * PROTECTION_HEIGHT + PANEL_GAP;
        if (y + inlineHeight + 7 + MIN_FUTURES_PREVIEW_HEIGHT <= actionY) {
            protectionY = y;
            stop = protectionField(x, y, width, true);
            take = protectionField(x, y + PROTECTION_HEIGHT + PANEL_GAP, width, false);
            futuresControlsBottom = y + inlineHeight;
        } else if (y + 17 < actionY) {
            int half = width / 2;
            button(new Area(x, y, half - 2, 15), label("stop_loss"), null, false, VIOLET, () -> openProtection(null, true));
            button(new Area(x + half, y, width - half, 15), label("take_profit"), null, false, VIOLET, () -> openProtection(null, false));
            futuresControlsBottom = y + 16;
        }
    }

    private EditBox protectionField(int x, int y, int width, boolean stopRule) {
        var field = field(new Area(x + 5, y + 13, width - 10, 14), label("price_usdt"), stopRule ? stopText : takeText);
        field.setFilter(ExchangeScreen::decimalInput);
        field.setResponder(value -> {
            if (!updatingProtection) {
                if (stopRule) stopReturn = null;
                else takeReturn = null;
            }
        });
        int cell = (width - 10) / 5;
        for (int index = 0; index < 5; index++) {
            BigDecimal target = option(stopRule, index);
            button(new Area(x + 5 + index * cell, y + 28, cell - 1, 12), optionLabel(stopRule, target), null, false,
                    VIOLET, () -> {
                        if (stopRule) stopReturn = target;
                        else takeReturn = target;
                        syncProtection();
                    }, () -> entryTrigger(futurePreview(), stopRule, target) != null,
                    () -> target.equals(stopRule ? stopReturn : takeReturn));
        }
        return field;
    }

    private static BigDecimal option(boolean stopRule, int index) {
        return new BigDecimal((stopRule ? STOP_OPTIONS : TAKE_OPTIONS)[index]);
    }

    private static Component optionLabel(boolean stopRule, BigDecimal value) {
        var shown = stopRule ? value.movePointRight(2) : BigDecimal.ONE.add(value);
        return Component.literal(CompactAmounts.localized(CompactAmounts.exact(shown)) + (stopRule ? "%" : "×"));
    }

    private BigDecimal futuresEntryPrice() {
        if (kind.equals("limit")) {
            return threshold != null && positive(threshold.getValue()) ? new BigDecimal(threshold.getValue()) : null;
        }
        var current = quote();
        return current == null ? null : current.price();
    }

    private FuturePreview futurePreview() {
        if (!futures() || amount == null || !positive(amount.getValue())) return null;
        BigDecimal entry = futuresEntryPrice();
        if (entry == null) return null;
        var input = new FutureInput(amount.getValue(), entry, prefs.leverage, buying);
        if (input.equals(previewInput)) return cachedPreview;
        previewInput = input;
        cachedPreview = null;
        BigDecimal margin = new BigDecimal(input.margin());
        if (margin.compareTo(MIN_TRADE_USDT) < 0
                || margin.compareTo(com.sss.projectecrypto.economy.ExchangeRates.MAX_USDT) > 0) return null;
        BigDecimal size = margin.multiply(BigDecimal.valueOf(prefs.leverage));
        BigDecimal quantity = FuturesMath.quantity(size, entry);
        if (quantity.signum() == 0) return null;
        cachedPreview = new FuturePreview(margin, entry, size, quantity,
                FuturesMath.liquidation(quantity.multiply(entry), margin, quantity, buying), buying);
        return cachedPreview;
    }

    private static BigDecimal trigger(FuturePreview position, boolean stopRule, BigDecimal roi) {
        if (position == null || roi == null) return null;
        var value = FuturesMath.target(position.entry(), position.margin(), position.quantity(), roi, position.longSide());
        if (value.signum() <= 0 || stopRule && (position.longSide() ? value.compareTo(position.liquidation()) <= 0
                : value.compareTo(position.liquidation()) >= 0)) return null;
        int direction = value.compareTo(position.entry());
        return (direction > 0) == (position.longSide() != stopRule) && direction != 0 ? value : null;
    }

    private BigDecimal entryTrigger(FuturePreview preview, boolean stopRule, BigDecimal roi) {
        BigDecimal value = trigger(preview, stopRule, roi);
        if (value == null || kind.equals("limit")) return value;
        var current = quote();
        if (current == null || current.mark() == null) return null;
        int comparison = value.compareTo(current.mark());
        return comparison != 0 && (comparison > 0) == (preview.longSide() != stopRule) ? value : null;
    }

    private void syncProtection() {
        if (!futures() || updatingProtection || stopReturn == null && takeReturn == null) return;
        updatingProtection = true;
        try {
            var preview = futurePreview();
            if (stopReturn != null) {
                var value = entryTrigger(preview, true, stopReturn);
                stopText = value == null ? "" : value.toPlainString();
                if (stop != null) updateField(stop, stopText);
            }
            if (takeReturn != null) {
                var value = entryTrigger(preview, false, takeReturn);
                takeText = value == null ? "" : value.toPlainString();
                if (take != null) updateField(take, takeText);
            }
        } finally {
            updatingProtection = false;
        }
    }

    private BigDecimal spotTradePrice() {
        var current = quote();
        if (current == null) return null;
        if (!kind.equals("limit")) return current.price();
        return threshold != null && positive(threshold.getValue()) ? new BigDecimal(threshold.getValue()) : null;
    }

    private void syncSpotForm() {
        if (updatingSpot || futures() || spotTotal == null || amount == null || threshold == null) return;
        updatingSpot = true;
        try {
            var current = quote();
            if (kind.equals("market")) updateField(threshold, current == null ? "" : CompactAmounts.exact(current.price()));
            var rate = spotTradePrice();
            var source = spotByTotal ? spotTotal : amount;
            var target = spotByTotal ? amount : spotTotal;
            String value = source.getValue();
            if (rate == null || !positive(value)) updateField(target, "");
            else {
                var input = new BigDecimal(value);
                var calculated = spotByTotal ? input.divide(rate, 8, RoundingMode.DOWN)
                        : input.multiply(rate).setScale(8, RoundingMode.HALF_UP);
                String rendered = CompactAmounts.exact(calculated);
                updateField(target, amountInput(rendered) ? rendered : "");
            }
        } finally {
            updatingSpot = false;
        }
    }

    private static void updateField(EditBox field, String value) {
        if (!value.equals(field.getValue())) field.setValue(value);
    }

    private static boolean amountInput(String value) { return value.matches("[0-9]{0,25}(\\.[0-9]{0,8})?"); }

    private void buildLowerWidgets() {
        int x = lowerPanel.x() + 5, y = lowerPanel.y() + 3;
        int w = Math.max(42, (lowerPanel.width() - 10) / 5);
        if (futures()) {
            button(new Area(x, y, w - 2, 15), label("positions"), null, lower == Lower.POSITIONS,
                    VIOLET, () -> chooseLower(Lower.POSITIONS));
            x += w;
        }
        button(new Area(x, y, w - 2, 15), label("orders"), null, lower == Lower.ORDERS, VIOLET, () -> chooseLower(Lower.ORDERS));
        button(new Area(x + w, y, w - 2, 15), label("recent"), null, lower == Lower.RECENT, VIOLET, () -> {
            chooseLower(Lower.RECENT);
            requestRecent();
        });
    }

    private void chooseLower(Lower visible) {
        lower = visible;
        bodyScroll = 0;
        refreshWidgets();
    }

    private void buildPortfolio() {
        int x = content.x() + 8, y = content.y() + 8, w = Math.min(110, (content.width() - 38) / 4);
        button(new Area(x, y, w, 18), label("exchange"), null, false, VIOLET, this::exchange);
        button(new Area(x + w + 5, y, w, 18), label("transfer"), null, false, BLUE, this::transfer);
        button(new Area(x + (w + 5) * 2, y, w, 18), label("assets"), null,
                !portfolioStats, VIOLET, () -> { portfolioStats = false; bodyScroll = 0; refreshWidgets(); });
        button(new Area(x + (w + 5) * 3, y, w, 18), label("statistics"), null,
                portfolioStats, VIOLET, () -> { portfolioStats = true; bodyScroll = 0; refreshWidgets(); });
        if (!portfolioStats) {
            Area graph = portfolioGraph();
            int cell = (graph.width() - 10) / 4;
            for (int index = 0; index < 4; index++) {
                int value = index + 1;
                button(new Area(graph.x() + 5 + index * cell, graph.y() + 15, cell - 2, 15),
                        label("period_" + value), null, portfolioPeriod == value, VIOLET,
                        () -> { portfolioPeriod = value; refreshWidgets(); request(Query.ACCOUNT, 0); });
            }
        }
    }

    private void buildHistory() {
        int y = content.y() + 6, x = content.x() + 8;
        int width = (content.width() - 16) / HistoryFilter.values().length;
        for (HistoryFilter category : HistoryFilter.values()) {
            button(new Area(x + width * category.ordinal(), y, width - 3, 17), label("filter_" + key(category)),
                    null, filter == category, VIOLET, () -> {
                        if (category == filter) return;
                        filter = category;
                        bodyScroll = 0;
                        history = List.of();
                        historyLoaded = historyUnavailable = false;
                        refreshWidgets();
                        requestHistory();
                    });
        }
 
    }

    private static final int SETTINGS_ROW = 21;
    private static final int[] REFRESH_SECONDS = {1, 2, 3, 4, 5, 10, 15, 30, 60};

    private int settingsColumnWidth() { return (content.width() - 28) / 2; }

    private Area settingsFrame() {
        int columnWidth = settingsColumnWidth();
        int rows = refreshColumns(columnWidth) == REFRESH_SECONDS.length ? 1 : 2;
        return new Area(content.x() + 19 + columnWidth, content.y() + 31,
                columnWidth, 12 + SETTINGS_ROW * 3 + 13 + rows * 17);
    }

    private static int refreshColumns(int frameWidth) {
        return frameWidth - 12 >= 19 * REFRESH_SECONDS.length ? REFRESH_SECONDS.length : 5;
    }

    private void buildSettings() {
        int x = content.x() + 9, y = content.y() + 31;
        int row = SETTINGS_ROW;
        int w = settingsColumnWidth();
        button(new Area(x, y, w, 17), label(prefs.modernFont ? "modern_font" : "minecraft_font"), null, prefs.modernFont,
                VIOLET, () -> { prefs.modernFont = !prefs.modernFont; refreshWidgets(); });
        button(new Area(x, y + row, w, 17), label(prefs.notifications ? "notifications_on" : "notifications_off"),
                null, prefs.notifications, VIOLET, () -> { prefs.notifications = !prefs.notifications; refreshWidgets(); });
        button(new Area(x, y + row * 2, w, 17), label(prefs.interfaceSounds ? "sounds_on" : "sounds_off"), null,
                prefs.interfaceSounds, VIOLET, () -> { prefs.interfaceSounds = !prefs.interfaceSounds; refreshWidgets(); });
        button(new Area(x, y + row * 3, w, 17), label(prefs.modernStyle ? "modern_style" : "minecraft_style"),
                null, prefs.modernStyle, VIOLET, () -> { prefs.modernStyle = !prefs.modernStyle; refreshWidgets(); });
        Area frame = settingsFrame();
        int right = frame.x() + 6, innerWidth = frame.width() - 12, top = frame.y() + 6;
        slider(new Area(right, top, innerWidth, 17), () -> label("sound_volume", prefs.soundVolume).getString(),
                prefs.soundVolume / 100.0, value -> prefs.soundVolume = (int) Math.round(value * 100));
        slider(new Area(right, top + row, innerWidth, 17), () -> label("duration", prefs.notificationSeconds).getString(),
                (prefs.notificationSeconds - 2) / 8.0, value -> prefs.notificationSeconds = 2 + (int) Math.round(value * 8));
        slider(new Area(right, top + row * 2, innerWidth, 17), () -> label("speed", String.format(Locale.ROOT, "%.2f", prefs.animationSpeed)).getString(),
                (prefs.animationSpeed - .75) / .75, value -> prefs.animationSpeed = (float) (.75 + value * .75));
        int columns = refreshColumns(frame.width());
        int each = Math.min(33, innerWidth / columns);
        for (int i = 0; i < REFRESH_SECONDS.length; i++) {
            int speed = REFRESH_SECONDS[i];
            button(new Area(right + i % columns * each, top + 3 * row + 13 + i / columns * 17, each - 2, 15),
                    Component.literal(speed + "s"), null,
                    prefs.refreshSeconds == speed, VIOLET, () -> { prefs.refreshSeconds = speed; refreshWidgets(); });
        }
        button(new Area(x, y + row * 4, w, 17), label("defaults"), null, false, VIOLET, () -> {
            var previous = prefs;
            prefs = new ExchangePreferences();
            prefs.welcomed.addAll(previous.welcomed);
            refreshWidgets();
        });
    }

    private void refreshWidgets() {
        rememberForm();
        buildWidgets();
        preferencesChanged();
    }

    private void preferencesChanged() { saveAt = tick + 12; }

    private void leverageDialog() {
        var options = java.util.stream.IntStream.of(1, 2, 5, 25, 50, 75, 100, 125).mapToObj(value ->
                new Choice(Component.literal(value + "×"), () -> {
                    prefs.leverage = value;
                    dismiss();
                    refreshWidgets();
                }, VIOLET)).toList();
        showDialog(new Dialog(label("leverage_heading"), options, null));
        createLeverageSlider();
    }

    private void createLeverageSlider() {
        Area area = modalBox();
        modalSlider = makeSlider(new Area(area.x() + 12, area.y() + 24, area.width() - 24, 16),
                () -> prefs.leverage + "×", (prefs.leverage - 1) / 124.0,
                value -> prefs.leverage = 1 + (int) Math.round(value * 124));
    }

    private void rememberForm() {
        if (amount != null) amountText = amount.getValue();
        if (threshold != null && !kind.equals("market")) thresholdText = threshold.getValue();
        if (spotTotal != null) spotTotalText = spotTotal.getValue();
        if (stop != null) stopText = stop.getValue();
        if (take != null) takeText = take.getValue();
    }

    private EditBox field(Area box, Component hint, String value) {
        var widget = new ExchangeField(font, box, hint, prefs.modernStyle, this::fieldFont, () -> prefs.animationSpeed);
        widget.setMaxLength(46);
        widget.setTextColor(TEXT);
        widget.setHint(hint);
        widget.setTooltip(Tooltip.create(hint));
        widget.setValue(value);
        return addRenderableWidget(widget);
    }

    private static boolean decimalInput(String value) { return value.matches("[0-9]{0,25}(\\.[0-9]{0,24})?"); }

    @Override
    public void tick() {
        tick++;
        if (saveAt != 0 && tick >= saveAt) { saveAt = 0; prefs.save(); }
        if (!valid()) {
            if (minecraft.player != null && minecraft.player.containerMenu == parent.getMenu()) minecraft.player.closeContainer();
            minecraft.setScreen(null);
            return;
        }
        if (transition.closing()) {
            if (transition.progress() <= 0) minecraft.setScreen(parent);
            return;
        }
        if (tick % 20 == 0) { request(Query.QUOTES, 0); if (tab == Tab.SPOT) syncSpotForm(); }
        if (tick % 40 == 0) request(Query.ACCOUNT, 0);
        if (tab == Tab.HISTORY && historyRetryAt != 0 && tick >= historyRetryAt) requestHistory();
        if (trading() && !fullscreen && lower == Lower.RECENT && recentRetryAt != 0 && tick >= recentRetryAt) requestRecent();
        if (pendingCancel != null && tick - pendingCancelSince > 120) pendingCancel = null;
        if (candlePending && tick - candleRequested > 120) candlePending = false;
        if (trading() && !candlePending && chart.needsOlder()
                && (candleState.equals("LIVE") || tick - candleRequested >= 100)) requestCandles(chart.oldest());
        if (trading() && !chartDrag && !chart.viewingHistory() && !candlePending
                && tick - lastChart >= (chart.hasData() ? prefs.refreshSeconds * 20 : 20)) {
            requestCandles(0);
        }
    }

    private boolean valid() {
        return minecraft != null && minecraft.player != null && minecraft.player.containerMenu == parent.getMenu()
                && parent.getMenu().stillValid(minecraft.player);
    }

    private void request(Query query, long offset) {
        String interval = query == Query.HISTORY && tab == Tab.HISTORY ? filter.name() : prefs.interval;
        if (valid()) ExchangeWire.request(new ExchangeWire.Request(menu, query, prefs.asset, interval,
                query == Query.ACCOUNT && tab == Tab.PORTFOLIO ? portfolioPeriod : offset, futures()));
    }

    private void requestCandles(long before) {
        if (!candlePending && canLoadCandles() && tick - candleRequested >= 20) {
            candleRequested = lastChart = tick;
            candlePending = true;
            request(Query.CANDLES, before);
        }
    }

    public void receive(ExchangeWire.Reply message) {
        if (message.menu() != menu || !valid()) return;
        switch (message.query()) {
            case QUOTES -> {
                health = message.health();
                var values = message.futures() ? future : spot;
                values.clear();
                message.quotes().forEach(value -> values.put(value.asset(), value));
                drawerRows = null;
                if (message.futures()) futuresNanos = System.nanoTime();
                else spotNanos = System.nanoTime();
                if (tab == Tab.SPOT) syncSpotForm();
                else if (futures()) syncProtection();
                if (message.futures() == futures()) {
                    if (trading() && !chart.hasData()) requestCandles(0);
                }
            }
            case ACCOUNT -> {
                updateAccount(message.account());
                loadedPortfolioPeriod = (int) message.offset();
            }
            case HISTORY -> {
                if (tab == Tab.HISTORY && message.interval().equals(filter.name()) && message.offset() == 0) {
                    historyUnavailable = message.history() == null;
                    if (!historyUnavailable) {
                        history = message.history();
                        historyLoaded = true;
                    }
                    historyRetryAt = historyUnavailable ? tick + 100 : 0;
                } else if (ExchangeChart.INTERVALS.contains(message.interval())) {
                    recentUnavailable = message.history() == null;
                    if (!recentUnavailable) {
                        recent = message.history();
                        recentLoaded = true;
                    }
                    recentRetryAt = recentUnavailable ? tick + 100 : 0;
                }
            }
            case CANDLES -> {
                if (message.asset() == prefs.asset && message.interval().equals(prefs.interval)
                        && message.futures() == futures()) {
                    candlePending = false;
                    candleState = message.candleState() == null ? "API_ERROR" : message.candleState();
                    chart.merge(message.candles(), message.offset() != 0);
                    if (message.offset() > 0 && message.candles().isEmpty() && candleState.equals("LIVE")) chart.historyEnd();
                }
            }
        }
    }

    private void updateAccount(ExchangeWire.Account next) {
        if (pendingCancel != null && cancelAcknowledged && account != null && next != null) {
            var current = pendingFutures ? next.futuresOrders() : next.spotOrders();
            if (current.stream().noneMatch(order -> order.id().equals(pendingCancel))) {
                closingOrder = new ClosingOrder(pendingOrder, pendingOrderIndex, pendingFutures, System.nanoTime());
                if (pendingCancel.equals(selectedOrder)) selectedOrder = null;
                pendingCancel = null;
            }
        }
        account = next;
        accountUnavailable = next == null;
        ownedAssets = next == null ? List.of() : next.holdings().stream().filter(row -> row.total().signum() > 0).toList();
        var availableOrders = orders();
        orderHover.keySet().removeIf(id -> availableOrders.stream().noneMatch(row -> row.id().equals(id)));
    }

    private static boolean isCancellation(Component message, String id) {
        if (message.getContents() instanceof TranslatableContents content
                && (content.getKey().endsWith(".order_cancelled") || content.getKey().endsWith(".limit_cancelled"))
                && content.getArgs().length == 1 && id.equals(content.getArgs()[0])) return true;
        return message.getSiblings().stream().anyMatch(child -> isCancellation(child, id));
    }

    private void requestCancel(ExchangeWire.Order row) {
        if (pendingCancel != null) return;
        pendingCancel = row.id();
        pendingOrder = row;
        pendingOrderIndex = Math.max(0, orders().indexOf(row));
        pendingFutures = futures();
        pendingCancelSince = tick;
        cancelAcknowledged = false;
        send((futures() ? "futures limit " : "order ") + "cancel " + row.id());
    }

    public void notice(ExchangeWire.Notice notice) {
        if (notice.menu() != menu || transition.closing()) return;
        if (pendingCancel != null && !cancelAcknowledged) {
            cancelAcknowledged = isCancellation(notice.text(), pendingCancel);
            if (!cancelAcknowledged) pendingCancel = null;
        }
        var buttons = new ArrayList<Choice>();
        collectChoices(notice.text(), buttons);
        if (!buttons.isEmpty()) {
            if (buttons.size() == 1) buttons.add(new Choice(label("cancel"), this::dismiss, MUTED));
            var description = withoutButtons(notice.text()).copy();
            showDialog(new Dialog(description, buttons, null));
            modalCoin = confirmationCoin(notice.text());
        } else {
            toast(withoutButtons(notice.text()));
            request(Query.ACCOUNT, 0);
            if (tab == Tab.HISTORY) requestHistory();
        }
    }

    private void collectChoices(Component component, List<Choice> buttons) {
        ClickEvent click = component.getStyle().getClickEvent();
        if (click != null && click.getAction() == ClickEvent.Action.RUN_COMMAND) {
            String command = click.getValue();
            if (command.matches("/projecte_crypto (?:futures (?:confirm|decline)|transfer_confirm) [0-9a-f-]{36}")) {
                buttons.add(new Choice(label(command.contains("decline") ? "cancel" : "confirm"), () -> {
                    dismiss();
                    send(command.substring("/projecte_crypto ".length()));
                }, command.contains("decline") ? RED : GREEN));
            }
            return;
        }
        if (component.getContents() instanceof TranslatableContents contents) {
            for (Object value : contents.getArgs()) if (value instanceof Component child) collectChoices(child, buttons);
        }
        component.getSiblings().forEach(child -> collectChoices(child, buttons));
    }

    private static MarketAsset confirmationCoin(Component text) {
        if (text.getContents() instanceof TranslatableContents data) {
            if (data.getKey().endsWith(".futures.summary") && data.getArgs().length > 1) {
                try { return MarketAsset.valueOf(data.getArgs()[1].toString()); }
                catch (IllegalArgumentException ignored) { return null; }
            }
            for (Object argument : data.getArgs()) {
                if (argument instanceof Component child) {
                    MarketAsset asset = confirmationCoin(child);
                    if (asset != null) return asset;
                }
            }
        }
        return null;
    }

    private static Component withoutButtons(Component text) {
        if (text.getStyle().getClickEvent() != null) return Component.empty();
        var result = text.plainCopy().withStyle(text.getStyle());
        if (text.getContents() instanceof TranslatableContents data) {
            Object[] args = data.getArgs().clone();
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof Component component) args[i] = withoutButtons(component);
            }
            String key = data.getKey();
            if (key.endsWith(".futures.summary")) {
                result = Component.literal(args[1] + " · ").append((Component) args[2]).append(" · " + args[3] + "×\n")
                        .append(label("margin")).append(" " + moneyArgument(args[4]) + " USDT  ·  ")
                        .append(label("notional", moneyArgument(args[5]))).append("\n")
                        .append(label("entry")).append(" " + quoteArgument(args[6]) + "  ·  ")
                        .append(label("liquidation")).append(" " + quoteArgument(args[7]));
            } else if (key.endsWith(".futures.closed")) {
                result = label("position_result", moneyArgument(args[1]), moneyArgument(args[2]));
            } else if (key.endsWith(".futures.close_preview")) {
                result = Component.translatable(key, args[0]).append("\n").append(label("no_fee"));
            } else if (key.endsWith(".futures.open_preview") || key.endsWith(".futures.limit_preview")) {
                result = label("price_warning").append("\n").append((Component) args[0]);
            } else if (key.endsWith(".futures.close_estimate")) {
                result = Component.literal("\n").append(label("position_result", moneyArgument(args[1]), moneyArgument(args[2])));
            } else if (key.equals(KEY + "transfer_gross") || key.equals(KEY + "transfer_fee") || key.equals(KEY + "transfer_net")) {
                String amount = args[0].toString();
                if (amount.endsWith(" USDT")) amount = moneyArgument(amount.substring(0, amount.length() - 5)) + " USDT";
                result = Component.translatable(key, amount).withStyle(text.getStyle());
            } else if (key.equals("chat.projecte_crypto.transfer_confirm") || key.endsWith(".spot_bought") || key.endsWith(".spot_sold")) {
                int amount = key.equals("chat.projecte_crypto.transfer_confirm") ? 1 : 2;
                args[amount] = moneyArgument(args[amount]);
                result = Component.translatable(key, args).withStyle(text.getStyle());
            } else if (key.endsWith(".futures.rules")) {
                result = Component.literal("\n").append(label("stop")).append(" " + args[0] + "  ·  ")
                        .append(label("take")).append(" " + args[1] + "  ·  " + args[2]);
            } else if (key.endsWith(".futures.long") || key.endsWith(".futures.short")) {
                result = label(key.substring(key.lastIndexOf('.') + 1));
            } else if (key.endsWith(".spot_failed") || key.endsWith(".futures.invalid")) {
                result = label("trade_rejected");
            } else if (key.endsWith(".order_saved") || key.endsWith(".order_cancelled")
                    || key.endsWith(".futures.limit_saved") || key.endsWith(".futures.limit_cancelled")
                    || key.endsWith(".futures.protected")) {
                result = label("change_saved");
            } else {
                result = Component.translatable(key, args).withStyle(text.getStyle());
            }
        }
        for (Component child : text.getSiblings()) result.append(withoutButtons(child));
        return result;
    }

    private static String moneyArgument(Object value) {
        String raw = value instanceof Component component ? component.getString() : value.toString();
        try {
            String amount = CompactAmounts.moneyFull(new BigDecimal(raw));
            return raw.startsWith("+") ? "+" + amount : amount;
        } catch (NumberFormatException ignored) {
            return raw;
        }
    }

    private static String quoteArgument(Object value) {
        try { return CompactAmounts.previewQuote(new BigDecimal(value.toString())); }
        catch (NumberFormatException ignored) { return value.toString(); }
    }

    private void send(String command) {
        if (valid() && transition.interactive()) {
            ExchangeWire.action(new ExchangeWire.Action(menu, command));
            playSound();
        }
    }

    private void trade() {
        var limits = calculateTradeLimit();
        if (!limits.canSubmit()) {
            toast(label(limits.exceeded() ? "trade_limit_exceeded"
                    : quote() == null ? "market_unavailable" : "invalid_amount"));
            return;
        }
        rememberForm();
        if (!positive(amountText)) { toast(label("invalid_amount")); return; }
        if (!kind.equals("market") && !positive(thresholdText)) { toast(label("invalid_amount")); return; }
        String asset = prefs.asset.name();
        if (futures()) {
            String basic = asset + (buying ? " long " : " short ") + amountText + " " + prefs.leverage;
            var preview = futurePreview();
            if (preview == null || stopReturn != null && entryTrigger(preview, true, stopReturn) == null
                    || takeReturn != null && entryTrigger(preview, false, takeReturn) == null) {
                toast(label("invalid_trigger"));
                return;
            }
            String stopValue = protectionArgument(stopText, stopReturn);
            String takeValue = protectionArgument(takeText, takeReturn);
            String protection = stopValue.equals("0") && takeValue.equals("0") ? "" : " protection " + stopValue + " " + takeValue;
            send(kind.equals("limit") ? "futures limit create " + basic + " " + thresholdText + protection
                    : "futures open " + basic + protection);
        } else if (kind.equals("market")) {
            send("spot " + (buying ? "buy " : "sell ") + asset + " " + amountText);
        } else {
            send("order create " + asset + " " + kind + (buying ? " buy " : " sell ") + amountText + " " + thresholdText);
        }
    }

    private static String protectionArgument(String text, BigDecimal relative) {
        return relative != null ? "r" + relative.toPlainString() : positive(text) ? text : "0";
    }

    private void changeKind() {
        List<String> choices = futures() || buying ? List.of("market", "limit")
                : List.of("market", "limit", "stop_loss", "take_profit", "trailing_absolute", "trailing_percent");
        var buttons = choices.stream().map(choice -> new Choice(label(choice), () -> {
            kind = choice;
            dismiss();
            refreshWidgets();
        }, VIOLET)).toList();
        showDialog(new Dialog(label("order_type"), buttons, null));
    }

    private TradeLimit calculateTradeLimit() {
        if (account == null || amount == null) return UNKNOWN_LIMIT;
        String value = amount.getValue();
        BigDecimal entered = positive(value) ? new BigDecimal(value) : BigDecimal.ZERO;
        if (futures()) {
            var capacity = account.futuresCapacity();
            var entry = futuresEntryPrice();
            if (capacity == null || entry == null) return UNKNOWN_LIMIT;
            int rules = (stopReturn != null || positive(stop == null ? stopText : stop.getValue()) ? 1 : 0)
                    + (takeReturn != null || positive(take == null ? takeText : take.getValue()) ? 1 : 0);
            boolean limitOrder = kind.equals("limit");
            int needed = limitOrder ? Math.max(1, rules) : rules;
            boolean available = (limitOrder || capacity.positionSpace()) && needed <= capacity.orderSlots()
                    && capacity.margin().compareTo(MIN_TRADE_USDT) >= 0;
            BigDecimal margin = available ? capacity.margin() : BigDecimal.ZERO;
            BigDecimal coins = FuturesMath.quantity(margin.multiply(BigDecimal.valueOf(prefs.leverage)), entry);
            boolean exceeded = entered.compareTo(margin) > 0;
            return new TradeLimit(margin, coins, exceeded, !exceeded && quote() != null
                    && entered.compareTo(MIN_TRADE_USDT) >= 0 && futurePreview() != null);
        }
        var rate = spotTradePrice();
        var held = holding(prefs.asset);
        if (rate == null || held == null || buying && held.availableSupply() == null) return UNKNOWN_LIMIT;
        BigDecimal cap = buying ? account.free().divide(rate, 8, RoundingMode.DOWN).min(held.availableSupply()) : held.free();
        cap = cap.min(com.sss.projectecrypto.economy.ExchangeRates.MAX_USDT).max(BigDecimal.ZERO).setScale(8, RoundingMode.DOWN);
        if (cap.multiply(rate).compareTo(MIN_TRADE_USDT) < 0) cap = BigDecimal.ZERO;
        if (spotByTotal && spotTotal != null && positive(spotTotal.getValue())) {
            entered = new BigDecimal(spotTotal.getValue()).divide(rate, 8, RoundingMode.DOWN);
        }
        boolean exceeded = entered.compareTo(cap) > 0;
        return new TradeLimit(cap, cap, exceeded, !exceeded && positive(value)
                && new BigDecimal(value).multiply(rate).compareTo(MIN_TRADE_USDT) >= 0);
    }

    private void setPortion(int percent) {
        var cap = calculateTradeLimit().inputCap();
        if (cap == null || cap.signum() <= 0) return;
        spotByTotal = false;
        updateField(amount, CompactAmounts.exact(cap.multiply(BigDecimal.valueOf(percent)).movePointLeft(2).setScale(8, RoundingMode.DOWN)));
        syncSpotForm();
    }

    private void exchange() { cashExchange(true); }

    private void cashExchange(boolean buy) {
        buyUsdt = buy;
        showDialog(new Dialog(label("exchange"), List.of(), null));
        cashForm = CashForm.EXCHANGE;
        createCashFields("", "");
        request(Query.ACCOUNT, 0);
    }

    private void transfer() {
        showDialog(new Dialog(label("transfer"), List.of(), null));
        transferAsset = null;
        cashForm = CashForm.TRANSFER;
        createCashFields("", "");
    }

    private void createCashFields(String primary, String secondary) {
        Area area = modalBox();
        if (cashForm == CashForm.TRANSFER) {
            modalSecond = new ExchangeField(font, new Area(area.x() + 12, area.y() + 55, area.width() - 24, 17),
                    label("recipient"), prefs.modernStyle, this::fieldFont, () -> prefs.animationSpeed);
            modalSecond.setMaxLength(16);
            modalSecond.setFilter(value -> value.matches("[A-Za-z0-9_]{0,16}"));
            modalSecond.setValue(secondary);
        }
        String unit = cashForm == CashForm.TRANSFER && transferAsset != null ? transferAsset.name() : "USDT";
        modalInput = new ExchangeField(font, new Area(area.x() + 12, area.y() + (cashForm == CashForm.EXCHANGE ? 47 : 75),
                area.width() - 24, 19), label("amount_unit", unit), prefs.modernStyle, this::fieldFont, () -> prefs.animationSpeed);
        modalInput.setMaxLength(34);
        modalInput.setFilter(value -> value.matches("[0-9]{0,25}(\\.[0-9]{0,8})?"));
        modalInput.setValue(primary);
        modalInput.setFocused(modalSecond == null);
        if (modalSecond != null) modalSecond.setFocused(true);
    }

    private void submitCash() {
        modalError = null;
        String amount = modalInput.getValue();
        if (!positive(amount)) { modalError = label("invalid_amount"); return; }
        if (cashForm == CashForm.TRANSFER) {
            var available = transferAvailable();
            if (available == null || new BigDecimal(amount).compareTo(available) > 0) {
                modalError = label(available == null ? "unavailable" : "transfer_insufficient");
                return;
            }
            String name = modalSecond.getValue();
            if (name.isEmpty()) { modalError = label("recipient"); return; }
            String command = transferAsset == null ? "transfer " + name + " " + amount
                    : "transfer_asset " + name + " " + transferAsset.name() + " " + amount;
            dismiss();
            send(command);
        } else if (account != null && account.rates() != null) {
            BigDecimal value = new BigDecimal(amount);
            if (!validExchange(value)) {
                modalError = label("invalid_amount");
                return;
            }
            String command = "exchange " + (buyUsdt ? "buy " : "sell ") + amount;
            dismiss();
            send(command);
        }
    }

    private void sellAll() {
        var holding = holding(prefs.asset);
        if (holding == null || holding.free().signum() <= 0) { toast(label("nothing_to_sell")); return; }
        if (!hasShiftDown()) { toast(label("sell_all_hint")); return; }
        send("spot sell " + holding.asset().name() + " " + holding.free().stripTrailingZeros().toPlainString());
    }

    private void manageAsset(ExchangeWire.Holding item) {
        var asset = item.asset();
        var quote = freshRow(asset, false);
        var details = label("holding_details", asset.displayName(), CompactAmounts.localized(CompactAmounts.exact(item.total())),
                CompactAmounts.localized(CompactAmounts.exact(item.free())),
                CompactAmounts.localized(CompactAmounts.exact(item.total().subtract(item.free()))),
                price(quote == null ? null : item.total().multiply(quote.price())));
        showDialog(new Dialog(details, List.of(
                new Choice(label("buy"), () -> openAssetChart(asset, true), GREEN),
                new Choice(label("sell"), () -> openAssetChart(asset, false), RED),
                new Choice(label("sell_all"), () -> {
                    dismiss();
                    sellAll();
                }, RED),
                new Choice(label("open_chart"), () -> openAssetChart(asset, true), VIOLET)), null));
        modalCoin = asset;
    }

    private void openAssetChart(MarketAsset asset, boolean buy) {
        dismiss();
        prefs.asset = asset;
        buying = buy;
        switchTab(Tab.SPOT);
    }

    private void managePosition(ExchangeWire.Position position) {
        String id = position.id();
        var actions = new ArrayList<Choice>();
        actions.add(new Choice(label("close_position"), () -> { dismiss(); send("futures close " + id); }, ORANGE));
        actions.add(new Choice(label("increase"), () -> prompt(label("increase"), value ->
                positive(value) ? "futures increase " + id + " " + value : null, ""), BLUE));
        actions.add(new Choice(label("add_margin"), () -> prompt(label("add_margin"), value ->
                positive(value) ? "futures margin " + id + " " + value : null, ""), VIOLET));
        for (String rule : List.of("stop_loss", "take_profit", "trailing_absolute", "trailing_percent")) {
            actions.add(new Choice(label(rule), () -> editProtection(position, rule), MUTED));
        }
        showDialog(new Dialog(label("manage_position", position.asset().name()), actions, null));
    }

    private void manageOrder(ExchangeWire.Order order) {
        selectedOrder = order.id();
        showDialog(new Dialog(label("manage_order", order.asset().name()), List.of(
                new Choice(label("edit"), () -> editOrder(order), BLUE),
                new Choice(label("close"), () -> { dismiss(); requestCancel(order); }, RED)), null));
    }

    private void editProtection(ExchangeWire.Position position, String rule) {
        if (rule.equals("stop_loss") || rule.equals("take_profit")) {
            openProtection(position, rule.equals("stop_loss"));
            return;
        }
        prompt(label("protection_value", label(rule)), value -> decimalInput(value) && !value.isBlank() && !value.equals(".")
                ? "futures protect " + position.id() + " " + rule + " " + value : null, "");
    }

    private void openProtection(ExchangeWire.Position position, boolean stopRule) {
        showDialog(new Dialog(label(stopRule ? "stop_loss" : "take_profit"), List.of(), value ->
                position == null || !decimalInput(value) || value.equals(".") ? null
                        : "futures protect " + position.id() + (stopRule ? " stop_loss " : " take_profit ")
                        + protectionArgument(value, modalReturn)));
        protectingPosition = position;
        protectionForm = true;
        protectionForStop = stopRule;
        createModalInput();
        var value = position == null ? stopRule ? stopText : takeText
                : CompactAmounts.exact(stopRule ? position.stop() : position.take());
        updateField(modalInput, value);
        modalReturn = position == null ? stopRule ? stopReturn : takeReturn : null;
    }

    private FuturePreview protectionPreview() {
        var position = protectingPosition;
        if (position == null) return futurePreview();
        return new FuturePreview(position.margin(), position.entry(), position.size(), position.quantity(),
                position.liquidation(), position.side().equals("LONG"));
    }

    private BigDecimal modalTrigger(BigDecimal roi) {
        if (protectingPosition == null) return entryTrigger(protectionPreview(), protectionForStop, roi);
        BigDecimal value = trigger(protectionPreview(), protectionForStop, roi);
        if (value == null) return null;
        var current = freshRow(protectingPosition.asset(), true);
        if (current == null || current.mark() == null) return value;
        boolean greater = protectingPosition.side().equals("LONG") != protectionForStop;
        return current.mark().compareTo(value) == 0 || (value.compareTo(current.mark()) > 0) != greater ? null : value;
    }

    private Area protectionQuick(Area area, int index) {
        int width = (area.width() - 22) / 5;
        return new Area(area.x() + 11 + index * width, modalInput.getY() - 18, width - 2, 14);
    }

    private void editOrder(ExchangeWire.Order order) {
        showDialog(new Dialog(label("manage_order", order.asset().name()), List.of(), null));
        editingOrder = order;
        createModalInput();
        modalInput.setValue(CompactAmounts.exact(order.amount()));
        modalSecond.setValue(CompactAmounts.exact(order.trigger()));
    }

    private void prompt(Component description, Function<String, String> action, String initial) {
        showDialog(new Dialog(description, List.of(), action));
        if (modalInput != null) modalInput.setValue(initial);
    }

    private void assetInfo() {
        showDialog(new Dialog(label("asset_info"), List.of(new Choice(label("close"), this::dismiss, VIOLET)), null));
        assetDetails = true;
    }

    private void renderAssetInfo(GuiGraphics graphics, Area area) {
        var asset = prefs.asset;
        var row = marketRows().get(asset);
        var quote = quote();
        var holding = holding(asset);
        boolean compact = area.height() < 177;
        int icon = compact ? 23 : 34;
        int center = area.x() + area.width() / 2;
        CoinAtlas.draw(graphics, asset.name(), center - icon / 2, area.y() + 6, icon);
        var title = Component.literal(asset.displayName() + " · " + asset.name());
        int titleWidth = Math.min(area.width() - 12, textWidth(title.getString(), true));
        text(graphics, title, center - titleWidth / 2, area.y() + icon + 9, titleWidth, TEXT, true);
        int y = area.y() + icon + 21;
        int half = (area.width() - 16) / 2;
        numberText(graphics, new Area(area.x() + 8, y, half, 15), 2, quote == null ? null : quote.price(), " USDT", BLUE, true);
        var change = quote == null ? null : quote.change();
        Area changeBox = new Area(area.x() + 9 + half, y, half, 15);
        fitText(graphics, CompactAmounts.money(change) + (change == null ? "" : "%"),
                changeBox.x() + 5, changeBox.y() + 3, changeBox.width() - 10, signColor(change));
        hoverExact(changeBox, change, "%");
        String[] names = {"cap", "volume", "high", "low", "supply", "world", "supply_free", "own"};
        BigDecimal[] values = {row == null ? null : row.cap(), quote == null ? null : quote.volume(),
                quote == null ? null : quote.high(), quote == null ? null : quote.low(), row == null ? null : row.supply(),
                holding == null ? null : holding.worldTotal(), holding == null ? null : holding.availableSupply(),
                holding == null ? null : holding.total()};
        Area cards = new Area(area.x() + 8, y + 17, area.width() - 13, area.height());
        for (int i = 0; i < names.length; i++) {
            Area card = gridCard(cards, i, 4, compact ? 24 : 28);
            int color = i >= 5 ? VIOLET : i == 2 ? GREEN : i == 3 ? RED : TEXT;
            if (i == 0) metric(graphics, card, label(names[i]), values[i], color);
            else {
                pixelFrame(graphics, card, CARD_FRAME, 0xff20223b);
                text(graphics, label(names[i]), card.x() + 6, card.y() + 3, card.width() - 12, MUTED, false);
                numberText(graphics, new Area(card.x(), card.y() + 11, card.width(), 12), 6, values[i], i == 2 || i == 3 ? "$" : "", color, false);
                hoverExact(card, values[i], i == 2 || i == 3 ? "$" : "");
            }
        }
        if (values[4] != null && values[4].signum() > 0 && values[5] != null) {
            Area track = new Area(area.x() + 8, area.bottom() - 36, area.width() - 16, 4);
            rounded(graphics, track, 2, LINE);
            int fill = Math.min(track.width(), (int) (track.width() * values[5].divide(values[4], 8, RoundingMode.DOWN).doubleValue()));
            if (fill > 0) rounded(graphics, new Area(track.x(), track.y(), fill, 4), 2, VIOLET);
        }
    }

    private void requestHistory() {
        request(Query.HISTORY, 0);
        historyRetryAt = tick + 40;
    }

    private void requestRecent() {
        request(Query.HISTORY, 0);
        recentRetryAt = tick + 40;
    }

    private void changeChart() {
        chart.clear();
        selectedPosition = selectedOrder = null;
        candlePending = false;
        drawerRows = null;
        candleState = "WAITING";
        lastChart = tick - 20;
        drawer = false;
        refreshWidgets();
    }

    private ExchangeWire.Holding holding(MarketAsset market) {
        if (account == null) return null;
        return account.holdings().stream().filter(item -> item.asset() == market).findFirst().orElse(null);
    }

    private ExchangeWire.Position position(String id) {
        if (account == null) return null;
        return account.positions().stream().filter(row -> row.id().equals(id)).findFirst().orElse(null);
    }

    private List<ExchangeWire.Order> orders() {
        return account == null ? List.of() : futures() ? account.futuresOrders() : account.spotOrders();
    }

    private EnumMap<MarketAsset, ExchangeWire.Quote> marketRows() { return futures() ? future : spot; }

    private ExchangeWire.Quote quote() {
        return freshRow(prefs.asset, futures());
    }

    private ExchangeWire.Quote freshRow(MarketAsset asset, boolean futuresMode) {
        long now = System.nanoTime();
        var row = (futuresMode ? future : spot).get(asset);
        long received = futuresMode ? futuresNanos : spotNanos;
        return received != 0 && row != null && row.price() != null
                && now - received + row.ageMillis() * 1_000_000L <= QUOTE_TTL ? row : null;
    }

    private boolean canLoadCandles() {
        var row = marketRows().get(prefs.asset);
        return row != null && row.status().equals("TRADING");
    }

    private static String price(BigDecimal value) { return CompactAmounts.format(value); }
    private static boolean positive(String text) {
        return decimalInput(text) && !text.isBlank() && !text.equals(".") && new BigDecimal(text).signum() > 0;
    }

    @Override
    @SuppressWarnings("deprecation")
    public void render(GuiGraphics graphics, int mx, int my, float partial) {
        if (window == null) return;
        double time = transition.progress();
        if (transition.closing() && time <= 0) {
            minecraft.setScreen(valid() ? parent : null);
            return;
        }
        float opacity = ExchangeTransition.opacity(time);
        int dim = Math.round(0x99 * opacity);
        if (dim > 0) graphics.fill(0, 0, width, height, tint(0xff050917, dim));
        if (time >= 1) {
            transition.release(minecraft);
            graphics.drawManaged(() -> drawFrame(graphics, mx, my, partial));
        } else {
            transition.render(graphics, minecraft, opacity,
                    () -> graphics.drawManaged(() -> drawFrame(graphics, -1, -1, partial)));
        }
    }

    private void drawFrame(GuiGraphics graphics, int mx, int my, float partial) {
        visibleLists.clear();
        orderTargets.clear();
        positionTargets.clear();
        positionBody = null;
        mouseX = mx;
        mouseY = my;
        exactTooltip = null;
        tradeLimit = trading() && !fullscreen ? calculateTradeLimit() : UNKNOWN_LIMIT;
        long now = System.nanoTime();
        double elapsed = Math.max(0, Math.min(.05, (now - drawerTime) / 1_000_000_000.0));
        drawerTime = now;
        double step = elapsed * prefs.animationSpeed * 6;
        frameStep = step;
        drawerProgress = drawer ? Math.min(1, drawerProgress + step) : Math.max(0, drawerProgress - step);
        var halo = new Area(window.x() - 2, window.y() - 2, window.width() + 4, window.height() + 4);
        rounded(graphics, halo, 8, tint(VIOLET, 56));
        rounded(graphics, window, 7, VIOLET);
        rounded(graphics, window.inset(1), 6, WINDOW);
        renderHeader(graphics);
        if (trading()) renderTrading(graphics, mx, my);
        else {
            surface(graphics, content, PANEL);
            if (tab == Tab.PORTFOLIO) renderPortfolio(graphics);
            else if (tab == Tab.HISTORY) {
                renderHistory(graphics, history, content, bodyScroll, true);
            }
            else renderSettings(graphics);
        }
        renderFooter(graphics);
        if (search != null) search.setVisible(drawerProgress >= .9);
        if (drawerSort != null) drawerSort.visible = drawerProgress >= .9;
        boolean modal = welcome || dialog != null;
        super.render(graphics, modal ? -1 : mx, modal ? -1 : my, partial);
        renderBalances(graphics);
        if (statusText != null && tick < statusUntil && dialog == null && !welcome) {
            Area notice = new Area(window.x() + 9, window.bottom() - 36, window.width() - 18, 17);
            surface(graphics, notice, PANEL);
            text(graphics, statusText, notice.x() + 5, notice.y() + 4, notice.width() - 10, TEXT, false);
        }
        if (welcome || dialog != null) renderDialog(graphics, mx, my, partial);
        else if (exactTooltip != null) drawTooltip(graphics, exactTooltip, mx, my);
    }

    private void renderHeader(GuiGraphics graphics) {
        int x = window.x() + 7, y = window.y() + 4;
        graphics.flush();
        graphics.blit(LOGO, x, y, 28, 28, 0F, 0F, 200, 200, 200, 200);
        if (window.width() >= 480) {
            text(graphics, Component.literal("ProjectE"), x + 32, y + 4, 96, TEXT, true);
            text(graphics, Component.literal("Crypto Exchange"), x + 32, y + 15, 87, VIOLET, true);
        }
        graphics.hLine(window.x() + 2, window.right() - 3, window.y() + 33, LINE);
    }

    private void renderBalances(GuiGraphics graphics) {
        if (usdtBadge == null || emcBadge == null) return;
        BigDecimal free = account == null ? null : account.free();
        BigDecimal emcValue = account == null || account.emc() == null ? null : new BigDecimal(account.emc());
        renderBalanceGroup(graphics, usdtBadge, free, true);
        renderBalanceGroup(graphics, emcBadge, emcValue, false);
        hoverMoney(usdtBadge, free, " USDT");
        hoverExact(emcBadge, emcValue, " EMC");
    }

    private void renderBalanceGroup(GuiGraphics graphics, Area badge, BigDecimal balance, boolean usdt) {
        int prefixWidth = usdt ? 11 : textWidth("EMC", false);
        int gap = 3;
        int maxValueWidth = badge.width() - 8 - prefixWidth - gap;
        if (maxValueWidth <= 0) return;
        String value = usdt ? CompactAmounts.dollars(CompactAmounts.money(balance)) : CompactAmounts.groupedExact(balance);
        if (textWidth(value, false) > maxValueWidth) {
            String compact = usdt ? CompactAmounts.compactMoney(balance) : CompactAmounts.format(balance);
            value = usdt ? CompactAmounts.dollars(compact) : compact;
        }
        int measuredValueWidth = textWidth(value, false);
        int valueWidth = Math.min(maxValueWidth, measuredValueWidth);
        int x = badge.x() + (badge.width() - prefixWidth - gap - valueWidth) / 2;
        int textY = badge.y() + (badge.height() - font.lineHeight) / 2;
        if (usdt) CoinAtlas.draw(graphics, "USDT", x, badge.y() + (badge.height() - 11) / 2, 11);
        else {
            int max = prefixWidth + 1;
            text(graphics, Component.literal("EMC"), x + 1, textY, max, 0xff695331, false);
            text(graphics, Component.literal("EMC"), x, textY + 1, max, 0xff8f6e36, false);
            text(graphics, Component.literal("EMC"), x, textY, max, 0xffffd66a, false);
        }
        int valueX = x + prefixWidth + gap;
        if (measuredValueWidth <= maxValueWidth) {
            text(graphics, Component.literal(value), valueX, textY + 1, valueWidth + 1, TEXT, false);
        } else fitText(graphics, value, valueX, textY + 1, valueWidth, TEXT);
    }

    private void fitText(GuiGraphics graphics, String value, int x, int y, int max, int color) {
        fitText(graphics, value, x, y, max, color, 1F);
    }

    private void fitText(GuiGraphics graphics, String value, int x, int y, int max, int color, float maxScale) {
        if (max <= 0) return;
        int length = textWidth(value, false);
        float scale = Math.min(maxScale, max / (float) Math.max(1, length));
        graphics.pose().pushPose();
        graphics.pose().translate(x, y + (1 - scale) * 4, 0);
        graphics.pose().scale(scale, scale, 1);
        text(graphics, Component.literal(value), 0, 0, length + 1, color, false);
        graphics.pose().popPose();
    }

    private void numberText(GuiGraphics graphics, Area box, int padding, BigDecimal number, String unit, int color, boolean right) {
        int max = box.width() - padding - 4;
        if (max <= 0) return;
        boolean dollar = unit.equals("$");
        String value = number == null ? "—"
                : dollar ? CompactAmounts.quote(number) : CompactAmounts.groupedExact(number) + unit;
        for (int precision = 8; number != null && textWidth(value, false) > max && precision >= 1; precision--) {
            String compact = CompactAmounts.format(number, precision);
            value = dollar ? CompactAmounts.dollars(compact) : compact + unit;
            if (textWidth(value, false) <= max) break;
        }
        int length = textWidth(value, false);
        int x = right ? box.right() - 4 - Math.min(length, max) : box.x() + padding;
        int y = box.y() + (box.height() - 9) / 2;
        fitText(graphics, value, x, y, max, color);
        hoverExact(box, number, unit);
    }

    private void moneyText(GuiGraphics graphics, Area box, BigDecimal amount, String unit, int color, boolean right) {
        int width = box.width() - 6;
        if (width <= 0) return;
        boolean withDollar = unit.isEmpty() || unit.equals("$");
        String value = withDollar ? CompactAmounts.dollars(CompactAmounts.money(amount))
                : CompactAmounts.money(amount) + (amount == null ? "" : unit);
        int left = right ? box.right() - 3 - Math.min(width, textWidth(value, false)) : box.x() + 3;
        fitText(graphics, value, left, box.y() + (box.height() - 9) / 2, width, color);
        hoverMoney(box, amount, withDollar ? "$" : unit);
    }

    private void hoverMoney(Area area, BigDecimal amount, String unit) {
        if (area.contains(mouseX, mouseY) && amount != null) {
            String full = CompactAmounts.moneyFull(amount);
            exactTooltip = Component.literal(unit.equals("$") ? CompactAmounts.dollars(full) : full + unit);
        }
    }

    private void renderTrading(GuiGraphics graphics, int mx, int my) {
        surface(graphics, quoteBar, PANEL);
        int x = quoteBar.x() + 78, y = quoteBar.y() + 7;
        CoinAtlas.draw(graphics, prefs.asset.name(), x, y, 15);
        text(graphics, Component.literal(prefs.asset.name() + "/USDT"), x + 18, y + 2, Math.min(76, quoteBar.right() - x - 69), TEXT, true);
        var quote = quote();
        if (quoteBar.width() > 232) {
            var area = new Area(x + 101, y - 2, 76, 17);
            numberText(graphics, area, 0, quote == null ? null : quote.price(), "$", quote == null ? MUTED : GREEN, false);
            if (quote != null) hoverExact(area, quote.price(), " USDT");
            if (quoteBar.width() > 375) {
                int start = x + 178;
                int cell = Math.max(25, (quoteBar.right() - 51 - start) / 4);
                if (quote != null) {
                    int color = quote.change() != null && quote.change().signum() < 0 ? RED : GREEN;
                    marketStat(graphics, start, y, cell, "change", quote.change(), "%", color);
                    marketStat(graphics, start + cell, y, cell, "high", quote.high(), "$", TEXT);
                    marketStat(graphics, start + cell * 2, y, cell, "low", quote.low(), "$", TEXT);
                    marketStat(graphics, start + cell * 3, y, cell, "volume", quote.volume(), "", TEXT);
                }
            }
        } else {
            var area = new Area(x + 18, y + 10, Math.max(12, quoteBar.right() - x - 69), 13);
            numberText(graphics, area, 0, quote == null ? null : quote.price(), "$", quote == null ? MUTED : GREEN, false);
            if (quote != null) hoverExact(area, quote.price(), " USDT");
        }
        surface(graphics, chartPanel, CHART);
        if (chart.hasData() && chartPlot.height() >= 20) {
            boolean covered = shownDrawer().contains(mx, my) || dialog != null || welcome;
            chart.render(graphics, chartText, chartPlot, covered ? -1 : mx, covered ? -1 : my,
                    prefs.interval, prefs.volumeBars, prefs.line, prefs.autoScale,
                    quote == null ? null : quote.price(), tradingLines(), !futures() && account != null && account.markerAsset() == prefs.asset
                            ? account.markers() : List.of());
        }
        if (quote == null || !chart.hasData()) {
            var raw = marketRows().get(prefs.asset);
            Component reason = raw != null && (raw.status().equals("DELISTED") || raw.status().equals("PAUSED"))
                    ? label("pair_unavailable")
                    : quote != null ? label(candlePending ? "loading_chart" : candleState.equals("LIVE") ? "loading_chart" : healthKey(candleState))
                    : marketStatus();
            int messageY = chart.hasData() ? chartPlot.y() + 6 : chartPlot.y() + chartPlot.height() / 2;
            text(graphics, reason, chartPlot.x() + 7, messageY, chartPlot.width() - 12, MUTED, false);
        }
        if (!fullscreen) {
            surface(graphics, trade, PANEL);
            if (futures() && leverageThumb > 0) {
                Area block = new Area(trade.x() + 7, leverageThumb, trade.width() - 14, 68);
                pixelFrame(graphics, block, CARD_FRAME, CHART);
                String selected = prefs.leverage + "×";
                int valueWidth = textWidth(selected, true);
                fitText(graphics, label("leverage_heading").getString(), block.x() + 5, block.y() + 5, block.width() - valueWidth - 15, MUTED);
                text(graphics, Component.literal(selected), block.right() - valueWidth - 5, block.y() + 5, valueWidth, TEXT, true);
            }
            if (futures() && protectionY > 0) {
                for (int index = 0; index < 2; index++) {
                    Area block = new Area(trade.x() + 7, protectionY + index * (PROTECTION_HEIGHT + PANEL_GAP),
                            trade.width() - 14, PROTECTION_HEIGHT);
                    pixelFrame(graphics, block, CARD_FRAME, CHART);
                    fitText(graphics, label(index == 0 ? "stop_loss" : "take_profit").getString(),
                            block.x() + 5, block.y() + 3, block.width() - 10, MUTED);
                }
            }
            renderTradePreview(graphics);
            renderLower(graphics);
        }
        if (drawerProgress > 0) renderDrawer(graphics);
    }

    private void renderTradePreview(GuiGraphics graphics) {
        if (!futures()) {
            if (spotTotal == null) return;
            var owned = holding(prefs.asset);
            int balanceY = trade.y() + 7;
            CoinAtlas.draw(graphics, prefs.asset.name(), trade.x() + 7, balanceY - 1, 11);
            BigDecimal available = owned == null ? account == null ? null : BigDecimal.ZERO : owned.free();
            String text = prefs.asset.name() + " · " + label("available_balance", CompactAmounts.compactQuantity(available)).getString();
            Area balance = new Area(trade.x() + 21, balanceY, trade.width() - 29, 11);
            fitText(graphics, text, balance.x(), balance.y(), balance.width(), MUTED);
            hoverExact(balance, available, " " + prefs.asset.name());

            int bottom = trade.bottom() - tradeButtonHeight() - 8;
            int linesBottom = renderSpotTradeLimit(graphics);
            int top = Math.max(linesBottom + 3, bottom - 30);
            if (bottom - top < 20) return;
            Area card = new Area(trade.x() + 7, top, trade.width() - 14, bottom - top);
            pixelFrame(graphics, card, CARD_FRAME, CHART);
            int right = Math.min(69, card.width() / 3);
            int labelX = card.x() + 6, labelY = card.y() + 3;
            int labelWidth = card.width() - right - 8;
            var rate = spotTradePrice();
            BigDecimal total = rate == null || !positive(amount.getValue()) ? null : new BigDecimal(amount.getValue()).multiply(rate);
            String value = total == null ? "—" : CompactAmounts.money(total) + " USDT";
            int amountY = card.bottom() - 13;
            if (amountY - labelY >= font.lineHeight) {
                text(graphics, label("estimated_label"), labelX, labelY, labelWidth, MUTED, false);
                fitText(graphics, value, labelX, amountY, labelWidth, TEXT);
            } else {
                int row = (card.height() - 5) / 2;
                float scale = Math.min(1F, (row - 1F) / font.lineHeight);
                fitText(graphics, label("estimated_label").getString(), labelX, labelY, labelWidth, MUTED, scale);
                fitText(graphics, value, labelX, labelY + row, labelWidth, TEXT, scale);
            }
            CoinAtlas.draw(graphics, prefs.asset.name(), card.right() - right + 1, card.y() + (card.height() - 13) / 2, 13);
            fitText(graphics, prefs.asset.name(), card.right() - right + 17, card.y() + (card.height() - 9) / 2, right - 21, VIOLET);
            hoverMoney(card, total, " USDT");
            return;
        }
        var preview = futurePreview();
        int bottom = trade.bottom() - tradeButtonHeight() - 8;
        int top = Math.max(futuresControlsBottom + 4, bottom - FUTURES_PREVIEW_HEIGHT);
        if (bottom - top < MIN_FUTURES_PREVIEW_HEIGHT) {
            int lineY = bottom - font.lineHeight;
            if (lineY >= futuresControlsBottom + 1) {
                Area limit = new Area(trade.x() + 7, lineY, trade.width() - 14, font.lineHeight);
                renderTradeLimitLine(graphics, limit, label("trade_max_short").append(": " + tradeLimitCoins()), false);
            }
            return;
        }
        Area card = new Area(trade.x() + 7, top, trade.width() - 14, bottom - top);
        pixelFrame(graphics, card, CARD_FRAME, CHART);
        String[] keys = {"margin", "leverage_heading", "size_label", "entry", "liquidation", "trade_max_short"};
        String[] values = {exchangeAmount(preview == null ? null : preview.margin(), false), prefs.leverage + "×",
                exchangeAmount(preview == null ? null : preview.size(), false), CompactAmounts.previewQuote(preview == null ? null : preview.entry()),
                CompactAmounts.previewQuote(preview == null ? null : preview.liquidation()), tradeLimitCoins()};
        int line = font.lineHeight;
        int padding = Math.min(7, Math.max(2, (card.height() - keys.length * line) / 2));
        int lastOffset = card.height() - 2 * padding - line;
        int valueX = card.x() + card.width() * 47 / 100;
        for (int index = 0; index < keys.length; index++) {
            int y = card.y() + padding + index * lastOffset / (keys.length - 1);
            fitText(graphics, label(keys[index]).getString(), card.x() + 8, y, valueX - card.x() - 13, MUTED);
            fitText(graphics, values[index], valueX, y, card.right() - valueX - 8, index == 4 ? ORANGE : TEXT);
            if (index == keys.length - 1) {
                hoverExact(new Area(card.x(), y, card.width(), line), tradeLimit.coinCap(), " " + prefs.asset.name());
            }
        }
    }

    private String tradeLimitCoins() {
        var maximum = tradeLimit.coinCap();
        return maximum == null ? "—" : CompactAmounts.maximumQuantity(maximum) + " " + prefs.asset.name();
    }

    private void renderTradeLimitLine(GuiGraphics graphics, Area area, net.minecraft.network.chat.MutableComponent line, boolean inlineWarning) {
        if (inlineWarning) line.append(" · ").append(label("trade_limit_exceeded"));
        centerScaled(graphics, line.getString(), trade.x() + trade.width() / 2, area.y(),
                area.width(), 1F, inlineWarning ? RED : MUTED, false);
        hoverExact(area, tradeLimit.coinCap(), " " + prefs.asset.name());
    }

    private int renderSpotTradeLimit(GuiGraphics graphics) {
        int y = spotTotal.getY() + spotTotal.getHeight() + 3;
        int line = font.lineHeight;
        int actionY = tradeSubmitArea.y();
        boolean warningRow = tradeLimit.exceeded() && y + 2 * line + 2 < actionY;
        Area maximum = new Area(trade.x() + 7, y, trade.width() - 14, line);
        renderTradeLimitLine(graphics, maximum, label("trade_max_available", tradeLimitCoins()),
                tradeLimit.exceeded() && !warningRow);
        if (warningRow) {
            centerScaled(graphics, label("trade_limit_exceeded").getString(), trade.x() + trade.width() / 2,
                    y + line + 1, maximum.width(), 1F, RED, false);
        }
        return y + (warningRow ? 2 * line + 1 : line);
    }

    private void marketStat(GuiGraphics graphics, int x, int y, int width, String key, BigDecimal value, String unit, int color) {
        text(graphics, label(key), x, y, width - 4, MUTED, false);
        Area box = new Area(x, y + 10, width - 3, 13);
        if (key.equals("change")) fitText(graphics, unit.isEmpty() ? CompactAmounts.dollars(CompactAmounts.money(value))
                        : CompactAmounts.money(value) + (value == null ? "" : unit),
                box.x(), box.y() + 2, box.width(), color);
        else numberText(graphics, box, 0, value, value == null ? "" : unit, color, false);
        hoverExact(box, value, unit);
    }

    private List<ExchangeChart.TradingLine> tradingLines() {
        var lines = new ArrayList<ExchangeChart.TradingLine>();
        if (futures() && account != null) {
            for (var position : account.positions()) {
                if (position.asset() != prefs.asset) continue;
                addLine(lines, "entry", position.entry(), BLUE, null);
                addLine(lines, "liquidation", position.liquidation(), ORANGE, null);
                addLine(lines, "stop_loss", position.stop(), RED, () -> editProtection(position, "stop_loss"));
                addLine(lines, "take_profit", position.take(), GREEN, () -> editProtection(position, "take_profit"));
            }
        }
        for (var order : orders()) {
            if (order.asset() == prefs.asset) addLine(lines, "order_price", order.trigger(), VIOLET, () -> manageOrder(order));
        }
        return lines;
    }

    private static void addLine(List<ExchangeChart.TradingLine> lines, String key, BigDecimal value, int color, Runnable edit) {
        if (value != null && value.signum() > 0) {
            String display = key.equals("liquidation") ? CompactAmounts.previewQuote(value) : price(value);
            lines.add(new ExchangeChart.TradingLine(label(key).append("  " + display), value, color, edit));
        }
    }

    private ListScroll bar(ListPane pane) { return scrollBars.computeIfAbsent(pane, unused -> new ListScroll()); }

    private Area setupScroll(ListScroll bar, Area area, int count, int rowHeight, int offset, java.util.function.IntConsumer setOffset) {
        visibleLists.add(bar);
        return bar.update(area, count, rowHeight, offset, setOffset, prefs.animationSpeed);
    }

    private void renderLower(GuiGraphics graphics) {
        surface(graphics, lowerPanel, PANEL);
        if (lower == Lower.RECENT) {
            renderHistory(graphics, recent, new Area(lowerPanel.x(), lowerPanel.y() + 13,
                    lowerPanel.width(), lowerPanel.height() - 13), bodyScroll, false);
            return;
        }
        Area body = lowerBody();
        if (account == null) {
            displayDataState(graphics, body, 2, false, accountUnavailable, "no_positions");
            return;
        }
        if (lower == Lower.POSITIONS) {
            renderPositionTable(graphics, body);
        } else {
            renderOrderRows(graphics, body);
        }
    }

    private void renderPositionTable(GuiGraphics graphics, Area body) {
        if (body.height() < 13) return;
        var positions = account.positions();
        var scroll = bar(ListPane.POSITIONS);
        Area list = new Area(body.x(), body.y() + 13, body.width(), body.height() - 13);
        Area area = setupScroll(scroll, list, positions.size(), ORDER_ROW, bodyScroll, value -> bodyScroll = value);
        positionBody = area;
        Area header = new Area(area.x(), body.y(), area.width(), 12);
        Component closeLabel = label("close");
        int closeWidth = Math.min(Math.max(area.width() / 9, textWidth(closeLabel.getString(), false) + 12),
                Math.max(21, area.width() / 5));
        for (int column = 0; column < POSITION_HEADINGS.length; column++) {
            Area cell = positionCell(header, column, closeWidth);
            String key = POSITION_HEADINGS[column];
            Component title = key.equals("P&L") ? Component.literal(key) : label(key);
            String name = title.getString();
            fitText(graphics, name, cell.x() + 2, cell.y() + 1, cell.width() - 4, MUTED);
            if (cell.contains(mouseX, mouseY) && textWidth(name, false) > cell.width() - 4) exactTooltip = title;
        }
        graphics.hLine(header.x(), header.right() - 1, header.bottom(), LINE);
        if (positions.isEmpty()) {
            displayDataState(graphics, area, 3, true, false, "no_positions");
            return;
        }
        graphics.enableScissor(area.x(), area.y(), area.right(), area.bottom());
        for (int index = scroll.first(); index < positions.size(); index++) {
            int y = area.y() + (index - scroll.first()) * ORDER_ROW - scroll.displacement();
            if (y >= area.bottom()) break;
            var position = positions.get(index);
            Area tile = new Area(area.x(), y, area.width(), ORDER_ROW - 1);
            Area close = positionCell(tile, POSITION_HEADINGS.length - 1, closeWidth).inset(2);
            boolean hovered = area.contains(mouseX, mouseY) && tile.contains(mouseX, mouseY) && dialog == null && !welcome;
            int base = position.id().equals(selectedPosition) ? 0xff2c2850 : 0xff1b2339;
            rounded(graphics, tile, 4, hovered ? mix(base, VIOLET, .18) : base);
            String[] values = {position.asset().name(), label(position.side().toLowerCase(Locale.ROOT)).getString(),
                    position.leverage() + "×", CompactAmounts.dollars(CompactAmounts.money(position.margin())),
                    CompactAmounts.dollars(CompactAmounts.money(position.size())), CompactAmounts.previewQuote(position.entry()),
                    CompactAmounts.previewQuote(position.liquidation()), CompactAmounts.dollars(CompactAmounts.money(position.unrealized()))};
            for (int column = 0; column < values.length; column++) {
                Area cell = positionCell(tile, column, closeWidth);
                int color = switch (column) {
                    case 0 -> TEXT;
                    case 1 -> position.side().equals("LONG") ? GREEN : RED;
                    case 7 -> signColor(position.unrealized());
                    default -> MUTED;
                };
                fitText(graphics, values[column], cell.x() + 2, tile.y() + 4, cell.width() - 4, color);
            }
            paintButton(graphics, close, closeLabel, false, RED,
                    hovered && close.contains(mouseX, mouseY) ? 1 : 0, false, true, true);
            if (hovered && !close.contains(mouseX, mouseY)) {
                positionTooltip(position);
                hoverMoney(positionCell(tile, 3, closeWidth), position.margin(), " USDT");
                hoverMoney(positionCell(tile, 4, closeWidth), position.size(), " USDT");
            }
            positionTargets.add(new PositionTarget(position.id(), tile, close));
        }
        graphics.disableScissor();
        scroll.render(graphics, mouseX, mouseY);
    }

    private static Area positionCell(Area row, int column, int closeWidth) {
        int dataWidth = row.width() - closeWidth;
        if (column == POSITION_COLUMNS.length - 1) {
            return new Area(row.x() + dataWidth, row.y(), closeWidth, row.height());
        }
        int start = dataWidth * POSITION_COLUMNS[column] / 100;
        int end = dataWidth * POSITION_COLUMNS[column + 1] / 100;
        return new Area(row.x() + start, row.y(), end - start, row.height());
    }

    private void positionTooltip(ExchangeWire.Position position) {
        exactTooltip = label("exact_position", CompactAmounts.previewQuote(position.entry()),
                CompactAmounts.previewQuote(position.liquidation()), CompactAmounts.moneyFull(position.unrealized()));
    }

    private Area lowerBody() {
        return new Area(lowerPanel.x() + 5, lowerPanel.y() + 23, lowerPanel.width() - 10, lowerPanel.height() - 27);
    }

    private void renderPositionRows(GuiGraphics graphics, List<ExchangeWire.Position> rows, Area body, int scroll, int rowHeight, int displacement) {
        if (body.height() < 10) return;
        if (rows.isEmpty()) { text(graphics, label("no_positions"), body.x() + 5, body.y() + 2, body.width() - 10, MUTED, false); return; }
        graphics.enableScissor(body.x(), body.y(), body.right(), body.bottom());
        for (int offset = 0; offset < body.height() / rowHeight + 1 && scroll + offset < rows.size(); offset++) {
            var position = rows.get(scroll + offset);
            int y = body.y() + offset * rowHeight - displacement;
            drawRowBackground(graphics, body, y, rowHeight, position.id().equals(selectedPosition));
            renderPortfolioPosition(graphics, body, y, position);
            if (body.contains(mouseX, mouseY) && new Area(body.x(), y, body.width(), rowHeight).contains(mouseX, mouseY)) {
                positionTooltip(position);
            }
        }
        graphics.disableScissor();
    }

    private void renderOrderRows(GuiGraphics graphics, Area body) {
        if (body.height() < 12) return;
        var rows = orders();
        long now = System.nanoTime();
        double remaining = closingOrder == null ? 0 : 1 - (now - closingOrder.started()) * prefs.animationSpeed / 225_000_000.0;
        if (remaining <= 0) closingOrder = null;
        var exiting = closingOrder != null && closingOrder.futures() == futures() ? closingOrder : null;
        int renderedCount = rows.size() + (exiting == null ? 0 : 1);
        Area list = new Area(body.x(), body.y() + 13, body.width(), Math.max(0, body.height() - 13));
        var scroll = bar(ListPane.ORDERS);
        Area area = setupScroll(scroll, list, renderedCount, ORDER_ROW, bodyScroll, value -> bodyScroll = value);
        orderBody = area;
        Area header = new Area(body.x(), body.y(), area.width(), 12);
        String[] headings = {"assets", futures() ? "margin" : "quantity", "price", "direction", "order_type", "close"};
        for (int column = 0; column < headings.length; column++) {
            Area cell = orderCell(header, column);
            fitText(graphics, label(headings[column]).getString(), cell.x() + 2, header.y() + 1, cell.width() - 4, MUTED);
        }
        graphics.hLine(header.x(), header.right() - 1, header.bottom(), LINE);
        if (renderedCount == 0) {
            text(graphics, label("no_orders"), area.x() + 5, area.y() + 3, area.width() - 10, MUTED, false);
            return;
        }
        graphics.enableScissor(area.x(), area.y(), area.right(), area.bottom());
        int gap = exiting == null ? -1 : Math.min(exiting.index(), rows.size());
        int hidden = exiting == null ? 0 : ORDER_ROW - Math.max(1, (int) Math.round(ORDER_ROW * remaining));
        for (int index = scroll.first(); index < renderedCount; index++) {
            boolean removed = index == gap;
            int y = area.y() + (index - scroll.first()) * ORDER_ROW - scroll.displacement()
                    - (gap >= scroll.first() && index > gap ? hidden : 0);
            if (y >= area.bottom()) break;
            var order = removed ? exiting.row() : rows.get(index - (gap >= 0 && index > gap ? 1 : 0));
            Area tile = new Area(area.x(), y, area.width(), ORDER_ROW - (removed ? hidden : 0));
            if (removed) {
                graphics.enableScissor(tile.x(), tile.y(), tile.right(), tile.bottom());
                renderOrderRow(graphics, tile, order, true, remaining);
                graphics.disableScissor();
            } else {
                renderOrderRow(graphics, tile, order, false, 1);
                orderTargets.add(new OrderTarget(order, tile, orderCell(tile, 5).inset(2)));
            }
        }
        graphics.disableScissor();
        scroll.render(graphics, mouseX, mouseY);
    }

    private static Area orderCell(Area row, int column) {
        int start = row.width() * ORDER_COLUMNS[column] / 100;
        int end = row.width() * ORDER_COLUMNS[column + 1] / 100;
        return new Area(row.x() + start, row.y(), end - start, row.height());
    }

    private void renderOrderRow(GuiGraphics graphics, Area tile, ExchangeWire.Order order, boolean exiting, double alpha) {
        boolean hovered = !exiting && orderBody.contains(mouseX, mouseY) && tile.contains(mouseX, mouseY);
        double motion = exiting ? 0 : animate(orderHover.getOrDefault(order.id(), 0.0), hovered);
        if (!exiting) orderHover.put(order.id(), motion);
        int base = order.id().equals(selectedOrder) ? 0xff2c2850 : 0xff1b2339;
        rounded(graphics, new Area(tile.x(), tile.y(), tile.width(), Math.max(1, tile.height() - 1)),
                4, tint(mix(base, VIOLET, motion * .2), (int) (alpha * 255)));
        boolean buy = order.side().equals("BUY") || order.side().equals("LONG");
        String[] values = {order.asset().name(), CompactAmounts.groupedExact(order.amount()),
                CompactAmounts.groupedExact(order.trigger()) + " USDT",
                label(order.side().toLowerCase(Locale.ROOT)).getString(),
                label(order.kind().toLowerCase(Locale.ROOT)).getString()};
        for (int column = 0; column < values.length; column++) {
            Area cell = orderCell(tile, column);
            int color = column == 3 ? buy ? GREEN : RED : column == 0 ? TEXT : MUTED;
            fitText(graphics, values[column], cell.x() + 2, tile.y() + 5, cell.width() - 4, color);
        }
        if (!exiting) {
            Area close = orderCell(tile, 5).inset(2);
            paintButton(graphics, close, label("close"), false, RED,
                    close.contains(mouseX, mouseY) ? motion : 0, false, pendingCancel == null);
        }
        if (hovered) exactTooltip = label("exact_order", CompactAmounts.groupedExact(order.amount()),
                CompactAmounts.groupedExact(order.trigger()));
    }

    private void renderPortfolioPosition(GuiGraphics graphics, Area body, int y, ExchangeWire.Position position) {
        String[] columns = {position.asset().name(), label(position.side().toLowerCase(Locale.ROOT)).getString(),
                position.leverage() + "×", CompactAmounts.previewQuote(position.entry()),
                CompactAmounts.previewQuote(position.liquidation()), CompactAmounts.dollars(CompactAmounts.money(position.unrealized()))};
        int width = body.width() / columns.length;
        for (int i = 0; i < columns.length; i++) {
            int color = switch (i) {
                case 0 -> TEXT;
                case 1 -> position.side().equals("LONG") ? GREEN : RED;
                case 5 -> signColor(position.unrealized());
                default -> MUTED;
            };
            fitText(graphics, columns[i], body.x() + 4 + i * width, y + 3, width - 5, color);
        }
    }

    private static void drawRowBackground(GuiGraphics graphics, Area body, int y, int height, boolean selected) {
        if (selected) graphics.fill(body.x(), y, body.right(), y + height, 0xff283052);
        graphics.hLine(body.x() + 1, body.right() - 2, y + height - 1, LINE);
    }

    private List<MarketAsset> filteredAssets() {
        if (drawerRows != null) return drawerRows;
        String filter = searchText.toLowerCase(Locale.ROOT).trim();
        var quotes = marketRows();
        Comparator<MarketAsset> compare = switch (sort) {
            case NAME -> Comparator.comparing(MarketAsset::displayName);
            case PRICE -> Comparator.comparing(asset -> number(quotes.get(asset), ExchangeWire.Quote::price), Comparator.reverseOrder());
            case CHANGE -> Comparator.comparing(asset -> number(quotes.get(asset), ExchangeWire.Quote::change), Comparator.reverseOrder());
            case VOLUME -> Comparator.comparing(asset -> number(quotes.get(asset), ExchangeWire.Quote::volume), Comparator.reverseOrder());
        };
        drawerRows = java.util.Arrays.stream(MarketAsset.values())
                .filter(asset -> asset.displayName().toLowerCase(Locale.ROOT).contains(filter) || key(asset).contains(filter))
                .sorted(Comparator.comparing((MarketAsset asset) -> !prefs.favorites.contains(asset)).thenComparing(compare)).toList();
        return drawerRows;
    }

    private static BigDecimal number(ExchangeWire.Quote quote, Function<ExchangeWire.Quote, BigDecimal> value) {
        if (quote == null) return BigDecimal.ZERO;
        BigDecimal result = value.apply(quote);
        return result == null ? BigDecimal.ZERO : result;
    }

    private int drawerWidth() { return Math.max(0, Math.min(330, chartPlot.width() - 2)); }
    private Area drawerBox() { return new Area(chartPlot.x(), chartPlot.y(), drawerWidth(),
            Math.min(chartPlot.height() + 9, lowerPanel.bottom() - chartPlot.y() - 1)); }
    private Area drawerBody(Area area) { return new Area(area.x() + 5, area.y() + 39, area.width() - 10, area.height() - 44); }

    private Area shownDrawer() {
        Area area = drawerBox();
        int width = (int) (area.width() * (1 - Math.pow(1 - drawerProgress, 3)));
        return new Area(area.x(), area.y(), width, area.height());
    }

    private void renderDrawer(GuiGraphics graphics) {
        Area area = drawerBox();
        Area shown = shownDrawer();
        if (shown.width() <= 0 || shown.height() <= 0) return;
        graphics.enableScissor(shown.x(), shown.y(), shown.right(), shown.bottom());
        surface(graphics, area, PANEL);
        text(graphics, label("market_columns"), area.x() + 9, area.y() + 28, area.width() - 18, MUTED, false);
        Area body = drawerBody(area);
        if (body.height() > 0) {
            var rows = filteredAssets();
            var bar = bar(ListPane.MARKETS);
            if (drawer && drawerProgress >= .9) {
                body = setupScroll(bar, body, rows.size(), MARKET_ROW, drawerScroll, value -> drawerScroll = value);
            }
            graphics.enableScissor(body.x(), body.y(), body.right(), body.bottom());
            for (int offset = 0; offset <= body.height() / MARKET_ROW + 1 && bar.first() + offset < rows.size(); offset++) {
                int index = bar.first() + offset;
                var asset = rows.get(index);
                var quote = freshRow(asset, futures());
                int y = body.y() + offset * MARKET_ROW - bar.displacement();
                var row = new Area(body.x() + 1, y + 1, body.width() - 2, MARKET_ROW - 2);
                int ordinal = asset.ordinal();
                boolean favorite = prefs.favorites.contains(asset);
                marketHover[ordinal] = animate(marketHover[ordinal],
                        drawer && shown.contains(mouseX, mouseY) && body.contains(mouseX, mouseY) && row.contains(mouseX, mouseY));
                favoriteGlow[ordinal] = animate(favoriteGlow[ordinal], favorite);
                rounded(graphics, row, 5, mix(asset == prefs.asset ? 0xff2d2950 : (index % 2 == 0 ? 0xff171d33 : 0xff1b223a),
                        0xff38315a, marketHover[ordinal]));
                text(graphics, Component.literal(favorite ? "★" : "☆"), body.x() + 4, y + 9, 11,
                        mix(MUTED, VIOLET, favoriteGlow[ordinal]), false);
                CoinAtlas.draw(graphics, asset.name(), body.x() + 17, y + 6, 15);
                text(graphics, Component.literal(asset.name()), body.x() + 36, y + 4, body.width() - 106, TEXT, true);
                text(graphics, Component.literal(asset.displayName()), body.x() + 36, y + 15, body.width() - 106, MUTED, false);
                numberText(graphics, new Area(body.right() - 72, y + 2, 70, 12), 2,
                        quote == null ? null : quote.price(), "$", TEXT, true);
                BigDecimal change = quote == null ? null : quote.change();
                String percent = CompactAmounts.money(change) + (change == null ? "" : "%");
                int percentWidth = Math.min(64, textWidth(percent, false));
                fitText(graphics, percent, body.right() - percentWidth - 5, y + 15, percentWidth, signColor(change));
                if (quote != null && drawer && shown.contains(mouseX, mouseY)
                        && body.contains(mouseX, mouseY) && row.contains(mouseX, mouseY)) {
                    hoverExact(row, quote.price(), " USDT");
                }
            }
            graphics.disableScissor();
            if (drawer) bar.render(graphics, mouseX, mouseY);
        }
        graphics.disableScissor();
    }

    private double animate(double current, boolean target) {
        return target ? Math.min(1, current + frameStep) : Math.max(0, current - frameStep);
    }

    private void renderFooter(GuiGraphics graphics) {
        int y = window.bottom() - 13;
        graphics.hLine(window.x() + 2, window.right() - 3, y - 3, LINE);
        String status = marketStatusKey();
        text(graphics, label(status), window.x() + 8, y, window.width() - 55,
                status.equals("connected") ? GREEN : MUTED, false);
        text(graphics, Component.literal("v1.0.0"), window.right() - 39, y, 37, MUTED, false);
    }

    private void renderSettings(GuiGraphics graphics) {
        text(graphics, label("settings"), content.x() + 10, content.y() + 10, 160, TEXT, true);
        Area frame = settingsFrame();
        pixelFrame(graphics, frame, CARD_FRAME, CHART);
        fitText(graphics, label("chart_refresh").getString(), frame.x() + 6,
                frame.y() + 6 + 3 * SETTINGS_ROW, frame.width() - 12, MUTED);
        if (health != null) {
            var message = Component.literal("Binance ").append(label("spot")).append(" ").append(health(health.spot()))
                    .append("  ·  ").append(label("futures")).append(" ").append(health(health.futures()))
                    .append("  ·  CoinGecko ").append(health(health.supply()));
            text(graphics, message, content.x() + 10, content.y() + 21, content.width() - 20, MUTED, false);
        }
    }

    private static Component health(String state) {
        return label(state.equals("LIVE") ? "connected" : healthKey(state));
    }

    private Component marketStatus() {
        return label(marketStatusKey());
    }

    private String marketStatusKey() {
        if (health == null) return "market_loading";
        boolean connected = trading() ? futures() ? health.futuresFresh() : health.spotFresh()
                : health.spotFresh() || health.futuresFresh();
        if (connected) return trading() && quote() == null && canLoadCandles() ? "market_stale" : "connected";
        return healthKey(futures() ? health.futures() : health.spot());
    }

    private static String healthKey(String state) {
        return switch (state) {
            case "LIVE" -> "market_stale";
            case "RATE_LIMIT" -> "market_limit";
            case "API_ERROR" -> "market_api_error";
            case "OFFLINE" -> "market_offline";
            case "RETRYING" -> "market_reconnecting";
            case "PAIR" -> "pair_unavailable";
            default -> "market_waiting";
        };
    }

    private void renderPortfolio(GuiGraphics graphics) {
        if (account == null) {
            displayDataState(graphics, content, 32, false, accountUnavailable, "no_positions");
            return;
        }
        if (portfolioStats) {
            renderStatistics(graphics);
            return;
        }
        Area grid = portfolioCards();
        var valuesNow = account.portfolio();
        BigDecimal[] values = {account.equity(), account.free(), valuesNow == null ? null : valuesNow.spot(),
                valuesNow == null ? null : valuesNow.futures(), account.stats().unrealized(),
                valuesNow == null ? null : valuesNow.reserved(), account.pending()};
        String[] labels = {"equity_total", "free", "spot_value", "futures_value", "unrealized", "reserved", "pending"};
        for (int index = 0; index < labels.length; index++) {
            Area card = gridCard(grid, index, 4, portfolioCardHeight());
            metric(graphics, card, label(labels[index]), values[index], index == 4 ? signColor(values[index]) : TEXT);
        }
        Area graph = portfolioGraph();
        Area distribution = distributionArea(graph);
        surface(graphics, graph, CHART);
        surface(graphics, distribution, CHART);
        text(graphics, label("equity_history"), graph.x() + 6, graph.y() + 4, graph.width() - 12, MUTED, true);
        if (loadedPortfolioPeriod != portfolioPeriod) {
            displayDataState(graphics, graph, 37, false, false, "no_snapshots");
        } else if (account.series().size() < 2) {
            text(graphics, label("no_snapshots"), graph.x() + 6, graph.y() + 37, graph.width() - 12, MUTED, false);
        } else {
            var tip = chart.renderPortfolio(graphics, chartText,
                    new Area(graph.x() + 4, graph.y() + 31, graph.width() - 8, graph.height() - 32),
                    account.series(), mouseX, mouseY);
            if (tip != null) exactTooltip = tip;
        }
        renderDistribution(graphics, distribution);

        var holdings = portfolioHoldings();
        Area body = portfolioBody();
        if (body.height() <= 0) return;
        var assetBar = bar(ListPane.ASSETS);
        body = setupScroll(assetBar, body, holdings.size() + account.positions().size(), 21,
                bodyScroll, value -> bodyScroll = value);
        graphics.enableScissor(body.x(), body.y(), body.right(), body.bottom());
        int offset = 0;
        for (int i = assetBar.first(); i < holdings.size() && offset * 21 - assetBar.displacement() < body.height(); i++, offset++) {
            var row = holdings.get(i);
            int rowY = body.y() + offset * 21 - assetBar.displacement();
            var tile = new Area(body.x(), rowY + 1, body.width(), 19);
            rounded(graphics, tile, 5, tile.contains(mouseX, mouseY) ? 0xff302854 : i % 2 == 0 ? 0xff1d233b : 0xff181f34);
            CoinAtlas.draw(graphics, row.asset().name(), body.x() + 5, rowY + 4, 13);
            var quote = freshRow(row.asset(), false);
            text(graphics, Component.literal(row.asset().displayName() + " · " + row.asset().name()), body.x() + 23,
                    rowY + 6, Math.max(25, body.width() / 2 - 25), TEXT, false);
            numberText(graphics, new Area(body.x() + body.width() / 2, rowY, body.width() / 4, 21), 1, row.total(), "", TEXT, true);
            moneyText(graphics, new Area(body.x() + body.width() * 3 / 4, rowY, body.width() / 4, 21),
                    quote == null ? null : quote.price().multiply(row.total()), " USDT", BLUE, true);
            if (tile.contains(mouseX, mouseY) && mouseX < body.x() + body.width() * 3 / 4) exactTooltip = label("exact_holding",
                    CompactAmounts.groupedExact(row.total()), CompactAmounts.groupedExact(row.free()));
        }
        int start = Math.max(0, assetBar.first() - holdings.size());
        int rowsHeight = offset * 21;
        if (holdings.isEmpty() && account.positions().isEmpty()) {
            displayDataState(graphics, body, 2, true, false, "no_assets");
        } else if (rowsHeight - assetBar.displacement() < body.height() && !account.positions().isEmpty()) {
            int y = Math.min(body.bottom() - 1, body.y() + rowsHeight);
            renderPositionRows(graphics, account.positions(),
                    new Area(body.x(), y, body.width(), body.bottom() - y + assetBar.displacement()),
                    start, 21, assetBar.displacement());
        }
        graphics.disableScissor();
        assetBar.render(graphics, mouseX, mouseY);
    }

    private List<ExchangeWire.Holding> portfolioHoldings() {
        return ownedAssets;
    }

    private int portfolioCardHeight() { return content.height() < 190 ? 23 : 28; }

    private Area portfolioCards() {
        return new Area(content.x() + 8, content.y() + 30, content.width() - 16, portfolioCardHeight() * 2 + 3);
    }

    private Area portfolioGraph() {
        return new Area(content.x() + 8, portfolioCards().bottom() + 4, (content.width() - 21) * 3 / 5,
                Math.max(content.height() < 190 ? 54 : 63, Math.min(178, (content.height() - 83) / 2)));
    }

    private Area portfolioBody() {
        int y = portfolioGraph().bottom() + 5;
        return new Area(content.x() + 8, y, content.width() - 16, Math.max(0, content.bottom() - y - 5));
    }

    private static Area gridCard(Area area, int index, int columns, int height) {
        int width = Math.max(12, area.width() / columns);
        return new Area(area.x() + index % columns * width, area.y() + index / columns * (height + 3), width - 3, height);
    }

    private void metric(GuiGraphics graphics, Area area, Component title, BigDecimal value, int color) {
        metric(graphics, area, title, value, color, "");
    }

    private void metric(GuiGraphics graphics, Area area, Component title, BigDecimal value, int color, String unit) {
        pixelFrame(graphics, area, CARD_FRAME, 0xff20223b);
        fitText(graphics, title.getString(), area.x() + 6, area.y() + 3, area.width() - 12, MUTED);
        fitText(graphics, unit.isEmpty() ? CompactAmounts.dollars(CompactAmounts.money(value))
                        : CompactAmounts.money(value) + (value == null ? "" : unit),
                area.x() + 6, area.y() + 12, area.width() - 12, color);
        hoverMoney(area, value, unit.isEmpty() ? "$" : unit);
    }

    private void centerScaled(GuiGraphics graphics, String value, int center, int y, int max, float requested, int color, boolean bold) {
        int width = Math.max(1, textWidth(value, bold));
        float scale = Math.min(requested, max / (float) width);
        if (scale <= 0) return;
        graphics.pose().pushPose();
        graphics.pose().translate(center - width * scale / 2, y, 0);
        graphics.pose().scale(scale, scale, 1);
        text(graphics, Component.literal(value), 0, 0, width + 1, color, bold);
        graphics.pose().popPose();
    }

    private void statCard(GuiGraphics graphics, Area card, String title, BigDecimal value, int color, String unit) {
        pixelFrame(graphics, card, CARD_FRAME, 0xff20253e);
        int middle = card.x() + card.width() / 2;
        int max = card.width() - 14;
        float numberScale = card.height() < 39 ? 1.22F : 1.48F;
        float titleScale = card.height() < 39 ? .94F : 1.12F;
        boolean currency = unit.equals("USDT");
        int line = font.lineHeight;
        int titleLine = (int) Math.ceil(line * titleScale) + 1;
        int amountLine = (int) Math.ceil(line * numberScale);
        int block = titleLine + amountLine + (currency ? (int) Math.ceil(line * .78F) + 1 : 0);
        int top = card.y() + Math.max(3, (card.height() - block) / 2);
        int amountY = top + titleLine;
        centerScaled(graphics, title, middle, top, max, titleScale, MUTED, false);
        centerScaled(graphics, CompactAmounts.money(value) + (value == null || !unit.equals("%") ? "" : "%"),
                middle, amountY, max, numberScale, value != null && value.signum() == 0 ? MUTED : color, true);
        if (currency) centerScaled(graphics, unit, middle, amountY + amountLine + 1, max, .78F, MUTED, false);
        if (!unit.isBlank()) hoverMoney(card, value, unit.equals("%") ? "%" : " " + unit);
        else hoverExact(card, value, "");
    }

    private Area distributionArea(Area graph) {
        return new Area(graph.right() + 5, graph.y(), content.right() - graph.right() - 13, graph.height());
    }

    private void renderDistribution(GuiGraphics graphics, Area area) {
        text(graphics, label("allocation"), area.x() + 6, area.y() + 4, area.width() - 12, MUTED, true);
        if (account.partial()) {
            text(graphics, label("market_stale"), area.x() + 6, area.y() + 19, area.width() - 12, MUTED, false);
            return;
        }
        var segments = portfolioRing.update(account.allocation(), account.equity(), prefs.animationSpeed);
        int radius = Math.max(12, Math.min((area.height() - 22) / 2, area.width() / 4));
        int cx = area.x() + radius + 5, cy = area.y() + 15 + radius;
        portfolioRing.render(graphics, cx, cy, radius);
        int center = Math.max(10, (int) (radius * 1.26));
        float ringScale = Math.min(1.8F, radius / 14F);
        centerScaled(graphics, CompactAmounts.money(account.equity()), cx, cy - Math.min(12, radius / 2), center, ringScale, GREEN, true);
        centerScaled(graphics, "USDT", cx, cy + Math.min(4, radius / 4), center, Math.min(.83F, radius / 16F), MUTED, false);
        hoverMoney(new Area(cx - center / 2, cy - radius / 2, center, radius), account.equity(), " USDT");
        PortfolioRing.Segment hovered = portfolioRing.hover(cx, cy, radius, mouseX, mouseY);
        int x = cx + radius + 7, y = area.y() + 18;
        var bar = bar(ListPane.LEGEND);
        Area legend = setupScroll(bar, new Area(x, y, Math.max(1, area.right() - x - 4), area.bottom() - y - 3),
                segments.size(), 21, distributionScroll, value -> distributionScroll = value);
        graphics.enableScissor(legend.x(), legend.y(), legend.right(), legend.bottom());
        y -= bar.displacement();
        for (int index = bar.first(); index < segments.size() && y < legend.bottom(); index++, y += 21) {
            var segment = segments.get(index);
            String name = segment.entry().name();
            var label = allocationName(name);
            int max = legend.width() - 1;
            if (max < 15) break;
            if (name.equals("futures") || name.equals("reserved")) rounded(graphics, new Area(x, y, 7, 7), 3, segment.color());
            else CoinAtlas.draw(graphics, name, x, y, 9);
            int shareWidth = Math.min(46, max / 2);
            text(graphics, label, x + 11, y, max - shareWidth - 12, segment.color(), false);
            moneyText(graphics, new Area(x + 10, y + 8, max - 10, 12), segment.entry().value(), " USDT", TEXT, false);
            moneyText(graphics, new Area(legend.right() - shareWidth, y - 2, shareWidth, 12),
                    segment.percentage(), "%", MUTED, true);
            if (legend.contains(mouseX, mouseY) && new Area(x, y, max, 21).contains(mouseX, mouseY)) hovered = segment;
        }
        graphics.disableScissor();
        bar.render(graphics, mouseX, mouseY);
        if (hovered != null) exactTooltip = label("allocation_line", allocationName(hovered.entry().name()),
                CompactAmounts.moneyFull(hovered.entry().value()), CompactAmounts.money(hovered.percentage()));
    }

    private static Component allocationName(String name) {
        return name.equals("futures") || name.equals("reserved") ? label(name) : Component.literal(name);
    }

    private void renderStatistics(GuiGraphics graphics) {
        if (account == null) return;
        var stats = account.stats();
        BigDecimal winRate = stats.exits() == 0 ? null : BigDecimal.valueOf(stats.wins()).movePointRight(2)
                .divide(BigDecimal.valueOf(stats.exits()), 12, RoundingMode.HALF_EVEN);
        String[] keys = {"realized", "unrealized", "trade_count", "wins", "losses", "win_rate", "liquidations", "fees"};
        BigDecimal[] values = {stats.realized(), stats.unrealized(), BigDecimal.valueOf(stats.trades()),
                BigDecimal.valueOf(stats.wins()), BigDecimal.valueOf(stats.losses()), winRate,
                BigDecimal.valueOf(stats.liquidations()), stats.legacyFees() && stats.fees().signum() == 0 ? null : stats.fees()};
        Area area = new Area(content.x() + 9, content.y() + 32, content.width() - 18, content.height() - 37);
        int columns = area.width() >= 310 ? 4 : 2;
        int rows = 2 + (keys.length + columns - 1) / columns;
        int height = Math.max(37, Math.min(57, (area.height() - 28) / rows - 6));
        int step = height + 6;
        var scroll = bar(ListPane.STATISTICS);
        area = setupScroll(scroll, area, rows + 1, step, bodyScroll, value -> bodyScroll = value);
        graphics.enableScissor(area.x(), area.y(), area.right(), area.bottom());
        int top = area.y() - scroll.first() * step - scroll.displacement();
        if (top + height > area.y()) {
            Area firstRow = new Area(area.x(), top, area.width(), height);
            statCard(graphics, gridCard(firstRow, 0, 2, height), label("deposits").getString(), stats.deposits(), VIOLET, "USDT");
            statCard(graphics, gridCard(firstRow, 1, 2, height), label("withdrawals").getString(), stats.withdrawals(), VIOLET, "USDT");
        }
        if (top + step + height > area.y()) {
            Area turnover = new Area(area.x(), top + step, area.width() - 3, height);
            statCard(graphics, turnover, label("turnover").getString(), stats.turnover(), VIOLET, "USDT");
        }
        for (int i = 0; i < keys.length; i++) {
            int y = top + (2 + i / columns) * step;
            if (y >= area.bottom() || y + height <= area.y()) continue;
            Area card = gridCard(new Area(area.x(), y, area.width(), height), i % columns, columns, height);
            int color = i < 2 ? signColor(values[i]) : i == 3 ? GREEN : i == 4 ? RED : VIOLET;
            String key = i == 7 && stats.legacyFees() && values[i] != null ? "fees_known" : keys[i];
            statCard(graphics, card, label(key).getString(), values[i], color, i == 5 ? "%" : i < 2 || i == 7 ? "USDT" : "");
        }
        int ratioY = top + rows * step;
        if (ratioY < area.bottom() && ratioY + 29 > area.y()) {
            Area ratio = new Area(area.x(), ratioY, area.width() - 3, 29);
            pixelFrame(graphics, ratio, CARD_FRAME, 0xff20253e);
            Area track = new Area(ratio.x() + 6, ratio.y() + 5, ratio.width() - 12, 7);
            long exited = stats.wins() + stats.losses();
            rounded(graphics, track, 3, exited == 0 ? LINE : RED);
            if (exited > 0) {
                int green = (int) Math.round(track.width() * (double) stats.wins() / exited);
                if (green > 0) {
                    graphics.enableScissor(track.x(), track.y(), track.x() + green, track.bottom());
                    rounded(graphics, track, 3, GREEN);
                    graphics.disableScissor();
                }
            }
            fitText(graphics, label("win_loss_count", stats.wins(), stats.losses()).getString(),
                    track.x(), ratio.y() + 16, track.width(), MUTED);
        }
        graphics.disableScissor();
        scroll.render(graphics, mouseX, mouseY);
    }

    private static int signColor(BigDecimal value) {
        return value == null || value.signum() == 0 ? MUTED : value.signum() < 0 ? RED : GREEN;
    }

    private void renderHistory(GuiGraphics graphics, List<ExchangeWire.History> rows, Area area, int scroll, boolean header) {
        int headingY = area.y() + (header ? 29 : 13);
        int top = headingY + 13;
        if (area.bottom() <= top + 1) return;
        boolean unavailable = header ? historyUnavailable : recentUnavailable;
        var bar = bar(header ? ListPane.HISTORY : ListPane.RECENT);
        Area body = setupScroll(bar, new Area(area.x() + 5, top, area.width() - 10, area.bottom() - top - 2),
                unavailable ? 0 : rows.size(), 21, scroll, value -> bodyScroll = value);
        Area heading = new Area(body.x(), headingY, body.width(), 12);
        for (int column = 0; column < HISTORY_HEADERS.length; column++) {
            Area cell = historyCell(heading, column);
            String title = label(HISTORY_HEADERS[column]).getString();
            if (column == 3) {
                centerScaled(graphics, title, historyCellCenter(cell), headingY + 1, cell.width() - 8, 1F, MUTED, false);
            } else if (column == 4) {
                historyRightText(graphics, cell, headingY + 1, title, MUTED);
            } else fitText(graphics, title, cell.x() + 4, headingY + 1, cell.width() - 8, MUTED);
        }
        graphics.hLine(heading.x(), heading.right() - 1, top - 1, LINE);
        if (unavailable || rows.isEmpty()) {
            displayDataState(graphics, body, 3, header ? historyLoaded : recentLoaded, unavailable, "no_history");
            return;
        }
        graphics.enableScissor(body.x(), body.y(), body.right(), body.bottom());
        for (int offset = 0; bar.first() + offset < rows.size() && offset * 21 - bar.displacement() < body.height(); offset++) {
            var item = rows.get(bar.first() + offset);
            int y = top + offset * 21 - bar.displacement();
            Area tile = new Area(body.x(), y, body.width(), 19);
            rounded(graphics, tile, 5, item.alternate() ? 0xff242840 : 0xff181f33);
            var date = Instant.ofEpochMilli(item.time());
            boolean transfer = item.operation().equals("TRANSFER") || item.operation().equals("SPOT_TRANSFER");
            boolean buy = item.operation().equals("SPOT_BUY");
            boolean spot = buy || item.operation().equals("SPOT_SELL");
            String type = transfer ? label("transfer").getString() : spot ? label("spot").getString()
                    : item.operation().equals("FUT_LIMIT") || item.operation().equals("SPOT_ORDER")
                            ? label("history_order_type").getString() : human(item.operation());
            String action = transfer ? java.util.Objects.toString(item.counterparty(), "—")
                    : spot ? label(buy ? "history_purchase" : "history_sale").getString() : "—";
            int actionColor = spot ? buy ? RED : GREEN : TEXT;
            historyText(graphics, tile, 0, TIME.format(date), MUTED);
            String ticker = item.tradeAsset() != null ? item.tradeAsset().name() : switch (item.operation()) {
                case "TRANSFER", "SPOT_TRANSFER", "BUY_USDT", "SELL_USDT", "SPOT_ORDER" -> item.currency();
                default -> null;
            };
            renderHistoryType(graphics, historyCell(tile, 1), type, ticker);
            historyText(graphics, tile, 2, action, actionColor);
            Area unit = historyCell(tile, 3);
            if (item.currency() == null) {
                centerScaled(graphics, "—", historyCellCenter(unit), y + 5, unit.width() - 8, 1F, MUTED, false);
            } else CoinAtlas.draw(graphics, item.currency(), historyCellCenter(unit) - 6, y + 3, 12);
            historyRightText(graphics, historyCell(tile, 4), y + 5, historyAmount(item, false), signColor(item.amount()));
            if (body.contains(mouseX, mouseY) && tile.contains(mouseX, mouseY)) {
                var typeLine = historyDetail("history_type", type);
                if (spot || transfer) {
                    typeLine.append(" • ").append(Component.literal(action).withStyle(style -> style.withColor(actionColor & 0xffffff)));
                }
                var tip = historyDetail("history_date", HISTORY_TIME.format(date)).append("\n").append(typeLine);
                if (spot) {
                    String quantity = item.tradeAsset() == null || item.tradeQuantity() == null ? "—"
                            : CompactAmounts.groupedExact(item.tradeQuantity()) + " " + item.tradeAsset().name();
                    tip.append("\n").append(historyDetail(buy ? "history_bought" : "history_sold", quantity));
                }
                tip.append("\n").append(historyDetail(spot ? "history_payment_currency" : "history_currency",
                                java.util.Objects.toString(item.currency(), "—")))
                        .append("\n").append(historyDetail("history_amount", historyAmount(item, true)));
                if (item.operation().equals("SPOT_TRANSFER")) {
                    tip.append("\n").append(label("history_value", item.usdtValue() == null ? "—"
                            : CompactAmounts.moneyFull(item.usdtValue()) + " USDT"));
                }
                if (item.operation().startsWith("FUT_") && item.profit() != null) {
                    tip.append("\n").append(label("position_result",
                            CompactAmounts.moneyFull(item.amount()), CompactAmounts.moneyFull(item.profit())));
                }
                exactTooltip = tip;
            }
        }
        graphics.disableScissor();
        bar.render(graphics, mouseX, mouseY);
    }

    private void renderHistoryType(GuiGraphics graphics, Area cell, String type, String ticker) {
        int x = cell.x() + 4, y = cell.y() + 5, width = cell.width() - 8;
        int icon = 12, gap = 3;
        String separator = "•";
        int dotWidth = textWidth(separator, false);
        int fixed = dotWidth + icon + 3 * gap;
        if (ticker == null || width < fixed + 4) {
            fitText(graphics, type, x, y, width, TEXT);
            return;
        }
        int typeWidth = textWidth(type, false);
        int tickerWidth = Math.min(textWidth(ticker, false), width - fixed - Math.min(typeWidth, width / 5));
        if (tickerWidth <= 0) tickerWidth = 1;
        int shownType = Math.min(typeWidth, width - fixed - tickerWidth);
        fitText(graphics, type, x, y, shownType, TEXT);
        x += shownType + gap;
        fitText(graphics, separator, x, y, dotWidth, MUTED);
        x += dotWidth + gap;
        CoinAtlas.draw(graphics, ticker, x, cell.y() + (cell.height() - icon) / 2, icon);
        fitText(graphics, ticker, x + icon + gap, y, tickerWidth, TEXT);
    }

    private static Area historyCell(Area row, int column) {
        int start = row.width() * HISTORY_COLUMNS[column] / 100;
        int end = row.width() * HISTORY_COLUMNS[column + 1] / 100;
        return new Area(row.x() + start, row.y(), end - start, row.height());
    }

    private static int historyCellCenter(Area cell) { return cell.x() + cell.width() / 2; }

    private void historyRightText(GuiGraphics graphics, Area cell, int y, String text, int color) {
        int width = Math.min(textWidth(text, false), cell.width() - 8);
        fitText(graphics, text, cell.right() - width - 4, y, width, color);
    }

    private void historyText(GuiGraphics graphics, Area row, int column, String value, int color) {
        Area cell = historyCell(row, column);
        fitText(graphics, value, cell.x() + 4, row.y() + 5, cell.width() - 8, color);
    }

    private static net.minecraft.network.chat.MutableComponent historyDetail(String key, String value) {
        return label(key).append(": ").append(value);
    }

    private static String historyAmount(ExchangeWire.History item, boolean exact) {
        boolean usdt = "USDT".equals(item.currency());
        BigDecimal absolute = item.amount().abs();
        String number = usdt ? exact ? CompactAmounts.moneyFull(absolute) : CompactAmounts.money(absolute)
                : exact ? CompactAmounts.groupedExact(absolute) : CompactAmounts.compactQuantity(absolute);
        String sign = item.amount().signum() == 0 ? "" : item.amount().signum() < 0 ? "−" : "+";
        if (exact) return sign + number + (item.currency() == null ? "" : " " + item.currency());
        return sign + (usdt ? "$" : "") + number;
    }


    private void displayDataState(GuiGraphics graphics, Area area, int top, boolean loaded, boolean unavailable, String empty) {
        if (area.height() < top + 9) return;
        text(graphics, label(unavailable ? "unavailable" : loaded ? empty : "loading_exchange"),
                area.x() + 8, area.y() + top, area.width() - 16, MUTED, false);
    }

    private static String human(String operation) {
        String key = KEY + "operation." + operation.toLowerCase(Locale.ROOT);
        if (net.minecraft.client.resources.language.I18n.exists(key)) return Component.translatable(key).getString();
        return operation.replace('_', ' ');
    }

    private static String formatted(net.minecraft.util.FormattedCharSequence sequence) {
        var result = new StringBuilder();
        sequence.accept((index, style, codePoint) -> { result.appendCodePoint(codePoint); return true; });
        return result.toString();
    }

    private int textWidth(String value, boolean bold) {
        return prefs.modernFont ? modern().width(font, value, bold) : font.width(value);
    }

    private void text(GuiGraphics graphics, Component value, int x, int y, int max, int color, boolean bold) {
        if (max <= 0) return;
        String string = value.getString();
        if (string.isEmpty()) return;
        if (prefs.modernFont && modern().draw(graphics, font, string, x, y, max, color, bold)) return;
        if (font.width(value) <= max) graphics.drawString(font, value, x, y, color, false);
        else graphics.drawString(font, font.plainSubstrByWidth(string, Math.max(1, max - 7)) + "…", x, y, color, false);
    }

    private record TooltipSpan(String value, int color, int width) {}

    private void drawTooltip(GuiGraphics graphics, Component message, int mx, int my) {
        if (!prefs.modernStyle && !prefs.modernFont && !message.getString().contains("\n")) {
            graphics.renderTooltip(font, message, mx, my);
            return;
        }
        List<List<TooltipSpan>> lines = new ArrayList<>();
        lines.add(new ArrayList<>());
        message.visit((style, value) -> {
            int color = style.getColor() == null ? TEXT : 0xff000000 | style.getColor().getValue();
            String[] parts = value.split("\\R", -1);
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) lines.add(new ArrayList<>());
                if (!parts[i].isEmpty()) {
                    lines.get(lines.size() - 1).add(new TooltipSpan(parts[i], color, textWidth(parts[i], false)));
                }
            }
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);
        int[] widths = lines.stream().mapToInt(line -> line.stream().mapToInt(TooltipSpan::width).sum()).toArray();
        int width = Math.min(this.width - 8, java.util.Arrays.stream(widths).max().orElse(0) + 14);
        int lineHeight = font.lineHeight + 2;
        int tooltipHeight = 6 + lines.size() * lineHeight;
        int x = Math.max(4, Math.min(mx + 12, this.width - width - 4));
        int y = Math.max(4, Math.min(my - tooltipHeight - 3, height - tooltipHeight - 4));
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 450);
        surface(graphics, new Area(x, y, width, tooltipHeight), CHART);
        for (int i = 0; i < lines.size(); i++) {
            float scale = Math.min(1F, (width - 14) / (float) Math.max(1, widths[i]));
            graphics.pose().pushPose();
            graphics.pose().translate(x + 7, y + 3 + i * lineHeight + (1 - scale) * 4, 0);
            graphics.pose().scale(scale, scale, 1);
            int left = 0;
            for (var span : lines.get(i)) {
                text(graphics, Component.literal(span.value()), left, 0, span.width() + 1, span.color(), false);
                left += span.width();
            }
            graphics.pose().popPose();
        }
        graphics.pose().popPose();
    }

    private void hoverExact(Area area, BigDecimal amount, String unit) {
        if (area.contains(mouseX, mouseY) && amount != null) {
            exactTooltip = Component.literal(unit.equals("$") ? CompactAmounts.quote(amount) : CompactAmounts.groupedExact(amount) + unit);
        }
    }

    private ModernExchangeFont fieldFont() { return prefs.modernFont ? modern() : null; }

    private ModernExchangeFont modern;
    private ModernExchangeFont modern() {
        if (modern == null) modern = new ModernExchangeFont(minecraft.getTextureManager());
        return modern;
    }

    private void toast(Component text) {
        statusText = text;
        statusUntil = tick + prefs.notificationSeconds * 20;
    }

    private void clearBackgroundFocus() {
        if (getFocused() != null) getFocused().setFocused(false);
        setFocused(null);
        setDragging(false);
    }

    private void resetModalInteraction() {
        clearBackgroundFocus();
        scrollBars.values().forEach(ListScroll::release);
        if (chartDrag) chart.finishPan();
        chartDrag = chartMoved = false;
        modalRevision++;
    }

    private void showDialog(Dialog dialog) {
        resetModalInteraction();
        this.dialog = dialog;
        protectionForm = false;
        protectingPosition = null;
        modalReturn = null;
        editingOrder = null;
        currencyPicker = false;
        currencyScroll = modalScroll = 0;
        modalError = null;
        cashForm = CashForm.NONE;
        modalCoin = null;
        assetDetails = false;
        modalInput = modalSecond = null;
        modalSlider = null;
        if (dialog.inputAction() != null) createModalInput();
    }

    private void createModalInput() {
        Area area = modalBox();
        String first = modalInput == null ? "" : modalInput.getValue();
        String second = modalSecond == null ? "" : modalSecond.getValue();
        int buttons = choiceBox(area, 0, 2).y();
        int x = area.x() + 11, width = area.width() - 22;
        modalInput = new ExchangeField(font, new Area(x, buttons - (editingOrder == null ? 43 : 65), width, 18),
                editingOrder == null ? label(protectionForm ? "price_usdt" : "input") : label(futures() ? "margin" : "quantity"),
                prefs.modernStyle, this::fieldFont, () -> prefs.animationSpeed);
        modalInput.setMaxLength(50);
        modalInput.setFilter(editingOrder == null ? ExchangeScreen::decimalInput : ExchangeScreen::amountInput);
        modalInput.setValue(first);
        modalInput.setFocused(true);
        if (protectionForm) modalInput.setResponder(value -> { if (!updatingProtection) modalReturn = null; });
        if (editingOrder != null) {
            modalSecond = new ExchangeField(font, new Area(x, buttons - 43, width, 18), label("threshold"),
                    prefs.modernStyle, this::fieldFont, () -> prefs.animationSpeed);
            modalSecond.setMaxLength(50);
            modalSecond.setFilter(ExchangeScreen::decimalInput);
            modalSecond.setValue(second);
        }
    }

    private Area modalBox() {
        int w = Math.min(418, window.width() - 26);
        if (!welcome && assetDetails) {
            int h = Math.min(window.height() - 12, 186);
            return new Area(window.x() + (window.width() - w) / 2, window.y() + (window.height() - h) / 2, w, h);
        }
        if (!welcome && cashForm != CashForm.NONE) {
            int h = Math.min(window.height() - 12, cashForm == CashForm.EXCHANGE ? 199 : 190);
            return new Area(window.x() + (window.width() - w) / 2, window.y() + (window.height() - h) / 2, w, h);
        }
        Component message = welcome ? label("welcome_text") : dialog.description();
        int lines = font.split(message, w - 22).size();
        int choices = welcome ? 1 : dialog.inputAction() != null || editingOrder != null ? 2 : dialog.choices().size();
        int h = Math.min(window.height() - 14, Math.max(70, 32 + (protectionForm ? 20 : 0) + (modalCoin != null ? 26 : 0) + (dialog != null && dialog.choices().size() == 8 ? 21 : 0) + Math.min(lines, 10) * 11
                + ((choices + 1) / 2) * 21 + (editingOrder != null ? 65 : dialog != null && dialog.inputAction() != null ? 43 : 0)));
        return new Area(window.x() + (window.width() - w) / 2, window.y() + (window.height() - h) / 2, w, h);
    }

    private List<Choice> dialogChoices() {
        if (welcome) return List.of(new Choice(label("continue"), () -> {
            prefs.welcomed.add(minecraft.player.getUUID().toString());
            prefs.save();
            welcome = false;
        }, VIOLET));
        if (cashForm != CashForm.NONE) return List.of(
                new Choice(label(cashForm == CashForm.EXCHANGE ? "exchange" : "submit_transfer"), this::submitCash, GREEN),
                new Choice(label("cancel"), this::dismiss, MUTED));
        if (dialog.inputAction() == null && editingOrder == null) return dialog.choices();
        return List.of(new Choice(label("confirm"), this::submitPrompt, GREEN), new Choice(label("cancel"), this::dismiss, MUTED));
    }

    private Area choiceBox(Area dialogBox, int index, int total) {
        int columns = total == 1 ? 1 : 2;
        int w = (dialogBox.width() - 22 - (columns - 1) * 5) / columns;
        int rows = (total + columns - 1) / columns;
        return new Area(dialogBox.x() + 11 + (index % columns) * (w + 5),
                dialogBox.bottom() - 9 - (rows - index / columns) * 21, w, 18);
    }

    private void renderDialog(GuiGraphics graphics, int mx, int my, float partial) {
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 350);
        graphics.fill(window.x(), window.y(), window.right(), window.bottom(), 0xa4050816);
        Area area = modalBox();
        surface(graphics, area, PANEL);
        if (cashForm != CashForm.NONE) {
            renderCash(graphics, area, mx, my, partial);
            graphics.pose().popPose();
            return;
        }
        if (assetDetails) {
            renderAssetInfo(graphics, area);
            Area close = choiceBox(area, 0, 1);
            paintButton(graphics, close, label("close"), false, VIOLET, close.contains(mx, my), false);
            graphics.pose().popPose();
            if (exactTooltip != null) drawTooltip(graphics, exactTooltip, mx, my);
            return;
        }
        if (welcome) modalTitle(graphics, area, label("welcome_title"), area.y() + 9, VIOLET);
        var description = welcome ? label("welcome_text") : dialog.description();
        int y = area.y() + (welcome ? 22 : 10);
        if (modalCoin != null) {
            String name = modalCoin.displayName();
            int nameWidth = Math.min(textWidth(name, true), area.width() - 48);
            int start = area.x() + (area.width() - 25 - nameWidth) / 2;
            CoinAtlas.draw(graphics, modalCoin.name(), start, y, 20);
            fitText(graphics, name, start + 25, y + 6, nameWidth, TEXT);
            y += 26;
        }
        var choices = dialogChoices();
        int bottom = modalInput != null ? modalInput.getY() - (protectionForm ? 20 : 0) : choiceBox(area, 0, Math.max(1, choices.size())).y() - 2;
        int wrap = area.width() - 28;
        var lines = font.split(description, wrap);
        int firstLineEnd = description.getString().indexOf('\n');
        String title = firstLineEnd < 0 ? description.getString() : description.getString().substring(0, firstLineEnd);
        int titleLines = welcome ? 0 : font.split(Component.literal(title), wrap).size();
        var bar = bar(ListPane.MODAL);
        var body = setupScroll(bar, new Area(area.x() + 10, y, area.width() - 20, Math.max(1, bottom - y)),
                lines.size(), 11, modalScroll, value -> modalScroll = value);
        graphics.enableScissor(body.x(), body.y(), body.right(), body.bottom());
        int lineY = y - bar.displacement();
        for (int i = bar.first(); i < lines.size() && lineY < body.bottom(); i++, lineY += 11) {
            Component line = Component.literal(formatted(lines.get(i)));
            if (i < titleLines) modalTitle(graphics, area, line, lineY, TEXT);
            else text(graphics, line, body.x() + 1, lineY, body.width() - 2, TEXT, false);
        }
        graphics.disableScissor();
        bar.render(graphics, mouseX, mouseY);
        if (protectionForm) {
            for (int index = 0; index < 5; index++) {
                var option = option(protectionForStop, index);
                Area quick = protectionQuick(area, index);
                paintButton(graphics, quick, optionLabel(protectionForStop, option), option.equals(modalReturn), VIOLET,
                        quick.contains(mx, my) ? 1 : 0, false, modalTrigger(option) != null);
            }
        }
        if (modalInput != null) modalInput.render(graphics, mx, my, partial);
        if (modalSecond != null) modalSecond.render(graphics, mx, my, partial);
        if (modalError != null) text(graphics, modalError, area.x() + 11, choiceBox(area, 0, 2).y() - 17,
                area.width() - 22, RED, false);
        if (modalSlider != null) modalSlider.render(graphics, mx, my, partial);
        for (int i = 0; i < choices.size(); i++) {
            var choice = choices.get(i);
            Area box = choiceBox(area, i, choices.size());
            paintButton(graphics, box, choice.label(), false, choice.color(), box.contains(mx, my), false);
        }
        graphics.pose().popPose();
    }

    private EditBox activeModalField() {
        return modalSecond != null && modalSecond.isFocused() ? modalSecond : modalInput;
    }

    private Area directionBox(Area area) {
        return new Area(area.x() + 12, area.y() + 25, area.width() - 24, 18);
    }

    private void renderCash(GuiGraphics graphics, Area area, int mx, int my, float partial) {
        int x = area.x() + 12, max = area.width() - 24;
        boolean exchange = cashForm == CashForm.EXCHANGE;
        modalTitle(graphics, area, dialog.description(), area.y() + 10, TEXT);
        var rates = account == null ? null : account.rates();
        if (exchange) {
            Area direction = directionBox(area);
            paintButton(graphics, direction, Component.literal(buyUsdt ? "EMC → USDT" : "USDT → EMC"),
                    true, VIOLET, direction.contains(mx, my), false);
            BigDecimal debit = null, credit = null;
            if (rates != null && positive(modalInput.getValue())) {
                var amount = new BigDecimal(modalInput.getValue());
                try {
                    var exchangeRates = new com.sss.projectecrypto.economy.ExchangeRates(
                            rates.emcPerUsdt(), rates.withdrawalFee(), rates.minimum());
                    debit = buyUsdt ? new BigDecimal(exchangeRates.purchaseCost(amount)) : amount;
                    credit = buyUsdt ? amount : new BigDecimal(exchangeRates.withdrawalProceeds(amount));
                } catch (IllegalArgumentException ignored) {
                    // An incomplete amount should not produce a preview.
                }
            }
            for (int index = 0; index < EXCHANGE_PORTIONS.length; index++) {
                int percent = EXCHANGE_PORTIONS[index];
                Area quick = cashQuick(area, index);
                Component title = Component.literal(percent == 0 ? "MIN" : percent == 100 ? "MAX" : percent + "%");
                paintButton(graphics, quick, title, false, VIOLET, quick.contains(mx, my) ? 1 : 0, false,
                        exchangePortion(percent) != null);
            }
            boolean compact = area.height() < 195;
            int top = area.y() + 89;
            int cardHeight = compact ? 19 : 23;
            int half = (max - 4) / 2;
            int first = compact ? (max - 8) / 3 : half;
            int second = compact ? first : max - half - 4;
            cashInfo(graphics, new Area(x, top, first, cardHeight), label("exchange_rate"),
                    rates == null ? "—" : "1 USDT = " + price(rates.emcPerUsdt()) + " EMC", MUTED);
            cashInfo(graphics, new Area(x + first + 4, top, second, cardHeight), label("fees"),
                    rates == null ? "—" : CompactAmounts.money(buyUsdt ? BigDecimal.ZERO : rates.withdrawalFee()) + "%", MUTED);
            Area free = compact ? new Area(x + first + second + 8, top, max - first - second - 8, cardHeight)
                    : new Area(x, top + 26, max, cardHeight);
            cashInfo(graphics, free, label("free"), exchangeAmount(sourceBalance(), buyUsdt), TEXT);
            int resultY = top + (compact ? 21 : 52);
            cashInfo(graphics, new Area(x, resultY, half, cardHeight), label("exchange_debit"), exchangeAmount(debit, buyUsdt), RED);
            cashInfo(graphics, new Area(x + half + 4, resultY, max - half - 4, cardHeight), label("exchange_credit"),
                    exchangeAmount(credit, !buyUsdt), GREEN);
        } else {
            Area direction = directionBox(area);
            paintButton(graphics, direction, Component.literal(transferTicker() + " ▾"), currencyPicker, BLUE,
                    direction.contains(mx, my), false);
            Component availability = label("available_balance", formattedTransferAmount(transferAvailable()));
            text(graphics, modalError == null ? availability : modalError, x, area.y() + 45, max,
                    modalError == null ? MUTED : RED, false);
            renderTransferFees(graphics, area);
            modalSecond.render(graphics, mx, my, partial);
        }
        modalInput.render(graphics, mx, my, partial);
        List<Choice> choices = dialogChoices();
        for (int index = 0; index < choices.size(); index++) {
            Choice choice = choices.get(index);
            Area button = choiceBox(area, index, choices.size());
            paintButton(graphics, button, choice.label(), false, choice.color(), button.contains(mx, my) ? 1 : 0, false,
                    index != 0 || cashSubmitEnabled());
        }
        if (!exchange && currencyPicker) renderCurrencies(graphics, area, mx, my);
    }

    private void cashInfo(GuiGraphics graphics, Area box, Component title, String value, int color) {
        rounded(graphics, box, 4, CHART);
        text(graphics, title, box.x() + 5, box.y() + 2, box.width() - 10, MUTED, false);
        fitText(graphics, value, box.x() + 5, box.y() + box.height() - 10, box.width() - 10, color);
    }

    private static String exchangeAmount(BigDecimal amount, boolean emc) {
        if (amount == null) return "—";
        return (emc ? CompactAmounts.groupedExact(amount) : CompactAmounts.moneyFull(amount)) + (emc ? " EMC" : " USDT");
    }

    private static final int[] EXCHANGE_PORTIONS = {0, 10, 25, 50, 75, 100};

    private BigDecimal sourceBalance() {
        if (account == null) return null;
        return buyUsdt ? account.emc() == null ? null : new BigDecimal(account.emc()) : account.free();
    }

    private BigDecimal exchangePortion(int percent) {
        var rates = account == null ? null : account.rates();
        var balance = sourceBalance();
        if (rates == null || balance == null || rates.emcPerUsdt().signum() <= 0) return null;
        BigDecimal spend = balance.multiply(BigDecimal.valueOf(percent)).movePointLeft(2);
        BigDecimal usdt = buyUsdt ? spend.setScale(0, RoundingMode.DOWN).divide(rates.emcPerUsdt(), 8, RoundingMode.DOWN)
                : spend.setScale(8, RoundingMode.DOWN);
        BigDecimal cap = buyUsdt ? com.sss.projectecrypto.economy.ExchangeRates.MAX_USDT.subtract(account.total())
                : com.sss.projectecrypto.economy.ExchangeRates.MAX_USDT;
        BigDecimal minimum = rates.minimum();
        if (percent == 0 && !buyUsdt) {
            BigDecimal netRate = rates.emcPerUsdt().multiply(BigDecimal.ONE.subtract(rates.withdrawalFee().movePointLeft(2)));
            if (netRate.signum() <= 0) return null;
            minimum = minimum.max(BigDecimal.ONE.divide(netRate, 8, RoundingMode.CEILING));
        }
        BigDecimal value = percent == 0 ? minimum : usdt.min(cap);
        return validExchange(value) ? value : null;
    }

    private boolean validExchange(BigDecimal value) {
        var rates = account == null ? null : account.rates();
        var balance = sourceBalance();
        if (rates == null || balance == null || value == null || value.compareTo(rates.minimum()) < 0
                || value.compareTo(com.sss.projectecrypto.economy.ExchangeRates.MAX_USDT) > 0) return false;
        BigDecimal debit = buyUsdt ? value.multiply(rates.emcPerUsdt()).setScale(0, RoundingMode.CEILING) : value;
        if (debit.compareTo(balance) > 0) return false;
        if (buyUsdt) return account.total().add(value).compareTo(com.sss.projectecrypto.economy.ExchangeRates.MAX_USDT) <= 0;
        BigDecimal net = BigDecimal.ONE.subtract(rates.withdrawalFee().movePointLeft(2));
        return value.multiply(rates.emcPerUsdt()).multiply(net).compareTo(BigDecimal.ONE) >= 0;
    }

    private Area cashQuick(Area area, int index) {
        int width = (area.width() - 24) / EXCHANGE_PORTIONS.length;
        return new Area(area.x() + 12 + index * width, area.y() + 71, width - 2, 14);
    }

    private boolean cashSubmitEnabled() {
        if (cashForm != CashForm.EXCHANGE) return true;
        return modalInput != null && positive(modalInput.getValue()) && validExchange(new BigDecimal(modalInput.getValue()));
    }

    private String transferTicker() { return transferAsset == null ? "USDT" : transferAsset.name(); }

    private void modalTitle(GuiGraphics graphics, Area area, Component title, int y, int color) {
        centerScaled(graphics, title.getString(), area.x() + area.width() / 2, y, area.width() - 30, 1F, color, true);
    }

    private String formattedTransferAmount(BigDecimal amount) {
        if (amount == null) return "—";
        String value = transferAsset == null ? CompactAmounts.moneyFull(amount) : CompactAmounts.groupedExact(amount);
        return value + " " + transferTicker();
    }

    private void renderTransferFees(GuiGraphics graphics, Area area) {
        int top = area.y() + 96;
        int height = Math.min(39, choiceBox(area, 0, 2).y() - top - 3);
        if (height < 15) return;
        Area panel = new Area(area.x() + 12, top, area.width() - 24, height);
        pixelFrame(graphics, panel, CARD_FRAME, CHART);
        var terms = positive(modalInput.getValue())
                ? TransferTerms.of(new BigDecimal(modalInput.getValue()), transferAsset) : null;
        int row = (height - 6) / 3;
        float scale = Math.min(1F, row / (float) font.lineHeight);
        fitText(graphics, label("transfer_gross", formattedTransferAmount(terms == null ? null : terms.gross())).getString(),
                panel.x() + 5, top + 3, panel.width() - 10, TEXT, scale);
        fitText(graphics, label("transfer_fee", formattedTransferAmount(terms == null ? null : terms.fee())).getString(),
                panel.x() + 5, top + 3 + row, panel.width() - 10, ORANGE, scale);
        fitText(graphics, label("transfer_net", formattedTransferAmount(terms == null ? null : terms.net())).getString(),
                panel.x() + 5, top + 3 + 2 * row, panel.width() - 10, GREEN, scale);
    }

    private BigDecimal transferAvailable() {
        if (account == null) return null;
        if (transferAsset == null) return account.free();
        var asset = holding(transferAsset);
        return asset == null ? BigDecimal.ZERO : asset.free();
    }

    private int currencyCount() { return 1 + (account == null ? 0 : portfolioHoldings().size()); }

    private Area currencyOption(Area area, int index) {
        return new Area(area.x() + 13, area.y() + 45 + index * 16, area.width() - 26, 16);
    }

    private void renderCurrencies(GuiGraphics graphics, Area area, int mx, int my) {
        int count = Math.min(5, currencyCount());
        Area first = currencyOption(area, 0);
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 30);
        surface(graphics, new Area(first.x() - 1, first.y() - 1, first.width() + 2, count * 16 + 2), CHART);
        var bar = bar(ListPane.CURRENCIES);
        Area list = setupScroll(bar, new Area(first.x(), first.y(), first.width(), count * 16), currencyCount(), 16,
                currencyScroll, value -> currencyScroll = value);
        graphics.enableScissor(list.x(), list.y(), list.right(), list.bottom());
        var holdings = account == null ? List.<ExchangeWire.Holding>of() : portfolioHoldings();
        for (int index = 0; index <= count && index + bar.first() < currencyCount(); index++) {
            int value = bar.first() + index;
            String ticker = value == 0 ? "USDT" : holdings.get(value - 1).asset().name();
            var row = new Area(list.x(), list.y() + index * 16 - bar.displacement(), list.width(), 16);
            if (row.contains(mx, my)) rounded(graphics, row, 4, 0xff282d4d);
            CoinAtlas.draw(graphics, ticker, row.x() + 4, row.y() + 3, 10);
            text(graphics, Component.literal(ticker), row.x() + 20, row.y() + 4, row.width() - 24, TEXT, false);
            BigDecimal available = value == 0 ? account == null ? null : account.free() : holdings.get(value - 1).free();
            var balanceCell = new Area(row.x() + row.width() / 2, row.y(), row.width() / 2, row.height());
            if (value == 0) moneyText(graphics, balanceCell, available, " USDT", MUTED, true);
            else numberText(graphics, balanceCell, 0, available, "", MUTED, true);
        }
        graphics.disableScissor();
        bar.render(graphics, mx, my);
        graphics.pose().popPose();
    }

    private void submitPrompt() {
        String value = modalInput == null ? "" : modalInput.getValue().trim();
        if (protectionForm && protectingPosition == null) {
            if (!value.isEmpty() && !decimalInput(value) || value.equals(".")) { modalError = label("invalid_trigger"); return; }
            if (protectionForStop) { stopText = value; stopReturn = modalReturn; }
            else { takeText = value; takeReturn = modalReturn; }
            dismiss();
            syncProtection();
            return;
        }
        String command;
        if (editingOrder != null) {
            String trigger = modalSecond.getValue();
            if (!positive(value)) { modalError = label("invalid_quantity"); return; }
            if (!positive(trigger)) { modalError = label("invalid_trigger"); return; }
            command = (futures() ? "futures limit " : "order ") + "edit " + editingOrder.id() + " " + value + " " + trigger;
        } else command = dialog.inputAction().apply(value);
        if (command == null) { modalError = label("invalid_amount"); return; }
        dismiss();
        send(command);
    }

    private void dismiss() {
        resetModalInteraction();
        dialog = null;
        modalError = null;
        protectionForm = false;
        protectingPosition = null;
        modalReturn = null;
        editingOrder = null;
        currencyPicker = false;
        modalSlider = null;
        modalInput = modalSecond = null;
        modalCoin = null;
        assetDetails = false;
        cashForm = CashForm.NONE;
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (!transition.interactive()) return true;
        if (welcome || dialog != null) {
            var box = modalBox();
            var choices = dialogChoices();
            if (protectionForm && button == 0) {
                for (int index = 0; index < 5; index++) {
                    if (!protectionQuick(box, index).contains(x, y)) continue;
                    BigDecimal option = option(protectionForStop, index);
                    BigDecimal target = modalTrigger(option);
                    if (target != null) {
                        updateField(modalInput, target.toPlainString());
                        modalReturn = option;
                        playSound();
                    }
                    return true;
                }
            }
            if (button == 0 && visibleLists.contains(bar(ListPane.MODAL)) && bar(ListPane.MODAL).click(x, y)) return true;
            if (modalSlider != null && modalSlider.mouseClicked(x, y, button)) {
                modalSlider.setFocused(true);
                return true;
            }
            if (cashForm == CashForm.TRANSFER && button == 0) {
                if (directionBox(box).contains(x, y)) {
                    currencyPicker = !currencyPicker;
                    return true;
                }
                if (currencyPicker) {
                    var bar = bar(ListPane.CURRENCIES);
                    if (bar.click(x, y)) return true;
                    if (bar.contains(x, y) && bar.indexAt(y) < currencyCount()) {
                        int value = bar.indexAt(y);
                        String recipient = modalSecond.getValue();
                        transferAsset = value == 0 ? null : portfolioHoldings().get(value - 1).asset();
                        createCashFields("", recipient);
                        modalError = null;
                    }
                    currencyPicker = false;
                    return true;
                }
            }
            if (cashForm == CashForm.EXCHANGE && button == 0) {
                for (int index = 0; index < EXCHANGE_PORTIONS.length; index++) {
                    if (!cashQuick(box, index).contains(x, y)) continue;
                    BigDecimal value = exchangePortion(EXCHANGE_PORTIONS[index]);
                    if (value != null) {
                        modalInput.setValue(CompactAmounts.exact(value));
                        modalError = null;
                        playSound();
                    }
                    return true;
                }
            }
            if (cashForm == CashForm.EXCHANGE && button == 0 && directionBox(box).contains(x, y)) {
                buyUsdt = !buyUsdt;
                playSound();
                return true;
            }
            if (modalInput != null && modalInput.mouseClicked(x, y, button)) {
                modalInput.setFocused(true);
                if (modalSecond != null) modalSecond.setFocused(false);
                return true;
            }
            if (modalSecond != null && modalSecond.mouseClicked(x, y, button)) {
                modalSecond.setFocused(true);
                modalInput.setFocused(false);
                return true;
            }
            for (int i = 0; i < choices.size(); i++) {
                if (button == 0 && choiceBox(box, i, choices.size()).contains(x, y)) {
                    if (i == 0 && !cashSubmitEnabled()) return true;
                    playSound();
                    choices.get(i).action().run();
                    return true;
                }
            }
            return true;
        }
        if (super.mouseClicked(x, y, button)) {
            if (dialog != null) clearBackgroundFocus();
            return true;
        }
        if (button != 0) return false;
        for (int i = visibleLists.size() - 1; i >= 0; i--) {
            if (visibleLists.get(i).click(x, y)) return true;
        }
        if (trading() && shownDrawer().contains(x, y)) {
            if (!drawer || drawerProgress < .9) return true;
            Area body = drawerBody(drawerBox());
            if (body.contains(x, y)) {
                var rows = filteredAssets();
                var marketBar = bar(ListPane.MARKETS);
                int index = marketBar.indexAt(y);
                if (visibleLists.contains(marketBar) && index < rows.size()) {
                    var asset = rows.get(index);
                    if (x < body.x() + 16) {
                        if (!prefs.favorites.remove(asset)) prefs.favorites.add(asset);
                        drawerRows = null;
                        preferencesChanged();
                    } else {
                        prefs.asset = asset;
                        changeChart();
                    }
                    playSound();
                }
            }
            return true;
        }
        if (trading() && chartPlot.contains(x, y)) {
            chartDrag = true;
            chartMoved = false;
            return true;
        }
        if (trading() && !fullscreen && lowerBody().contains(x, y) && account != null) {
            if (lower == Lower.POSITIONS && positionBody != null && positionBody.contains(x, y)) {
                for (var target : positionTargets) {
                    if (!target.row().contains(x, y)) continue;
                    var row = position(target.id());
                    if (row == null) return true;
                    selectedPosition = row.id();
                    selectedOrder = null;
                    if (target.close().contains(x, y)) send("futures close " + row.id());
                    else managePosition(row);
                    return true;
                }
            }
            if (lower == Lower.ORDERS && orderBody != null && orderBody.contains(x, y)) {
                for (var target : orderTargets) {
                    if (!target.row().contains(x, y)) continue;
                    if (target.cancel().contains(x, y)) requestCancel(target.order());
                    else manageOrder(target.order());
                    return true;
                }
            }
        } else if (tab == Tab.PORTFOLIO && !portfolioStats && account != null
                && visibleLists.contains(bar(ListPane.ASSETS)) && portfolioBody().contains(x, y)) {
            var holdings = portfolioHoldings();
            int rowIndex = bar(ListPane.ASSETS).indexAt(y);
            if (rowIndex < holdings.size()) {
                var item = holdings.get(rowIndex);
                prefs.asset = item.asset();
                selectedPosition = null;
                manageAsset(item);
            } else {
                int index = rowIndex - holdings.size();
                if (index < account.positions().size()) {
                    var row = account.positions().get(index);
                    selectedPosition = row.id();
                    managePosition(row);
                }
            }
            return true;
        }
        return false;
    }

    @Override public boolean mouseScrolled(double x, double y, double delta) {
        if (!transition.interactive()) return true;
        if (welcome || dialog != null) {
            if (currencyPicker) bar(ListPane.CURRENCIES).wheel(x, y, delta);
            else if (visibleLists.contains(bar(ListPane.MODAL))) bar(ListPane.MODAL).wheel(x, y, delta);
            return true;
        }
        for (int i = visibleLists.size() - 1; i >= 0; i--) {
            if (visibleLists.get(i).wheel(x, y, delta)) return true;
        }
        if (trading() && shownDrawer().contains(x, y)) return true;
        if (trading() && chartPlot.contains(x, y)) {
            chart.zoom(delta);
            return true;
        }
        if (tab == Tab.PORTFOLIO && !portfolioStats && distributionArea(portfolioGraph()).contains(x, y)) {
            distributionScroll = Math.max(0, Math.min(22, distributionScroll + (delta < 0 ? 1 : -1)));
            return true;
        }
        if ((!trading() && content.contains(x, y)) || (trading() && !fullscreen && lowerPanel.contains(x, y))) {
            int max = tab == Tab.HISTORY ? history.size() : tab == Tab.PORTFOLIO && portfolioStats ? 4 : tab == Tab.PORTFOLIO && account != null
                    ? ownedAssets.size() + account.positions().size()
                    : lower == Lower.POSITIONS && account != null ? account.positions().size()
                    : lower == Lower.RECENT ? recent.size() : orders().size();
            bodyScroll = Math.max(0, Math.min(Math.max(0, max - 1), bodyScroll + (delta < 0 ? 1 : -1)));
            return true;
        }
        return super.mouseScrolled(x, y, delta);
    }

    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (!transition.interactive()) return true;
        if (dialog != null || welcome) {
            if (button == 0) {
                var modalList = bar(currencyPicker ? ListPane.CURRENCIES : ListPane.MODAL);
                if (visibleLists.contains(modalList) && modalList.drag(y)) return true;
            }
            if (modalSlider != null && modalSlider.isFocused()) return modalSlider.mouseDragged(x, y, button, dx, dy);
            if (!currencyPicker && activeModalField() != null) return activeModalField().mouseDragged(x, y, button, dx, dy);
            return true;
        }
        if (button == 0) for (ListScroll bar : visibleLists) if (bar.drag(y)) return true;
        if (chartDrag && button == 0) {
            chartMoved |= dx != 0 || dy != 0;
            chart.pan(dx, Math.max(1, chartPlot.width() - 63));
            return true;
        }
        return super.mouseDragged(x, y, button, dx, dy);
    }

    @Override public boolean mouseReleased(double x, double y, int button) {
        if (!transition.interactive()) return true;
        if (button == 0) scrollBars.values().forEach(ListScroll::release);
        if (modalSlider != null && modalSlider.isFocused()) modalSlider.setFocused(false);
        if (button == 0 && chartDrag) {
            chartDrag = false;
            chart.finishPan();
            if (!chartMoved && !shownDrawer().contains(x, y)) chart.clickLine(chartPlot, tradingLines(), x, y);
            return true;
        }
        return super.mouseReleased(x, y, button);
    }

    @Override public boolean charTyped(char character, int modifiers) {
        if (!transition.interactive()) return true;
        if (currencyPicker) return true;
        if (welcome || dialog != null) {
            var field = activeModalField();
            return field != null && field.charTyped(character, modifiers);
        }
        return super.charTyped(character, modifiers);
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == 256) { if (currencyPicker) currencyPicker = false; else onClose(); return true; }
        if (!transition.interactive()) return true;
        if (currencyPicker) {
            if (key == 257 || key == 335) currencyPicker = false;
            return true;
        }
        if (welcome || dialog != null) {
            if ((key == 257 || key == 335) && (welcome || modalInput != null)) {
                if (welcome) dialogChoices().get(0).action().run();
                else if (cashForm != CashForm.NONE) { if (cashSubmitEnabled()) submitCash(); }
                else submitPrompt();
                return true;
            }
            if (key == 258 && modalSecond != null) {
                boolean primary = modalInput.isFocused();
                modalInput.setFocused(!primary);
                modalSecond.setFocused(primary);
                return true;
            }
            var field = activeModalField();
            return field != null && field.keyPressed(key, scan, modifiers);
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override public void onClose() {
        if (transition.closing()) return;
        if (welcome) {
            welcome = false;
            return;
        } else if (dialog != null) {
            dismiss();
            return;
        } else if (drawer) {
            drawer = false;
            refreshWidgets();
            return;
        } else if (fullscreen) {
            fullscreen = false;
            layout();
            refreshWidgets();
            return;
        }
        beginClose();
    }

    private void beginClose() {
        resetModalInteraction();
        transition.configure(prefs.animationSpeed);
        transition.beginClose();
    }

    @Override public void removed() {
        transition.release(minecraft);
        prefs.save();
        if (modern != null) { modern.close(); modern = null; }
        super.removed();
    }

    @Override public boolean isPauseScreen() { return false; }

    private void playSound() {
        if (prefs.interfaceSounds && prefs.soundVolume > 0) {
            minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                    SoundEvents.UI_BUTTON_CLICK.value(), 1.0F, prefs.soundVolume / 100F));
        }
    }

    private AbstractButton button(Area area, Component label, String tooltip, boolean active, int accent, Runnable callback) {
        return button(area, label, tooltip, active, accent, callback, () -> true);
    }

    private AbstractButton button(Area area, Component label, String tooltip, boolean selected, int accent, Runnable callback,
                        java.util.function.BooleanSupplier enabled) {
        return button(area, label, tooltip, selected, accent, callback, enabled, () -> selected);
    }

    private AbstractButton button(Area area, Component label, String tooltip, boolean selected, int accent, Runnable callback,
                        java.util.function.BooleanSupplier enabled, java.util.function.BooleanSupplier selection) {
        return button(area, label, tooltip, accent, callback, enabled, selection, false, false);
    }

    private void headerButton(Area area, Component label, boolean selected, boolean balance, Runnable callback) {
        button(area, label, null, VIOLET, callback, () -> true, () -> selected, true, balance);
    }

    private AbstractButton button(Area area, Component label, String tooltip, int accent, Runnable callback,
                                  java.util.function.BooleanSupplier enabled, java.util.function.BooleanSupplier selection,
                                  boolean header, boolean balance) {
        var widget = new AbstractButton(area.x(), area.y(), area.width(), area.height(), label) {
            private double hover;
            private int seenModalRevision;
            @Override public void onPress() { if (enabled.getAsBoolean()) callback.run(); }
            @Override protected void renderWidget(GuiGraphics graphics, int x, int y, float partial) {
                active = enabled.getAsBoolean();
                boolean dimmed = dialog != null || welcome;
                if (seenModalRevision != modalRevision) {
                    seenModalRevision = modalRevision;
                    hover = 0;
                }
                boolean held = active && !dimmed && isHovered && getFocused() == this && isDragging();
                hover = animate(hover, active && !dimmed && isHoveredOrFocused());
                if (header) {
                    var box = held ? new Area(area.x(), area.y() + 1, area.width(), area.height() - 1) : area;
                    boolean selected = selection.getAsBoolean();
                    ExchangeTheme.pixelButton(graphics, box, selected, balance, hover);
                    if (!getMessage().getString().isEmpty()) centerScaled(graphics, getMessage().getString(),
                            box.x() + box.width() / 2, box.y() + (box.height() - 9) / 2,
                            box.width() - 8, 1F, TEXT, selected);
                } else if (!prefs.modernStyle) {
                    super.renderWidget(graphics, x, y, partial);
                    if (active && selection.getAsBoolean()) graphics.hLine(area.x() + 4, area.right() - 5, area.bottom() - 3, accent);
                } else {
                    paintButton(graphics, area, getMessage(), active && selection.getAsBoolean(), active ? accent : MUTED,
                            hover, held, active, area.equals(tradeSubmitArea));
                }
            }
            @Override public void renderString(GuiGraphics graphics, net.minecraft.client.gui.Font ignored, int color) {
                int length = Math.min(area.width() - 6, textWidth(getMessage().getString(), false));
                text(graphics, getMessage(), area.x() + Math.max(3, (area.width() - length) / 2),
                        area.y() + (area.height() - 9) / 2, Math.max(1, length), active ? TEXT : MUTED, false);
            }
            @Override protected void updateWidgetNarration(NarrationElementOutput output) { defaultButtonNarrationText(output); }
            @Override public void playDownSound(net.minecraft.client.sounds.SoundManager sounds) { ExchangeScreen.this.playSound(); }
        };
        if (tooltip != null) widget.setTooltip(Tooltip.create(label(tooltip)));
        return addRenderableWidget(widget);
    }

    private void slider(Area area, java.util.function.Supplier<String> valueText, double value, DoubleConsumer update) {
        addRenderableWidget(makeSlider(area, valueText, value, update));
    }

    private AbstractSliderButton makeSlider(Area area, java.util.function.Supplier<String> valueText, double value, DoubleConsumer update) {
        return new AbstractSliderButton(area.x(), area.y(), area.width(), area.height(),
                Component.literal(valueText.get()), value) {
            @Override protected void updateMessage() { setMessage(Component.literal(valueText.get())); }
            @Override protected void applyValue() { update.accept(this.value); preferencesChanged(); }
            @Override public void renderWidget(GuiGraphics graphics, int x, int y, float partial) {
                if (!prefs.modernStyle) {
                    super.renderWidget(graphics, x, y, partial);
                    return;
                }
                int trackY = area.bottom() - 5;
                int thumb = area.x() + 5 + (int) ((area.width() - 10) * this.value);
                rounded(graphics, new Area(area.x() + 3, trackY, area.width() - 6, 4), 2, LINE);
                rounded(graphics, new Area(area.x() + 3, trackY, thumb - area.x() - 1, 4), 2, VIOLET);
                if (isHoveredOrFocused()) rounded(graphics, new Area(thumb - 6, trackY - 4, 12, 12), 6, tint(VIOLET, 61));
                rounded(graphics, new Area(thumb - 4, trackY - 2, 8, 8), 4, TEXT);
                rounded(graphics, new Area(thumb - 3, trackY - 1, 6, 6), 3, VIOLET);
                text(graphics, getMessage(), area.x() + 6, area.y(), area.width() - 10, TEXT, false);
            }
        };
    }

    private void paintButton(GuiGraphics graphics, Area area, Component label, boolean selected, int accent,
                             boolean hover, boolean pressed) {
        paintButton(graphics, area, label, selected, accent, hover ? 1 : 0, pressed, true);
    }

    private void paintButton(GuiGraphics graphics, Area area, Component label, boolean selected, int accent,
                             double hover, boolean pressed, boolean enabled) {
        paintButton(graphics, area, label, selected, accent, hover, pressed, enabled, false);
    }

    private void paintButton(GuiGraphics graphics, Area area, Component label, boolean selected, int accent,
                             double hover, boolean pressed, boolean enabled, boolean stepped) {
        var box = pressed ? new Area(area.x(), area.y() + 1, area.width(), area.height() - 1) : area;
        double emphasis = Math.max(hover * .55, selected ? .65 : 0);
        int outline = mix(LINE, accent, emphasis);
        if (emphasis > 0) rounded(graphics, new Area(box.x() - 1, box.y() - 1, box.width() + 2, box.height() + 2),
                7, tint(accent, (int) (58 * emphasis)));
        int color = !enabled ? 0xff181c2a : mix(0xff20243b, accent, selected ? .25 + hover * .1 : hover * .12);
        if (stepped) pixelFrame(graphics, box, outline, color);
        else {
            rounded(graphics, box, 6, outline);
            rounded(graphics, box.inset(1), 5, color);
        }
        var inset = new Area(box.x() + 2, box.y() + 2, box.width() - 4, box.height() - (pressed ? 3 : 5));
        rounded(graphics, inset, 4, mix(color, TEXT, pressed ? .01 : .05));
        centerScaled(graphics, label.getString(), box.x() + box.width() / 2, box.y() + (box.height() - 9) / 2,
                box.width() - 6, box.height() >= 30 ? 1.17F : 1F, enabled ? TEXT : MUTED, selected);
    }
}
