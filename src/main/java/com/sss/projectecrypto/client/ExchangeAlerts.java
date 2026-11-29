package com.sss.projectecrypto.client;

import com.sss.projectecrypto.ProjectECrypto;
import com.sss.projectecrypto.network.ExchangeWire;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastComponent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayDeque;

import static com.sss.projectecrypto.client.ExchangeTheme.*;

@Mod.EventBusSubscriber(modid = ProjectECrypto.MOD_ID, value = Dist.CLIENT)
public final class ExchangeAlerts {
    private static final ArrayDeque<ExchangeWire.Activity> QUEUE = new ArrayDeque<>();
    private static long next;

    private ExchangeAlerts() {}

    public static void enqueue(ExchangeWire.Activity message) {
        if (QUEUE.stream().anyMatch(item -> item.asset() == message.asset() && item.type().equals(message.type())
                && item.text().equals(message.text()))) return;
        if (QUEUE.size() >= 8) QUEUE.removeFirst();
        QUEUE.addLast(message);
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) { QUEUE.clear(); next = 0; return; }
        if (QUEUE.isEmpty() || System.nanoTime() < next) return;
        var prefs = client.screen instanceof ExchangeScreen screen ? screen.preferences() : ExchangePreferences.load();
        if (!prefs.notifications) { QUEUE.clear(); return; }
        var message = QUEUE.removeFirst();
        client.getToasts().addToast(new Notification(message, prefs.notificationSeconds * 1000L));
        next = System.nanoTime() + (prefs.notificationSeconds + 1) * 1_000_000_000L;
        if (prefs.soundVolume > 0) client.getSoundManager().play(SimpleSoundInstance.forUI(
                SoundEvents.EXPERIENCE_ORB_PICKUP, 1.1F, prefs.soundVolume / 100F));
    }

    private record Notification(ExchangeWire.Activity activity, long duration) implements Toast {
        @Override
        public Visibility render(GuiGraphics graphics, ToastComponent component, long elapsed) {
            surface(graphics, new Area(1, 1, width() - 2, height() - 3), PANEL);
            CoinAtlas.draw(graphics, activity.asset() == null ? "USDT" : activity.asset().name(), 8, 8, 15);
            var font = component.getMinecraft().font;
            graphics.drawString(font, ExchangeScreen.label("notify_" + activity.type()), 29, 6, VIOLET, false);
            graphics.drawString(font, font.plainSubstrByWidth(activity.text().getString(), width() - 35),
                    29, 17, TEXT, false);
            return elapsed >= duration ? Visibility.HIDE : Visibility.SHOW;
        }
    }
}
