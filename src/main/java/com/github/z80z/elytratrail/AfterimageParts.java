package com.github.z80z.elytratrail;

import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;

import java.util.ArrayList;
import java.util.List;

/**
 * 残影部件清单的唯一权威定义。
 *
 * <p>{@link PlayerModel} 没有 root()/getAllParts() 入口——部件是散开的具名字段，
 * 且 {@code bodyParts()} 只含外套叠层、不含头/躯干/四肢。所以这里显式列出要快照的部件，
 * 快照侧与绘制侧都按 {@link #bodyParts} 的固定顺序遍历，保证 PartPose 列表一一对应。
 *
 * <p>鞘翅不在这里快照：原版 {@code ElytraLayer.elytraModel} 是私有字段且无访问器，拿不到实例。
 * 翅膀角度直接取 {@code AbstractClientPlayer.elytraRotX/Y/Z}（见 {@link AfterimageSnapshot}）。
 */
final class AfterimageParts {

    /** 鞘翅两片翅膀在烘焙根节点下的子件名。 */
    static final String RIGHT_WING = "right_wing";
    static final String LEFT_WING = "left_wing";

    private AfterimageParts() {
    }

    /** 按固定顺序取出玩家模型的身体部件（顺序即快照索引，勿调整）。 */
    static List<ModelPart> bodyParts(PlayerModel<?> model) {
        List<ModelPart> out = new ArrayList<>(12);
        out.add(model.head);
        out.add(model.hat);
        out.add(model.body);
        out.add(model.rightArm);
        out.add(model.leftArm);
        out.add(model.rightLeg);
        out.add(model.leftLeg);
        out.add(model.leftSleeve);
        out.add(model.rightSleeve);
        out.add(model.leftPants);
        out.add(model.rightPants);
        out.add(model.jacket);
        return List.copyOf(out);
    }

    /** 按顺序快照各部件姿态。 */
    static List<PartPose> capture(List<ModelPart> parts) {
        List<PartPose> out = new ArrayList<>(parts.size());
        for (ModelPart part : parts) {
            out.add(part.storePose());
        }
        return List.copyOf(out);
    }

    /** 按顺序把姿态恢复到部件上。 */
    static void restore(List<ModelPart> parts, List<PartPose> pose) {
        int n = Math.min(parts.size(), pose.size());
        for (int i = 0; i < n; i++) {
            parts.get(i).loadPose(pose.get(i));
        }
    }

    /** 可见性打包成位掩码（PartPose 不含 visible）。 */
    static int visibleMask(List<ModelPart> parts) {
        int mask = 0;
        for (int i = 0; i < parts.size(); i++) {
            if (parts.get(i).visible) {
                mask |= 1 << i;
            }
        }
        return mask;
    }

    static void applyVisible(List<ModelPart> parts, int mask) {
        for (int i = 0; i < parts.size(); i++) {
            parts.get(i).visible = (mask & (1 << i)) != 0;
        }
    }
}
