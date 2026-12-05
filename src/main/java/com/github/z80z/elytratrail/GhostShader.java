package com.github.z80z.elytratrail;

import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.logging.LogUtils;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

import java.io.IOException;

/**
 * 单色残影的着色器：与原版 entity_translucent 同一套顶点着色器（光照、雾完全一致），
 * 片元着色器把颜色换成"残影颜色 × 明暗"，alpha 原样保留——所以剑、帽层这类镂空形状不会变成实心方块。
 * 资源重载时原版会重建所有 ShaderInstance，所以每次 RegisterShadersEvent 都重新记下当前实例。
 */
@Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class GhostShader {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation LOCATION =
            ResourceLocation.fromNamespaceAndPath(GeneratedMod.MOD_ID, "rendertype_z80z_ghost");

    private static ShaderInstance instance;
    private static Uniform tint;
    private static Uniform detail;

    private GhostShader() {
    }

    @SubscribeEvent
    public static void onRegisterShaders(RegisterShadersEvent event) {
        instance = null;
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(), LOCATION, DefaultVertexFormat.NEW_ENTITY), shader -> {
                tint = shader.getUniform("GhostTint");
                detail = shader.getUniform("GhostDetail");
                if (tint == null || detail == null) {
                    LOGGER.warn("Monochrome afterimage shader is missing its color uniforms; using textured afterimages");
                } else {
                    instance = shader;
                }
            });
        } catch (IOException error) {
            LOGGER.warn("Could not load the monochrome afterimage shader; using textured afterimages", error);
        }
    }

    static ShaderInstance instance() {
        return instance;
    }

    /** 设置本帧的单色参数；着色器还没就绪时什么都不做，调用方会退回普通贴图渲染。 */
    static void configure(int color, boolean keepDetail) {
        if (instance == null) {
            return;
        }
        tint.set(((color >> 16) & 255) / 255.0F, ((color >> 8) & 255) / 255.0F, (color & 255) / 255.0F, 1.0F);
        detail.set(keepDetail ? 1.0F : 0.0F);
    }
}
