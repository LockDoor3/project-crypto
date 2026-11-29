package com.sss.projectecrypto.client;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import com.sss.projectecrypto.ProjectECrypto;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import java.io.IOException;

/** Composites the GUI as one layer, including chart clipping, icons and both fonts. */
@Mod.EventBusSubscriber(modid = ProjectECrypto.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ExchangeTransition {
    private static ShaderInstance fadeShader;

    @SubscribeEvent
    public static void registerShader(RegisterShadersEvent event) throws IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(),
                new ResourceLocation(ProjectECrypto.MOD_ID, "exchange_fade"), DefaultVertexFormat.POSITION_TEX),
                shader -> fadeShader = shader);
    }
    private long started = System.nanoTime();
    private long duration = 275_000_000L;
    private double from;
    private boolean closing;
    private TextureTarget frame;

    void configure(float speed) { duration = (long) (275_000_000L / speed); }

    double progress() {
        double elapsed = Math.min(1, Math.max(0, (System.nanoTime() - started) / (double) duration));
        return closing ? Math.max(0, from - elapsed) : elapsed;
    }

    boolean interactive() { return !closing && progress() >= 1; }
    boolean closing() { return closing; }

    void beginClose() {
        if (closing) return;
        from = progress();
        started = System.nanoTime();
        closing = true;
    }

    static float opacity(double time) { return (float) (time * time * (3 - 2 * time)); }

    void render(GuiGraphics graphics, Minecraft minecraft, float opacity, Runnable draw) {
        if (fadeShader == null) {
            draw.run();
            return;
        }
        var main = minecraft.getMainRenderTarget();
        graphics.flush();
        var previousShader = RenderSystem.getShader();
        var previousColor = RenderSystem.getShaderColor().clone();
        int previousTexture = RenderSystem.getShaderTexture(0);
        boolean previousBlend = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean previousDepth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean previousDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        int srcRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB), dstRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        int srcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA), dstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        try {
            if (frame == null) frame = new TextureTarget(main.width, main.height, true, Minecraft.ON_OSX);
            else if (frame.width != main.width || frame.height != main.height) {
                frame.resize(main.width, main.height, Minecraft.ON_OSX);
            }
            // Draw over the same dimmed backdrop, then interpolate the finished RGB once.
            // This preserves correct icon and frame edges even when vanilla shaders write non-coverage alpha.
            RenderSystem.depthMask(true);
            frame.clear(Minecraft.ON_OSX);
            RenderSystem.depthMask(previousDepthMask);
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, frame.frameBufferId);
            GlStateManager._glBlitFrameBuffer(0, 0, main.width, main.height, 0, 0, frame.width, frame.height,
                    GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
            frame.bindWrite(true);
            draw.run();
            graphics.flush();

            main.bindWrite(true);
            RenderSystem.disableDepthTest();
            RenderSystem.enableBlend();
            RenderSystem.setShader(() -> fadeShader);
            RenderSystem.setShaderTexture(0, frame.getColorTextureId());
            RenderSystem.setShaderColor(1, 1, 1, opacity);
            var buffer = Tesselator.getInstance().getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
            buffer.vertex(-1, -1, 0).uv(0, 0).endVertex();
            buffer.vertex(1, -1, 0).uv(1, 0).endVertex();
            buffer.vertex(1, 1, 0).uv(1, 1).endVertex();
            buffer.vertex(-1, 1, 0).uv(0, 1).endVertex();
            BufferUploader.drawWithShader(buffer.end());
        } finally {
            main.bindWrite(true);
            RenderSystem.setShader(() -> previousShader);
            RenderSystem.setShaderTexture(0, previousTexture);
            RenderSystem.setShaderColor(previousColor[0], previousColor[1], previousColor[2], previousColor[3]);
            RenderSystem.blendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
            RenderSystem.depthMask(previousDepthMask);
            if (previousBlend) RenderSystem.enableBlend();
            else RenderSystem.disableBlend();
            if (previousDepth) RenderSystem.enableDepthTest();
            else RenderSystem.disableDepthTest();
        }
    }

    void release(Minecraft minecraft) {
        if (frame == null) return;
        frame.destroyBuffers();
        frame = null;
        minecraft.getMainRenderTarget().bindWrite(true);
    }
}
