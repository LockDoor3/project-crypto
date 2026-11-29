package com.sss.projectecrypto.client;

import com.sss.projectecrypto.ProjectECrypto;
import com.sss.projectecrypto.economy.MarketAsset;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.TextureAtlasHolder;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

@Mod.EventBusSubscriber(modid = ProjectECrypto.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class CoinAtlas extends TextureAtlasHolder {
    private static final ResourceLocation TEXTURE = id("textures/atlas/coins.png");
    private static final ResourceLocation DEFINITION = id("coins");
    private static final Map<String, ResourceLocation> SPRITES = spriteIds();
    private static CoinAtlas atlas;

    private CoinAtlas() {
        super(Minecraft.getInstance().getTextureManager(), TEXTURE, DEFINITION);
    }

    @SubscribeEvent
    public static void register(RegisterClientReloadListenersEvent event) {
        atlas = new CoinAtlas();
        event.registerReloadListener(atlas);
    }

    public static void draw(GuiGraphics graphics, String ticker, int x, int y, int size) {
        ResourceLocation sprite = SPRITES.get(ticker);
        if (sprite != null && atlas != null) {
            // Atlas blits are immediate, while the panel and row backgrounds are buffered.
            graphics.flush();
            var image = atlas.getSprite(sprite);
            graphics.blit(TEXTURE, x, y, size, size, image.getX(), image.getY(),
                    image.contents().width(), image.contents().height(),
                    Math.round(image.contents().width() / (image.getU1() - image.getU0())),
                    Math.round(image.contents().height() / (image.getV1() - image.getV0())));
        }
    }

    private static Map<String, ResourceLocation> spriteIds() {
        Map<String, ResourceLocation> sprites = new HashMap<>();
        for (MarketAsset asset : MarketAsset.values()) {
            sprites.put(asset.name(), id("gui/coins/" + asset.name().toLowerCase(Locale.ROOT)));
        }
        sprites.put("USDT", id("gui/coins/usdt"));
        return Map.copyOf(sprites);
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation(ProjectECrypto.MOD_ID, path);
    }
}
