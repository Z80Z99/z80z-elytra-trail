package com.github.z80z.elytratrail;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Deque;

/** 四条相邻色带在同一几何批次内组成亮芯和渐暗边缘。 */
@Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientTrailRenderer {
    /** 距镜头不足这个距离时完全透明，两倍处恢复。只用于避免贴脸闪烁，范围要小，拖尾才能贴着玩家开始。 */
    static final double NEAR_CULL = 0.5D;
    private static final int SUBDIVISIONS = 2;
    private static final int MAX_POINTS = (TrailTuning.MAX_SAMPLES - 1) * SUBDIVISIONS + 1;
    private static final double[] SPLINE = new double[MAX_POINTS * 3];
    private static final double[] SIDE = new double[MAX_POINTS * 3];
    private static final double[] ARC = new double[MAX_POINTS];
    private static final Section START = new Section(), END = new Section();
    private static final TrailStyleProfile.Slices SLICES = new TrailStyleProfile.Slices();
    /** 云后阶段的全局视图矩阵已包含镜头旋转；顶点只需保持镜头相对坐标。 */
    private static final Matrix4f CAMERA_RELATIVE = new Matrix4f();

    private static final RenderType RIBBON_TYPE = trailType("trail_ribbon", false, false);
    private static final RenderType WING_TYPE = trailType("trail_wing_span", true, false);
    private static final RenderType WING_FADE_TYPE = trailType("trail_wing_fade", true, true);

    private static RenderType trailType(String name, boolean surface, boolean pixelFade) {
        return RenderType.create(GeneratedMod.MOD_ID + ":" + name,
                DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 512, false, surface,
                RenderType.CompositeState.builder()
                        .setShaderState(new RenderStateShard.ShaderStateShard(
                                pixelFade ? TrailLayerShader::instance : GameRenderer::getPositionColorShader))
                        .setTransparencyState(new RenderStateShard.TransparencyStateShard(
                                surface ? "trail_translucent" : "trail_additive",
                                () -> {
                                    RenderSystem.enableBlend();
                                    if (pixelFade) {
                                        RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
                                    } else if (surface) {
                                        // 宽面保留天空底色；加色在多段重叠时容易堆成泛白的块。
                                        RenderSystem.defaultBlendFunc();
                                    } else {
                                        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
                                    }
                                },
                                () -> {
                                    RenderSystem.disableBlend();
                                    RenderSystem.defaultBlendFunc();
                                }))
                        .setCullState(new RenderStateShard.CullStateShard(false))
                        .setWriteMaskState(new RenderStateShard.WriteMaskStateShard(true, false))
                        .createCompositeState(false));
    }

    private ClientTrailRenderer() {
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        RenderLevelStageEvent.Stage stage = event.getStage();
        if (stage != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS && stage != RenderLevelStageEvent.Stage.AFTER_WEATHER) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null || ClientTrailManager.trails().isEmpty()) {
            return;
        }
        var renderer = event.getLevelRenderer();
        var main = minecraft.getMainRenderTarget();
        boolean fabulous = renderer.getWeatherTarget() != null;
        boolean layered = fabulous && ClientFabulousTrailRenderer.available(renderer, main);
        // 极佳合成所需的着色器或缓冲不齐时，退回旧绘制时机，不把拖尾画进降水层。
        boolean afterClouds = !fabulous || layered;
        if (stage != (afterClouds ? RenderLevelStageEvent.Stage.AFTER_WEATHER : RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS)) {
            return;
        }

        TrailConfig.TrailShape shape = TrailConfig.TRAIL_SHAPE.get();
        boolean wingSpan = shape == TrailConfig.TrailShape.WING_SPAN;
        boolean pixelFade = wingSpan && afterClouds && TrailLayerShader.instance() != null;
        TrailConfig.TrailStyle style = TrailConfig.TRAIL_STYLE.get().visualStyle();
        int length = TrailConfig.TRAIL_LENGTH.get();
        float opacity = TrailConfig.TRAIL_OPACITY.get() / 100.0F;
        int brightness = TrailConfig.TRAIL_BRIGHTNESS.get();
        if (opacity <= 0.0F || brightness == 0) {
            return;
        }
        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        float partialTick = event.getPartialTick();
        long now = ClientTrailManager.clock();
        Quaternionf rotation = camera.rotation();
        float qx = rotation.x(), qy = rotation.y(), qz = rotation.z(), qw = rotation.w();
        float rx = 1.0F - 2.0F * (qy * qy + qz * qz);
        float ry = 2.0F * (qx * qy + qz * qw);
        float rz = 2.0F * (qx * qz - qy * qw);
        Matrix4f matrix = afterClouds ? CAMERA_RELATIVE : event.getPoseStack().last().pose();
        // 一像素在镜头前单位距离上的世界长度：取自本帧实际使用的投影矩阵，自动包含视场角和窗口比例。
        float projection = event.getProjectionMatrix().m11();
        double pixel = projection > 0.0F ? 2.0D / (projection * minecraft.getWindow().getHeight()) : 0.0D;
        Vector3f look = camera.getLookVector();
        Vec3 forward = new Vec3(look.x(), look.y(), look.z());
        RenderType type = pixelFade ? WING_FADE_TYPE : wingSpan ? WING_TYPE : RIBBON_TYPE;
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        VertexConsumer consumer = layered ? ClientFabulousTrailRenderer.beginBatch() : buffers.getBuffer(type);
        for (ClientTrailManager.TrailState state : ClientTrailManager.trails()) {
            boolean empty = wingSpan ? state.leftWingSpan.isEmpty() && state.rightWingSpan.isEmpty() : state.paths.isEmpty();
            if (state.shape != shape || empty
                    || !(level.getEntity(state.entityId) instanceof AbstractClientPlayer player)
                    || player != state.anchorPlayer || player.position().distanceToSqr(cameraPos) > 64.0D * 64.0D
                    || wingSpan && !ClientTrailAnchors.hasVanillaElytra(player)) {
                continue;
            }
            float fade = state.fade(now, partialTick) * opacity;
            TrailGradient gradient = ClientTrailPaletteSync.renderGradient(player);
            int tint = player == minecraft.player ? ClientTrailPaletteSync.renderColor(state.color) : state.color;
            int color = TrailTuning.brightened(tint, brightness);
            if (fade <= 0.0F || (gradient == null ? color == 0 : !gradient.emitsLight())) {
                continue;
            }
            boolean live = state.sampling && player.isFallFlying();
            var anchors = live ? ClientTrailAnchors.forFrame(event, player, state.wingPose, shape) : null;
            float momentum = Mth.lerp(partialTick, state.previousMomentum, state.momentum);
            if (wingSpan) {
                ClientWingTrailRenderer.draw(consumer, matrix, cameraPos, forward, pixel, state, anchors, style, gradient, color,
                        brightness, fade, momentum, length, pixelFade);
                continue;
            }
            for (var entry : state.paths.entrySet()) {
                TrailAnchor anchor = entry.getKey();
                if (anchor.onWing() && !ClientTrailAnchors.hasVanillaElytra(player)) {
                    continue;
                }
                Vec3 head = anchors == null ? null : anchors.at(anchor);
                if (live && head == null) {
                    continue;
                }
                ribbon(consumer, matrix, rx, ry, rz, entry.getValue(), head, cameraPos, forward, pixel,
                        anchor.halfWidth, style, gradient, color, brightness, fade, momentum, length);
            }
        }
        if (layered || pixelFade) {
            TrailLayerShader.configure(!wingSpan, pixelFade);
        }
        if (layered) {
            ClientFabulousTrailRenderer.capture(renderer, main, wingSpan);
        } else {
            buffers.endBatch(type);
            if (afterClouds) {
                // 批次结束会重开深度写入；恢复普通画质天气阶段在世界边界绘制前的状态。
                RenderSystem.depthMask(false);
            }
        }
    }

    private static void ribbon(VertexConsumer consumer, Matrix4f matrix, float rx, float ry, float rz,
                               Deque<ClientTrailManager.TrailPoint> history, Vec3 head, Vec3 camera, Vec3 forward,
                               double pixel, float halfWidth, TrailConfig.TrailStyle style, TrailGradient gradient, int color,
                               int brightness, float fade, float momentum, int lengthPercent) {
        if (history.size() < 2) {
            return;
        }
        boolean shortTrail = style == TrailConfig.TrailStyle.MOMENTUM;
        int ageLimit = shortTrail ? TrailTuning.momentumTicks(lengthPercent) : Integer.MAX_VALUE;
        int controlCount = writeControls(history, head, camera, TrailTuning.sampleCount(lengthPercent), ageLimit);
        if (controlCount < 2) {
            return;
        }
        int count = subdivide(controlCount);
        count = measureArc(count, shortTrail ? TrailTuning.momentumArcLimit(momentum, lengthPercent) : Double.POSITIVE_INFINITY);
        double length = ARC[count - 1];
        if (length < 0.005D) {
            return;
        }
        calculateSides(count, rx, ry, rz);

        float lift = TrailStyleProfile.coreLift(style);
        float shoulder = TrailStyleProfile.shoulderAlpha(style);
        for (int i = 0; i + 1 < count; i++) {
            double arc = ARC[i], span = ARC[i + 1] - arc;
            if (span < 1.0E-6D) {
                continue;
            }
            SLICES.begin(style, gradient, length, arc, ARC[i + 1]);
            while (SLICES.next()) {
                section(START, i, (SLICES.from * length - arc) / span, SLICES.from, SLICES.tip(SLICES.from),
                        halfWidth, style, gradient, color, brightness, fade, momentum, forward, pixel);
                section(END, i, (SLICES.to * length - arc) / span, SLICES.to, SLICES.tip(SLICES.to),
                        halfWidth, style, gradient, color, brightness, fade, momentum, forward, pixel);
                // 两侧截面的亮芯比例各自补足，四条相邻色带共用顶点，不叠画。
                float coreA = START.core, coreB = END.core;
                if ((START.alpha > 0.0F || END.alpha > 0.0F) && !passesThroughCamera(START, END)) {
                    band(consumer, matrix, -1.0F, -1.0F, -coreA, -coreB, 0.0F, lift * 0.25F, 0.0F, shoulder);
                    band(consumer, matrix, -coreA, -coreB, 0.0F, 0.0F, lift * 0.25F, lift, shoulder, 0.96F);
                    band(consumer, matrix, 0.0F, 0.0F, coreA, coreB, lift, lift * 0.25F, 0.96F, shoulder);
                    band(consumer, matrix, coreA, coreB, 1.0F, 1.0F, lift * 0.25F, 0.0F, shoulder, 0.0F);
                }
            }
        }
    }

    private static int writeControls(Deque<ClientTrailManager.TrailPoint> history, Vec3 head, Vec3 camera,
                                     int sampleLimit, int ageLimit) {
        int count = 0;
        long newestTick = history.getFirst().tick();
        for (ClientTrailManager.TrailPoint point : history) {
            if (count >= sampleLimit || newestTick - point.tick() > ageLimit) {
                break;
            }
            Vec3 p = count == 0 && head != null ? head : point.position();
            int start = count++ * SUBDIVISIONS * 3;
            SPLINE[start] = p.x - camera.x;
            SPLINE[start + 1] = p.y - camera.y;
            SPLINE[start + 2] = p.z - camera.z;
        }
        return count;
    }

    private static int subdivide(int controls) {
        int stride = SUBDIVISIONS * 3;
        for (int i = 0; i + 1 < controls; i++) {
            int p0 = Math.max(0, i - 1) * stride;
            int p1 = i * stride;
            int p2 = p1 + stride;
            int p3 = Math.min(controls - 1, i + 2) * stride;
            for (int axis = 0; axis < 3; axis++) {
                // Catmull–Rom 在两点正中的权重：-1/16、9/16、9/16、-1/16。
                SPLINE[p1 + 3 + axis] = (9.0D * (SPLINE[p1 + axis] + SPLINE[p2 + axis])
                        - SPLINE[p0 + axis] - SPLINE[p3 + axis]) / 16.0D;
            }
        }
        return (controls - 1) * SUBDIVISIONS + 1;
    }

    private static int measureArc(int count, double limit) {
        ARC[0] = 0.0D;
        for (int i = 1; i < count; i++) {
            int p = i * 3;
            double dx = SPLINE[p] - SPLINE[p - 3], dy = SPLINE[p + 1] - SPLINE[p - 2], dz = SPLINE[p + 2] - SPLINE[p - 1];
            double step = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double previous = ARC[i - 1];
            if (previous + step > limit) {
                double t = (limit - previous) / step;
                SPLINE[p] = SPLINE[p - 3] + t * dx;
                SPLINE[p + 1] = SPLINE[p - 2] + t * dy;
                SPLINE[p + 2] = SPLINE[p - 1] + t * dz;
                ARC[i] = limit;
                return i + 1;
            }
            ARC[i] = previous + step;
        }
        return count;
    }

    private static void calculateSides(int count, double px, double py, double pz) {
        for (int i = 0; i < count; i++) {
            int p = i * 3;
            int a = Math.max(0, i - 1) * 3, b = Math.min(count - 1, i + 1) * 3;
            double tx = SPLINE[b] - SPLINE[a], ty = SPLINE[b + 1] - SPLINE[a + 1], tz = SPLINE[b + 2] - SPLINE[a + 2];
            double x = tz * SPLINE[p + 1] - ty * SPLINE[p + 2];
            double y = tx * SPLINE[p + 2] - tz * SPLINE[p];
            double z = ty * SPLINE[p] - tx * SPLINE[p + 1];
            double norm = x * x + y * y + z * z;
            if (norm > 1.0E-12D) {
                double sign = x * px + y * py + z * pz < 0.0D ? -1.0D : 1.0D;
                double inv = sign / Math.sqrt(norm);
                px = x * inv;
                py = y * inv;
                pz = z * inv;
            }
            SIDE[p] = px;
            SIDE[p + 1] = py;
            SIDE[p + 2] = pz;
        }
    }

    private static void section(Section out, int index, double t, double progress, float tip, float halfWidth,
                                TrailConfig.TrailStyle style, TrailGradient gradient, int color, int brightness,
                                float fade, float momentum, Vec3 forward, double pixel) {
        int i = index * 3;
        out.x = Mth.lerp(t, SPLINE[i], SPLINE[i + 3]);
        out.y = Mth.lerp(t, SPLINE[i + 1], SPLINE[i + 4]);
        out.z = Mth.lerp(t, SPLINE[i + 2], SPLINE[i + 5]);
        out.distance = Math.sqrt(out.x * out.x + out.y * out.y + out.z * out.z);
        out.color = TrailStyleProfile.colorAt(gradient, color, brightness, progress);
        float cameraFade = (float) Mth.clamp((out.distance - NEAR_CULL) / NEAR_CULL, 0.0D, 1.0D);
        out.alpha = out.color == 0 ? 0.0F : TrailStyleProfile.opacity(style, progress, momentum, tip) * cameraFade * fade;
        double scale = halfWidth * TrailStyleProfile.width(style, progress, momentum, false, tip);
        // 比屏幕最小宽度还细的光带和亮芯按比例补足；远处和收尾处保持连续，而不是散成亮点。
        double depth = Math.max(0.05D, out.x * forward.x + out.y * forward.y + out.z * forward.z);
        double half = Math.max(scale, TrailStyleProfile.MINIMUM_PIXELS * pixel * depth * 0.5D);
        double coreHalf = Math.max(TrailStyleProfile.coreWidth(style) * scale,
                TrailStyleProfile.CORE_PIXELS * pixel * depth * 0.5D);
        out.core = (float) Mth.clamp(coreHalf / half, 0.0D, 1.0D);
        out.sx = Mth.lerp(t, SIDE[i], SIDE[i + 3]) * half;
        out.sy = Mth.lerp(t, SIDE[i + 1], SIDE[i + 4]) * half;
        out.sz = Mth.lerp(t, SIDE[i + 2], SIDE[i + 5]) * half;
    }

    private static boolean passesThroughCamera(Section a, Section b) {
        if (a.distance < NEAR_CULL || b.distance < NEAR_CULL) {
            // 近端顶点的透明度已经归零，不在这里截出硬边。
            return false;
        }
        double dx = b.x - a.x, dy = b.y - a.y, dz = b.z - a.z;
        double t = -(a.x * dx + a.y * dy + a.z * dz) / (dx * dx + dy * dy + dz * dz);
        if (!(t > 0.0D && t < 1.0D)) {
            return false;
        }
        double x = a.x + t * dx, y = a.y + t * dy, z = a.z + t * dz;
        return x * x + y * y + z * z < NEAR_CULL * NEAR_CULL;
    }

    /** 两个截面各自的左右边界比例不同，四边形由四个独立顶点组成。 */
    private static void band(VertexConsumer consumer, Matrix4f matrix, float leftStart, float leftEnd,
                             float rightStart, float rightEnd, float leftLift, float rightLift,
                             float leftAlpha, float rightAlpha) {
        vertex(consumer, matrix, START, leftStart, leftLift, leftAlpha);
        vertex(consumer, matrix, START, rightStart, rightLift, rightAlpha);
        vertex(consumer, matrix, END, rightEnd, rightLift, rightAlpha);
        vertex(consumer, matrix, END, leftEnd, leftLift, leftAlpha);
    }

    private static void vertex(VertexConsumer consumer, Matrix4f matrix, Section s, float side, float lift, float opacity) {
        int color = lift == 0.0F ? s.color : TrailStyleProfile.lighter(s.color, lift);
        consumer.vertex(matrix, (float) (s.x + side * s.sx), (float) (s.y + side * s.sy), (float) (s.z + side * s.sz))
                .color((color >>> 16) & 255, (color >>> 8) & 255, color & 255,
                        Mth.clamp(Math.round(s.alpha * opacity * 255.0F), 0, 255)).endVertex();
    }

    private static final class Section {
        double x, y, z, sx, sy, sz, distance;
        /** 亮芯半宽占光带半宽的比例。 */
        float core;
        float alpha;
        int color;
    }
}
