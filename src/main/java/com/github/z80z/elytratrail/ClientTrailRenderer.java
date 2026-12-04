package com.github.z80z.elytratrail;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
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

import java.util.Deque;
import java.util.Iterator;

/**
 * 连续拖尾丝带：走标准实体渲染管线（事件 PoseStack + MultiBufferSource + 自定义加色 RenderType），
 * 矩阵与提交全部由原版处理。丝带沿相机右向量展开（billboard，任意视角不退化），
 * 头宽亮尾细暗；距相机 1.2 格内的段剔除并淡出，避免第一人称贴脸楔形伪影。
 *
 * 热路径零分配：每帧为每条丝带构建样条与顶点时只做标量运算，复用静态缓冲，
 * 不创建 Vec3 / 集合 / 数组（渲染为单线程，静态缓冲安全）。
 */
@Mod.EventBusSubscriber(modid = GeneratedMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientTrailRenderer {

    private static final double NEAR_CULL = 1.2D;

    private static final float[] FLAME_HEAD = {1.00F, 0.82F, 0.30F};
    private static final float[] FLAME_TAIL = {0.85F, 0.18F, 0.05F};
    private static final float[] SOUL_HEAD = {0.45F, 0.95F, 0.90F};
    private static final float[] SOUL_TAIL = {0.15F, 0.30F, 0.90F};

    /** 固定色样式的颜色缓存（样式 -> RGB），避免每段每帧新建 float[]。 */
    private static final float[][] STYLE_COLORS = buildStyleColors();

    /** 样条点复用缓冲：[x0,y0,z0, x1,y1,z1, ...]，容量按最大历史长度预分配。 */
    private static final double[] SPLINE = new double[3 * ((ClientTrailManager.HISTORY_LENGTH - 1) * 2 + 1)];

    /** 加色、无背面剔除、不写深度的 QUADS 渲染类型。 */
    private static final RenderType RIBBON_TYPE = RenderType.create(
            GeneratedMod.MOD_ID + ":trail_ribbon",
            DefaultVertexFormat.POSITION_COLOR,
            VertexFormat.Mode.QUADS,
            512,
            false,
            false,
            RenderType.CompositeState.builder()
                    .setShaderState(new RenderStateShard.ShaderStateShard(GameRenderer::getPositionColorShader))
                    .setTransparencyState(new RenderStateShard.TransparencyStateShard(
                            "trail_additive",
                            () -> {
                                RenderSystem.enableBlend();
                                RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
                            },
                            () -> {
                                RenderSystem.disableBlend();
                                RenderSystem.defaultBlendFunc();
                            }))
                    .setCullState(new RenderStateShard.CullStateShard(false))
                    .setWriteMaskState(new RenderStateShard.WriteMaskStateShard(true, false))
                    .createCompositeState(false));

    private ClientTrailRenderer() {
    }

    private static float[][] buildStyleColors() {
        TrailConfig.TrailStyle[] styles = TrailConfig.TrailStyle.values();
        float[][] table = new float[styles.length][];
        for (TrailConfig.TrailStyle style : styles) {
            table[style.ordinal()] = switch (style) {
                case END_ROD -> new float[]{1.00F, 0.95F, 0.78F};
                case ENCHANT -> new float[]{0.62F, 0.30F, 0.95F};
                case SPARK -> new float[]{0.70F, 0.90F, 1.00F};
                case CHERRY -> new float[]{1.00F, 0.66F, 0.82F};
                default -> null;
            };
        }
        return table;
    }

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null || ClientTrailManager.trails().isEmpty()) {
            return;
        }

        TrailConfig.TrailShape shape = TrailConfig.TRAIL_SHAPE.get();
        TrailConfig.TrailStyle style = TrailConfig.TRAIL_STYLE.get();
        boolean streamer = shape == TrailConfig.TrailShape.STREAMER || shape == TrailConfig.TrailShape.BOTH;
        boolean wingTips = shape == TrailConfig.TrailShape.WING_TIPS || shape == TrailConfig.TrailShape.BOTH;
        if (!streamer && !wingTips) {
            return;
        }

        Camera camera = event.getCamera();
        Vec3 camPos = camera.getPosition();
        float partialTick = event.getPartialTick();
        long now = level.getGameTime();

        // 相机右向量（世界空间，已归一化）：丝带沿它展开，恒垂直视线。
        Quaternionf rotation = camera.rotation();
        float qx = rotation.x(), qy = rotation.y(), qz = rotation.z(), qw = rotation.w();
        float rx = 1.0F - 2.0F * (qy * qy + qz * qz);
        float ry = 2.0F * (qx * qy + qz * qw);
        float rz = 2.0F * (qx * qz - qy * qw);

        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(-camPos.x, -camPos.y, -camPos.z);
        Matrix4f matrix = pose.last().pose();

        double camX = camPos.x, camY = camPos.y, camZ = camPos.z;
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        VertexConsumer consumer = buffers.getBuffer(RIBBON_TYPE);
        for (ClientTrailManager.TrailState state : ClientTrailManager.trails()) {
            if (!state.active) {
                continue;
            }
            net.minecraft.world.entity.Entity entity = level.getEntity(state.entityId);
            if (entity == null) {
                continue;
            }
            // 距离剔除：远处丝带只有几像素，不值得付出全量构建成本。
            double dx = entity.getX() - camX, dy = entity.getY() - camY, dz = entity.getZ() - camZ;
            if (dx * dx + dy * dy + dz * dz > 64.0D * 64.0D) {
                continue;
            }
            Vec3 headPos = entity.getPosition(partialTick);
            if (streamer) {
                ribbon(consumer, matrix, rx, ry, rz, state.center,
                        headPos.x, headPos.y + 0.1D, headPos.z, camX, camY, camZ,
                        0.16D, 1.25D, style, state.color, now, 2);
            }
            if (wingTips) {
                // 与 ClientTrailManager.updateAnchors 相同的水平右向向量
                Vec3 movement = entity.getDeltaMovement();
                double hx = movement.x, hz = movement.z;
                double hl = Math.sqrt(hx * hx + hz * hz);
                double wx, wz;
                if (hl * hl > 1.0E-5D) {
                    wx = -hz / hl;
                    wz = hx / hl;
                } else {
                    double yaw = Math.toRadians(entity.getYRot());
                    wx = Math.cos(yaw);
                    wz = Math.sin(yaw);
                }
                double chestY = headPos.y + 0.78D;
                ribbon(consumer, matrix, rx, ry, rz, state.left,
                        headPos.x + wx * 0.86D, chestY, headPos.z + wz * 0.86D, camX, camY, camZ,
                        0.09D, 0.90D, style, state.color, now, 2);
                ribbon(consumer, matrix, rx, ry, rz, state.right,
                        headPos.x - wx * 0.86D, chestY, headPos.z - wz * 0.86D, camX, camY, camZ,
                        0.09D, 0.90D, style, state.color, now, 2);
            }
        }
        pose.popPose();
        buffers.endBatch(RIBBON_TYPE);
    }

    /**
     * 沿轨迹样条生成 billboard 丝带；history 头部是最新点（贴身），尾部最旧。
     * (headX, headY, headZ) 为实体的插值位置：每帧覆盖头部 tick 采样点，使丝带头帧级平滑。
     * 顶点为世界绝对坐标，变换由 matrix 完成。
     */
    private static void ribbon(VertexConsumer consumer, Matrix4f matrix,
                               float rightX, float rightY, float rightZ, Deque<Vec3> history,
                               double headX, double headY, double headZ,
                               double camX, double camY, double camZ,
                               double halfWidth, double intensity,
                               TrailConfig.TrailStyle style, int color, long now, int subdivisions) {
        int count = history.size();
        if (count < 3) {
            return;
        }
        int total = (count - 1) * subdivisions + 1;

        // 1) 历史点写入复用缓冲（尾部最旧 -> 头部最新），头部用插值位置覆盖。
        //    samples[i] 落在 SPLINE[i*SUB .. ]：先按 stride=3*subdivisions 落点，再插值填充。
        int stride = 3 * subdivisions;
        int index = 0;
        Iterator<Vec3> iterator = history.descendingIterator();
        while (iterator.hasNext()) {
            Vec3 p = iterator.next();
            int base = index * stride;
            SPLINE[base] = p.x;
            SPLINE[base + 1] = p.y;
            SPLINE[base + 2] = p.z;
            index++;
        }
        int headBase = (count - 1) * stride;
        SPLINE[headBase] = headX;
        SPLINE[headBase + 1] = headY;
        SPLINE[headBase + 2] = headZ;

        // 2) Catmull-Rom 插值填充各控制点之间的细分点
        for (int i = 0; i < count - 1; i++) {
            int i0 = Math.max(0, i - 1) * stride;
            int i1 = i * stride;
            int i2 = (i + 1) * stride;
            int i3 = Math.min(count - 1, i + 2) * stride;
            double p0x = SPLINE[i0], p0y = SPLINE[i0 + 1], p0z = SPLINE[i0 + 2];
            double p1x = SPLINE[i1], p1y = SPLINE[i1 + 1], p1z = SPLINE[i1 + 2];
            double p2x = SPLINE[i2], p2y = SPLINE[i2 + 1], p2z = SPLINE[i2 + 2];
            double p3x = SPLINE[i3], p3y = SPLINE[i3 + 1], p3z = SPLINE[i3 + 2];
            for (int s = 1; s < subdivisions; s++) {
                double t = s / (double) subdivisions;
                double t2 = t * t;
                double t3 = t2 * t;
                int out = i1 + s * 3;
                SPLINE[out] = 0.5D * ((2.0D * p1x) + (-p0x + p2x) * t
                        + (2.0D * p0x - 5.0D * p1x + 4.0D * p2x - p3x) * t2
                        + (-p0x + 3.0D * p1x - 3.0D * p2x + p3x) * t3);
                SPLINE[out + 1] = 0.5D * ((2.0D * p1y) + (-p0y + p2y) * t
                        + (2.0D * p0y - 5.0D * p1y + 4.0D * p2y - p3y) * t2
                        + (-p0y + 3.0D * p1y - 3.0D * p2y + p3y) * t3);
                SPLINE[out + 2] = 0.5D * ((2.0D * p1z) + (-p0z + p2z) * t
                        + (2.0D * p0z - 5.0D * p1z + 4.0D * p2z - p3z) * t2
                        + (-p0z + 3.0D * p1z - 3.0D * p2z + p3z) * t3);
            }
        }

        // 3) 沿样条生成四边形条带
        float[] fixed = STYLE_COLORS[style.ordinal()];
        float dustR = 0F, dustG = 0F, dustB = 0F;
        if (style == TrailConfig.TrailStyle.DUST) {
            dustR = ((color >> 16) & 255) / 255.0F;
            dustG = ((color >> 8) & 255) / 255.0F;
            dustB = (color & 255) / 255.0F;
        }
        double invTotal = 1.0D / (total - 1);

        // 前一段的终点作为当前段起点，逐段推进（样条点紧密相邻）
        double ax = SPLINE[0], ay = SPLINE[1], az = SPLINE[2];
        for (int i = 0; i + 1 < total; i++) {
            int segB = (i + 1) * 3;
            double bx = SPLINE[segB], by = SPLINE[segB + 1], bz = SPLINE[segB + 2];
            double ddx = bx - ax, ddy = by - ay, ddz = bz - az;
            if (ddx * ddx + ddy * ddy + ddz * ddz < 1.0E-12D) {
                ax = bx; ay = by; az = bz;
                continue;
            }
            double dax = ax - camX, day = ay - camY, daz = az - camZ;
            double dbx = bx - camX, dby = by - camY, dbz = bz - camZ;
            double distA = Math.sqrt(dax * dax + day * day + daz * daz);
            double distB = Math.sqrt(dbx * dbx + dby * dby + dbz * dbz);
            if (Math.max(distA, distB) < NEAR_CULL) {
                ax = bx; ay = by; az = bz;
                continue;
            }

            // progress 越小越贴近玩家头部（SPLINE[0] 是最旧的尾部点）
            double progressA = 1.0D - i * invTotal;
            double progressB = 1.0D - (i + 1) * invTotal;
            double widthA = halfWidth * (1.0D - progressA) + 0.008D;
            double widthB = halfWidth * (1.0D - progressB) + 0.008D;
            float nearFadeA = (float) Mth.clamp((distA - NEAR_CULL) / NEAR_CULL, 0.0D, 1.0D);
            float nearFadeB = (float) Mth.clamp((distB - NEAR_CULL) / NEAR_CULL, 0.0D, 1.0D);
            float brightnessA = (float) ((1.0D - progressA) * intensity) * nearFadeA;
            float brightnessB = (float) ((1.0D - progressB) * intensity) * nearFadeB;

            float rA, gA, bA, rB, gB, bB;
            if (fixed != null) {
                rA = rB = fixed[0]; gA = gB = fixed[1]; bA = bB = fixed[2];
            } else if (style == TrailConfig.TrailStyle.DUST) {
                rA = rB = dustR; gA = gB = dustG; bA = bB = dustB;
            } else {
                switch (style) {
                    case FLAME -> {
                        rA = FLAME_HEAD[0] + (FLAME_TAIL[0] - FLAME_HEAD[0]) * (float) progressA;
                        gA = FLAME_HEAD[1] + (FLAME_TAIL[1] - FLAME_HEAD[1]) * (float) progressA;
                        bA = FLAME_HEAD[2] + (FLAME_TAIL[2] - FLAME_HEAD[2]) * (float) progressA;
                        rB = FLAME_HEAD[0] + (FLAME_TAIL[0] - FLAME_HEAD[0]) * (float) progressB;
                        gB = FLAME_HEAD[1] + (FLAME_TAIL[1] - FLAME_HEAD[1]) * (float) progressB;
                        bB = FLAME_HEAD[2] + (FLAME_TAIL[2] - FLAME_HEAD[2]) * (float) progressB;
                    }
                    case SOUL_FIRE -> {
                        rA = SOUL_HEAD[0] + (SOUL_TAIL[0] - SOUL_HEAD[0]) * (float) progressA;
                        gA = SOUL_HEAD[1] + (SOUL_TAIL[1] - SOUL_HEAD[1]) * (float) progressA;
                        bA = SOUL_HEAD[2] + (SOUL_TAIL[2] - SOUL_HEAD[2]) * (float) progressA;
                        rB = SOUL_HEAD[0] + (SOUL_TAIL[0] - SOUL_HEAD[0]) * (float) progressB;
                        gB = SOUL_HEAD[1] + (SOUL_TAIL[1] - SOUL_HEAD[1]) * (float) progressB;
                        bB = SOUL_HEAD[2] + (SOUL_TAIL[2] - SOUL_HEAD[2]) * (float) progressB;
                    }
                    default -> { // RAINBOW
                        int rgbA = Mth.hsvToRgb(frac(now * 0.02F + i * 0.015F - (float) progressA * 0.25F), 0.85F, 1.0F);
                        int rgbB = Mth.hsvToRgb(frac(now * 0.02F + (i + 1) * 0.015F - (float) progressB * 0.25F), 0.85F, 1.0F);
                        rA = ((rgbA >> 16) & 255) / 255.0F; gA = ((rgbA >> 8) & 255) / 255.0F; bA = (rgbA & 255) / 255.0F;
                        rB = ((rgbB >> 16) & 255) / 255.0F; gB = ((rgbB >> 8) & 255) / 255.0F; bB = (rgbB & 255) / 255.0F;
                    }
                }
            }

            putVertex(consumer, matrix, ax + rightX * widthA, ay + rightY * widthA, az + rightZ * widthA, rA, gA, bA, brightnessA);
            putVertex(consumer, matrix, ax - rightX * widthA, ay - rightY * widthA, az - rightZ * widthA, rA, gA, bA, brightnessA);
            putVertex(consumer, matrix, bx - rightX * widthB, by - rightY * widthB, bz - rightZ * widthB, rB, gB, bB, brightnessB);
            putVertex(consumer, matrix, bx + rightX * widthB, by + rightY * widthB, bz + rightZ * widthB, rB, gB, bB, brightnessB);

            ax = bx; ay = by; az = bz;
        }
    }

    private static void putVertex(VertexConsumer consumer, Matrix4f matrix,
                                  double x, double y, double z,
                                  float r, float g, float b, float brightness) {
        consumer.vertex(matrix, (float) x, (float) y, (float) z)
                .color(byteChannel(r, brightness), byteChannel(g, brightness), byteChannel(b, brightness), 255)
                .endVertex();
    }

    private static int byteChannel(float value, float brightness) {
        return Mth.clamp((int) (value * brightness * 255.0F), 0, 255);
    }

    private static float frac(float value) {
        return value - (float) Math.floor(value);
    }
}
