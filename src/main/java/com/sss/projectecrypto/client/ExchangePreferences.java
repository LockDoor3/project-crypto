package com.sss.projectecrypto.client;

import com.google.gson.Gson;
import com.mojang.logging.LogUtils;
import com.sss.projectecrypto.economy.MarketAsset;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

final class ExchangePreferences {
    private static final Gson JSON = new Gson();

    boolean modernFont = true;
    ExchangeTheme.Palette palette = ExchangeTheme.Palette.ONYX;
    boolean notifications = true;
    boolean interfaceSounds = true;
    boolean volumeBars;
    boolean tradeMarkers = true;
    boolean chartGrid = true;
    boolean crosshair = true;
    boolean currentPriceLine = true;
    boolean autoScale = true;
    boolean line;
    int soundVolume = 30;
    int notificationSeconds = 5;
    int refreshSeconds = 1;
    int leverage = 1;
    float animationSpeed = 1F;
    String interval = "1h";
    MarketAsset asset = MarketAsset.BTC;
    Set<MarketAsset> favorites = new HashSet<>();
    Set<String> welcomed = new HashSet<>();

    private static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve("projecte_crypto-client-ui.json");
    }

    static ExchangePreferences load() {
        try {
            Path file = path();
            if (Files.isRegularFile(file) && Files.size(file) < 256_000) {
                var result = JSON.fromJson(Files.readString(file), ExchangePreferences.class);
                if (result != null && result.favorites != null && result.welcomed != null && result.asset != null
                        && ExchangeChart.INTERVALS.contains(result.interval)) {
                    if (result.palette == null) result.palette = ExchangeTheme.Palette.ONYX;
                    result.leverage = Math.max(1, Math.min(125, result.leverage));
                    result.soundVolume = Math.max(0, Math.min(100, result.soundVolume));
                    result.notificationSeconds = Math.max(2, Math.min(10, result.notificationSeconds));
                    result.animationSpeed = Float.isFinite(result.animationSpeed)
                            ? Math.max(0.75F, Math.min(1.5F, result.animationSpeed)) : 1F;
                    if (!Set.of(1, 2, 3, 4, 5, 10, 15, 30, 60).contains(result.refreshSeconds)) {
                        result.refreshSeconds = 1;
                    }
                    return result;
                }
            }
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().warn("Could not read Project Crypto client preferences", error);
        }
        return new ExchangePreferences();
    }

    void save() {
        try {
            Path file = path();
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, JSON.toJson(this));
            Files.move(tmp, file, ATOMIC_MOVE, REPLACE_EXISTING);
        } catch (IOException error) {
            LogUtils.getLogger().warn("Could not save Project Crypto client preferences", error);
        }
    }
}
