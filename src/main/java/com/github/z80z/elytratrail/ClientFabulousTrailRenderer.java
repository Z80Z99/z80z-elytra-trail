package com.github.z80z.elytratrail;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.slf4j.Logger;

import java.io.IOException;

/** 极佳画质下独立记录拖尾颜色与深度，在原版透明合成后补入，不占用云或降水的缓冲。 */
@Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientFabulousTrailRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static ShaderInstance compositeShader;
    private static BufferBuilder builder;
    private static TextureTarget layer;
    private static VertexBuffer geometry;
    private static boolean captured;

    private ClientFabulousTrailRenderer() {
    }

    static boolean available(LevelRenderer renderer, RenderTarget main) {
        return compositeShader != null && TrailLayerShader.instance() != null && Minecraft.useShaderTransparency()
                && main.useDepth && main.getDepthTextureId() > 0 && main.width == main.viewWidth && main.height == main.viewHeight
                && matches(renderer.getWeatherTarget(), main) && matches(renderer.getCloudsTarget(), main)
                && matches(renderer.getTranslucentTarget(), main) && matches(renderer.getItemEntityTarget(), main)
                && matches(renderer.getParticlesTarget(), main);
    }

    private static boolean matches(RenderTarget target, RenderTarget main) {
        return target != null && target.useDepth && target.getColorTextureId() > 0 && target.getDepthTextureId() > 0
                && target.width == main.width && target.height == main.height
                && target.viewWidth == main.viewWidth && target.viewHeight == main.viewHeight;
    }

    static BufferBuilder beginBatch() {
        if (builder == null) {
            builder = new BufferBuilder(512);
        }
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        return builder;
    }

    static void capture(LevelRenderer renderer, RenderTarget main, boolean surface) {
        captured = false;
        if (surface && !builder.isCurrentBatchEmpty()) {
            builder.setQuadSorting(RenderSystem.getVertexSorting());
        }
        var batch = builder.endOrDiscardIfEmpty();
        if (batch == null) {
            return;
        }
        if (geometry == null) {
            geometry = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        boolean depthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        geometry.bind();
        try {
            geometry.upload(batch);
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthMask(true);
            if (layer == null) {
                layer = new TextureTarget(main.width, main.height, true, Minecraft.ON_OSX);
                layer.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
            } else if (layer.width != main.width || layer.height != main.height) {
                layer.resize(main.width, main.height, Minecraft.ON_OSX);
            }
            layer.clear(Minecraft.ON_OSX);
            layer.copyDepthFrom(main);
            layer.bindWrite(false);

            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            Matrix4f view = RenderSystem.getModelViewMatrix();
            Matrix4f projection = RenderSystem.getProjectionMatrix();
            ShaderInstance layerShader = TrailLayerShader.instance();

            // 先按普通拖尾混色，避免一段拖尾过早写深度、截掉另一段。再单独取最近的可见片元深度。
            RenderSystem.depthMask(false);
            geometry.drawWithShader(view, projection, layerShader);
            RenderSystem.colorMask(false, false, false, false);
            RenderSystem.depthMask(true);
            geometry.drawWithShader(view, projection, layerShader);
            captured = true;
        } finally {
            VertexBuffer.unbind();
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthMask(true);
            if (!depthTest) {
                RenderSystem.disableDepthTest();
            }
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
            renderer.getWeatherTarget().bindWrite(false);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void afterLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || layer == null) {
            return;
        }
        boolean pending = captured;
        captured = false;
        Minecraft minecraft = Minecraft.getInstance();
        RenderTarget main = minecraft.getMainRenderTarget();
        LevelRenderer renderer = event.getLevelRenderer();
        if (!Minecraft.useShaderTransparency() || renderer.getWeatherTarget() == null) {
            release();
            return;
        }
        if (!pending || !matches(layer, main) || !available(renderer, main)) {
            return;
        }

        bind("TrailColor", "TrailDepth", layer);
        bind("TranslucentColor", "TranslucentDepth", renderer.getTranslucentTarget());
        bind("ItemEntityColor", "ItemEntityDepth", renderer.getItemEntityTarget());
        bind("ParticlesColor", "ParticlesDepth", renderer.getParticlesTarget());
        bind("WeatherColor", "WeatherDepth", renderer.getWeatherTarget());
        bind("CloudsColor", "CloudsDepth", renderer.getCloudsTarget());
        main.bindWrite(true);
        boolean depthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE);
        try {
            compositeShader.apply();
            builder.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION);
            builder.vertex(-1.0D, -1.0D, 0.0D).endVertex();
            builder.vertex(3.0D, -1.0D, 0.0D).endVertex();
            builder.vertex(-1.0D, 3.0D, 0.0D).endVertex();
            BufferUploader.draw(builder.end());
        } finally {
            compositeShader.clear();
            if (depthTest) {
                RenderSystem.enableDepthTest();
            }
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
        }
    }

    private static void bind(String color, String depth, RenderTarget target) {
        compositeShader.setSampler(color, target.getColorTextureId());
        compositeShader.setSampler(depth, target.getDepthTextureId());
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        if (RenderSystem.isOnRenderThread()) {
            release();
        } else {
            RenderSystem.recordRenderCall(ClientFabulousTrailRenderer::release);
        }
    }

    private static void release() {
        captured = false;
        if (geometry != null) {
            geometry.close();
            geometry = null;
        }
        if (layer != null) {
            layer.destroyBuffers();
            layer = null;
            Minecraft.getInstance().getMainRenderTarget().bindWrite(false);
        }
    }

    @Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class ShaderRegistration {
        private ShaderRegistration() {
        }

        @SubscribeEvent
        public static void onRegisterShaders(RegisterShadersEvent event) {
            compositeShader = null;
            try {
                var compositeId = ResourceLocation.fromNamespaceAndPath(GeneratedMod.MOD_ID, "fabulous_trail_composite");
                event.registerShader(new ShaderInstance(event.getResourceProvider(), compositeId, DefaultVertexFormat.POSITION),
                        shader -> compositeShader = shader);
            } catch (IOException error) {
                LOGGER.warn("Could not load the Fabulous trail compositor; using the standard trail pass", error);
            }
        }
    }
}
