package com.github.z80z.elytratrail;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** 残影和拖尾挂点共用的原版滑翔变换。 */
final class GlideModelTransforms {
    private GlideModelTransforms() {
    }

    static void rotate(PoseStack pose, float bodyYaw, float pitch, float glideTicks, float tickAge,
                       boolean autoSpin, boolean shaking, Vec3 view, Vec3 lerped) {
        rotate(pose, bodyYaw, pitch, glideTicks, tickAge, autoSpin, shaking, view, lerped, Float.NaN);
    }

    static void rotate(PoseStack pose, float bodyYaw, float pitch, float glideTicks, float tickAge,
                       boolean autoSpin, boolean shaking, Vec3 view, Vec3 lerped, float barrelRoll) {
        float yaw = bodyYaw;
        if (shaking) {
            yaw += Math.cos(tickAge * 3.25D) * Math.PI * 0.4D;
        }
        pose.mulPose(Axis.YP.rotationDegrees(180.0F - yaw));
        if (autoSpin) {
            pose.mulPose(Axis.XP.rotationDegrees(-90.0F - pitch));
            pose.mulPose(Axis.YP.rotationDegrees(tickAge * -75.0F));
        }
        float progress = Mth.clamp(glideTicks * glideTicks / 100.0F, 0.0F, 1.0F);
        if (!autoSpin) {
            pose.mulPose(Axis.XP.rotationDegrees(progress * (-90.0F - pitch)));
        }
        double lerpedSqr = lerped.horizontalDistanceSqr();
        double viewSqr = view.horizontalDistanceSqr();
        if (lerpedSqr > 0.0D && viewSqr > 0.0D) {
            if (Float.isFinite(barrelRoll)) {
                // 桶滚在滑翔俯仰之后用模型局部 Y 轴滚转，替换原版的速度对齐，不叠加镜头旋转。
                pose.mulPose(Axis.YP.rotationDegrees(barrelRoll));
            } else {
                double cosine = (lerped.x * view.x + lerped.z * view.z) / Math.sqrt(lerpedSqr * viewSqr);
                double cross = lerped.x * view.z - lerped.z * view.x;
                // 直线飞行时可能因浮点舍入得到略大于 1 的余弦，先夹取以免 acos 得到 NaN。
                pose.mulPose(Axis.YP.rotation((float) (Math.signum(cross) * Math.acos(Mth.clamp(cosine, -1.0D, 1.0D)))));
            }
        }
    }

    static void alignPlayer(PoseStack pose) {
        pose.scale(-1.0F, -1.0F, 1.0F);
        pose.scale(0.9375F, 0.9375F, 0.9375F);
        pose.translate(0.0F, -1.501F, 0.0F);
    }

    static void alignElytra(PoseStack pose) {
        pose.translate(0.0F, 0.0F, 0.125F);
    }

    static float wingOffsetY(LivingEntity player) {
        return !player.isFallFlying() && player.isCrouching() ? 3.0F : 0.0F;
    }

    /** 舒展／收拢时左右翼共用 X 转角和翼根高度，Y/Z 转角镜像。 */
    static void setWings(ModelPart left, ModelPart right, float xRot, float yRot, float zRot, float offsetY) {
        left.xRot = right.xRot = xRot;
        left.yRot = yRot;
        right.yRot = -yRot;
        left.zRot = zRot;
        right.zRot = -zRot;
        left.y = right.y = offsetY;
    }
}
