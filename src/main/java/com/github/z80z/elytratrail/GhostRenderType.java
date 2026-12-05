package com.github.z80z.elytratrail;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.Util;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

import java.util.function.Function;

/**
 * 单色残影用的渲染类型：状态与原版 entityTranslucent 完全相同（半透明、不背面剔除、光照贴图），
 * 只把着色器换成 {@link GhostShader}。按贴图缓存，所以同一贴图反复取到的是同一个实例。
 */
abstract class GhostRenderType extends RenderType {

    private static final Function<ResourceLocation, RenderType> MONO = Util.memoize(texture -> create(
            "z80z_ghost_mono", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 256, true, true,
            CompositeState.builder()
                    .setShaderState(new ShaderStateShard(GhostShader::instance))
                    .setTextureState(new TextureStateShard(texture, false, false))
                    .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                    .setCullState(NO_CULL)
                    .setLightmapState(LIGHTMAP)
                    .setOverlayState(OVERLAY)
                    .createCompositeState(true)));

    private GhostRenderType() {
        super("z80z_ghost", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 256, false, false,
                () -> {
                }, () -> {
                });
    }

    static RenderType mono(ResourceLocation texture) {
        return MONO.apply(texture);
    }
}
