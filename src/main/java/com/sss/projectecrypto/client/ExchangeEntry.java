package com.sss.projectecrypto.client;

import com.sss.projectecrypto.ProjectECrypto;
import moze_intel.projecte.gameObjs.gui.GUITransmutation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = ProjectECrypto.MOD_ID, value = Dist.CLIENT)
public final class ExchangeEntry {
    private ExchangeEntry() {}

    @SubscribeEvent
    public static void addButton(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof GUITransmutation screen)) return;
        var client = Minecraft.getInstance();
        if (client.player == null) return;
        int left = screen.getGuiLeft();
        int bottom = screen.getGuiTop() + screen.getYSize();
        var name = Component.translatable("gui.projecte_crypto.exchange_entry");
        int buttonWidth = Math.min(screen.getXSize(), Math.round(Math.max(42, client.font.width(name) + 12) * 1.5F));
        int buttonHeight = Math.min(18, screen.height - bottom);
        if (buttonHeight <= 0) return;
        var button = new Button(left, bottom + 2, buttonWidth, buttonHeight, name,
                ignored -> client.setScreen(new ExchangeScreen(screen)), narration -> narration.get()) {
            @Override public void renderString(GuiGraphics graphics, Font font, int color) {
                graphics.flush();
                graphics.drawCenteredString(font, name, getX() + getWidth() / 2,
                        getY() + (getHeight() - font.lineHeight) / 2, 0xffffffff);
            }
        };
        button.setTooltip(Tooltip.create(Component.translatable("gui.projecte_crypto.open")));
        event.addListener(button);
    }
}
