package com.github.z80z.elytratrail;

import net.minecraft.client.model.geom.PartPose;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 残影快照：某一刻玩家的渲染状态。不可变；生成、绘制、淘汰都在客户端主线程。
 *
 * <p>姿态以"按固定顺序的 PartPose 列表"保存，而不是持有 ModelPart 引用——快照与具体的模型实例解耦。
 * 部件顺序由 {@link AfterimageParts#bodyParts} 唯一定义，快照与绘制两侧都按它遍历，保证一一对应。
 *
 * <p>整体俯仰/滚转不直接保存：原版 {@code PlayerRenderer.setupRotations} 根据实体状态现算，
 * 这里只保存它的输入（身体朝向、俯仰角、滑翔刻数、视角与平滑速度）。
 * 所有取值均在客户端 tick 末尾取得，等价于原版以 partialTick = 1 渲染时的状态。
 */
final class AfterimageSnapshot {

    /** 玩家模型各部件的姿态，顺序与 {@link AfterimageParts#bodyParts} 一致。 */
    final List<PartPose> bodyPose;

    /** 各部件是否可见的位掩码（皮肤叠层开关），位序同上。 */
    final int visibleMask;

    final double x, y, z;

    /** 身体朝向（yBodyRot）。 */
    final float bodyYaw;

    /** 实体俯仰角，setupRotations 用它决定滑翔前倾量。 */
    final float pitch;

    final int fallFlyingTicks;
    final boolean autoSpin;
    final boolean shaking;

    /** 视线方向与平滑后的速度，决定滑翔时的侧倾。 */
    final Vec3 viewVector;
    final Vec3 lerpedVelocity;

    /**
     * 鞘翅翼角：原版逐帧平滑后的当前值（{@code AbstractClientPlayer.elytraRotX/Y/Z}，左翼值，右翼取 yRot / zRot 相反数），
     * 以及翼根的高度偏移（模型像素；仅在地面上潜行时非零）。与身体姿态一样都是"这一刻"的。
     */
    final float wingXRot, wingYRot, wingZRot, wingOffsetY;

    final boolean slim;
    final ResourceLocation skinTexture;

    /** 鞘翅贴图；未穿鞘翅时为 null。 */
    final ResourceLocation elytraTexture;

    /** 生成时的 player.tickCount，用作寿命时钟。 */
    final int bornTick;

    AfterimageSnapshot(List<PartPose> bodyPose, int visibleMask,
                       double x, double y, double z,
                       float bodyYaw, float pitch, int fallFlyingTicks, boolean autoSpin, boolean shaking,
                       Vec3 viewVector, Vec3 lerpedVelocity,
                       float wingXRot, float wingYRot, float wingZRot, float wingOffsetY,
                       boolean slim,
                       ResourceLocation skinTexture, ResourceLocation elytraTexture,
                       int bornTick) {
        this.bodyPose = bodyPose;
        this.visibleMask = visibleMask;
        this.x = x;
        this.y = y;
        this.z = z;
        this.bodyYaw = bodyYaw;
        this.pitch = pitch;
        this.fallFlyingTicks = fallFlyingTicks;
        this.autoSpin = autoSpin;
        this.shaking = shaking;
        this.viewVector = viewVector;
        this.lerpedVelocity = lerpedVelocity;
        this.wingXRot = wingXRot;
        this.wingYRot = wingYRot;
        this.wingZRot = wingZRot;
        this.wingOffsetY = wingOffsetY;
        this.slim = slim;
        this.skinTexture = skinTexture;
        this.elytraTexture = elytraTexture;
        this.bornTick = bornTick;
    }

    boolean expired(float now, int lifetimeTicks) {
        return now - bornTick >= lifetimeTicks;
    }

    /**
     * 随时间的可见度：先在几 tick 内淡入，再线性淡出到寿命终点。
     * 淡入是为了避开刚生成时与真人本体重叠的那几帧。
     */
    float alpha(float now, int lifetimeTicks, float baseAlpha, float fadeInTicks) {
        float age = now - bornTick;
        float fadeIn = Mth.clamp(age / fadeInTicks, 0.0F, 1.0F);
        return baseAlpha * fadeIn * (1.0F - age / lifetimeTicks);
    }
}
