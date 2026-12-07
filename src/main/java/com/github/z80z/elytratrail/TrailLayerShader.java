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

/** 全翼面逐像素淡出和极佳画质离屏绘制共用的预乘透明度着色器。 */
@Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class TrailLayerShader {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation LOCATION = ResourceLocation.fromNamespaceAndPath(GeneratedMod.MOD_ID, "trail_layer");
    private static ShaderInstance instance;
    private static Uniform additive;
    private static Uniform nearFadeRadius;

    private TrailLayerShader() {
    }

    @SubscribeEvent
    public static void onRegisterShaders(RegisterShadersEvent event) {
        instance = null;
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(), LOCATION, DefaultVertexFormat.POSITION_COLOR), shader -> {
                additive = shader.getUniform("Additive");
                nearFadeRadius = shader.getUniform("NearFadeRadius");
                if (additive != null && nearFadeRadius != null) {
                    instance = shader;
                } else {
                    LOGGER.warn("Trail layer shader is missing required uniforms; using the standard trail pass");
                }
            });
        } catch (IOException error) {
            LOGGER.warn("Could not load the trail layer shader; using the standard trail pass", error);
        }
    }

    static ShaderInstance instance() {
        return instance;
    }

    static void configure(boolean additiveMode, boolean pixelFade) {
        additive.set(additiveMode ? 1 : 0);
        nearFadeRadius.set(pixelFade ? (float) ClientTrailRenderer.NEAR_CULL : 0.0F);
    }
}
