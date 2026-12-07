package com.github.z80z.elytratrail;

import java.util.List;

/** 挂点坐标以所属原版模型部件的像素为单位。 */
enum TrailAnchor {
    BACK(Part.BODY, 0.0F, 7.0F, 2.28F, 0.16F),
    LEFT_TIP(Part.LEFT_WING, -10.6F, 20.6F, 3.02F, 0.09F),
    RIGHT_TIP(Part.RIGHT_WING, 10.6F, 20.6F, 3.02F, 0.09F),
    LEFT_ROOT(Part.LEFT_WING, -0.6F, 2.8F, 3.02F, 0.075F),
    RIGHT_ROOT(Part.RIGHT_WING, 0.6F, 2.8F, 3.02F, 0.075F),
    LEFT_MID(Part.LEFT_WING, -6.0F, 11.0F, 3.02F, 0.09F),
    RIGHT_MID(Part.RIGHT_WING, 6.0F, 11.0F, 3.02F, 0.09F),
    LEFT_WAIST(Part.BODY, 3.65F, 10.5F, 2.28F, 0.075F),
    RIGHT_WAIST(Part.BODY, -3.65F, 10.5F, 2.28F, 0.075F);

    enum Part { BODY, LEFT_WING, RIGHT_WING }

    private static final List<TrailAnchor> BACK_ONLY = List.of(BACK);
    private static final List<TrailAnchor> TIPS = List.of(LEFT_TIP, RIGHT_TIP);
    private static final List<TrailAnchor> BACK_AND_TIPS = List.of(BACK, LEFT_TIP, RIGHT_TIP);
    private static final List<TrailAnchor> ROOTS = List.of(LEFT_ROOT, RIGHT_ROOT);
    private static final List<TrailAnchor> MID = List.of(LEFT_MID, RIGHT_MID);
    private static final List<TrailAnchor> WAIST = List.of(LEFT_WAIST, RIGHT_WAIST);
    private static final List<TrailAnchor> SPAN = List.of(LEFT_ROOT, LEFT_TIP, RIGHT_ROOT, RIGHT_TIP);

    final Part part;
    final float x, y, z;
    final float halfWidth;

    TrailAnchor(Part part, float x, float y, float z, float halfWidth) {
        this.part = part;
        this.x = x / 16.0F;
        this.y = y / 16.0F;
        this.z = z / 16.0F;
        this.halfWidth = halfWidth;
    }

    boolean onWing() {
        return part != Part.BODY;
    }

    static List<TrailAnchor> forShape(TrailConfig.TrailShape shape) {
        return switch (shape) {
            case STREAMER -> BACK_ONLY;
            case WING_TIPS -> TIPS;
            case BOTH -> BACK_AND_TIPS;
            case WING_ROOTS -> ROOTS;
            case MID_WINGS -> MID;
            case WAIST_SIDES -> WAIST;
            case WING_SPAN -> SPAN;
        };
    }
}
