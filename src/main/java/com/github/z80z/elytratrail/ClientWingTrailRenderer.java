package com.github.z80z.elytratrail;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;

import java.util.Deque;

/** 每一翼用成对的内外缘扫成带；宽度来自模型而不是镜头朝向。 */
final class ClientWingTrailRenderer {
    private static final double EPS = 1.0E-12D;
    private static final float SURFACE_OPACITY = 0.43F;
    private static final Section[] SECTIONS = new Section[TrailTuning.MAX_SAMPLES];
    private static final Section A = new Section(), B = new Section();
    private static final TrailStyleProfile.Slices SLICES = new TrailStyleProfile.Slices();
    private static final Vector3d[] EDGE_POINTS_A = edgePoints(), EDGE_POINTS_B = edgePoints();
    private static final Vector3d EDGE_A = new Vector3d(), EDGE_B = new Vector3d(), DIAGONAL = new Vector3d();
    private static final Vector3d NORMAL_A = new Vector3d(), NORMAL_B = new Vector3d();
    private static final Vector3d PROJECTED = new Vector3d(), EDGE = new Vector3d(), CROSS = new Vector3d();
    private static final Vector3d CENTER = new Vector3d(), VIEW = new Vector3d(), SPREAD = new Vector3d(),
            TANGENT = new Vector3d(), OFFSET = new Vector3d();
    /** 截面五个点相对中心的最小屏幕偏移，以最小宽度为单位：外缘、肩部、亮芯中心。 */
    private static final double[] MIN_OFFSET = {-0.5D, -0.3D, 0.0D, 0.3D, 0.5D};
    /** 翼面恰好侧对镜头时，内外缘的朝向沿用上一截面，避免相邻截面翻面。 */
    private static double crossSign;

    static {
        for (int i = 0; i < SECTIONS.length; i++) {
            SECTIONS[i] = new Section();
        }
    }

    private ClientWingTrailRenderer() {
    }

    static void draw(VertexConsumer consumer, Matrix4f matrix, Vec3 camera, Vec3 forward, double pixel,
                     ClientTrailManager.TrailState state, ClientTrailAnchors.Anchors live, TrailConfig.TrailStyle style,
                     TrailGradient gradient, int color, int brightness, float fade, float momentum, int length, boolean pixelFade) {
        crossSign = 0.0D;
        drawWing(consumer, matrix, camera, forward, pixel, state.leftWingSpan, live, TrailAnchor.LEFT_ROOT, TrailAnchor.LEFT_TIP,
                style, gradient, color, brightness, fade, momentum, length, pixelFade);
        crossSign = 0.0D;
        drawWing(consumer, matrix, camera, forward, pixel, state.rightWingSpan, live, TrailAnchor.RIGHT_ROOT, TrailAnchor.RIGHT_TIP,
                style, gradient, color, brightness, fade, momentum, length, pixelFade);
    }

    private static void drawWing(VertexConsumer consumer, Matrix4f matrix, Vec3 camera, Vec3 forward, double pixel,
                                 Deque<ClientTrailManager.WingSection> history, ClientTrailAnchors.Anchors live,
                                 TrailAnchor innerKey, TrailAnchor outerKey, TrailConfig.TrailStyle style,
                                 TrailGradient gradient, int color, int brightness, float fade, float momentum, int length, boolean pixelFade) {
        if (history.size() < 2) {
            return;
        }
        Vec3 inner = live == null ? null : live.at(innerKey);
        Vec3 outer = live == null ? null : live.at(outerKey);
        if (live != null && (inner == null || outer == null)) {
            return;
        }
        boolean shortTrail = style == TrailConfig.TrailStyle.MOMENTUM;
        int ageLimit = shortTrail ? TrailTuning.momentumTicks(length) : Integer.MAX_VALUE;
        double arcLimit = shortTrail ? TrailTuning.momentumArcLimit(momentum, length) : Double.POSITIVE_INFINITY;
        int count = collect(history, camera, inner, outer, TrailTuning.sampleCount(length), ageLimit, arcLimit);
        if (count < 2 || SECTIONS[count - 1].arc < 0.005D) {
            return;
        }
        double total = SECTIONS[count - 1].arc;
        float core = TrailStyleProfile.coreWidth(style);
        float lift = TrailStyleProfile.coreLift(style);
        float shoulder = TrailStyleProfile.shoulderAlpha(style);
        for (int i = 1; i < count; i++) {
            Section newer = SECTIONS[i - 1], older = SECTIONS[i];
            double span = older.arc - newer.arc;
            if (span < 1.0E-6D) {
                continue;
            }
            SLICES.begin(style, gradient, total, newer.arc, older.arc);
            while (SLICES.next()) {
                double from = SLICES.from, to = SLICES.to;
                float tipA = SLICES.tip(from), tipB = SLICES.tip(to);
                int rgbA = TrailStyleProfile.colorAt(gradient, color, brightness, from);
                int rgbB = TrailStyleProfile.colorAt(gradient, color, brightness, to);
                float a = rgbA == 0 ? 0.0F : TrailStyleProfile.opacity(style, from, momentum, tipA);
                float b = rgbB == 0 ? 0.0F : TrailStyleProfile.opacity(style, to, momentum, tipB);
                if (a <= 0.0F && b <= 0.0F) {
                    continue;
                }
                A.interpolate(newer, older, (from * total - newer.arc) / span);
                B.interpolate(newer, older, (to * total - newer.arc) / span);
                spanEdges(A, EDGE_POINTS_A, TrailStyleProfile.width(style, from, momentum, true, tipA), core);
                spanEdges(B, EDGE_POINTS_B, TrailStyleProfile.width(style, to, momentum, true, tipB), core);
                if (pixel > 0.0D) {
                    TANGENT.set(older.inner).add(older.outer).sub(newer.inner).sub(newer.outer);
                    widen(EDGE_POINTS_A, A, forward, pixel);
                    widen(EDGE_POINTS_B, B, forward, pixel);
                }
                double distanceSq = Double.POSITIVE_INFINITY;
                for (int cut = 0; cut < 4; cut++) {
                    distanceSq = Math.min(distanceSq, checkedFaceDistance(EDGE_POINTS_A[cut], EDGE_POINTS_A[cut + 1],
                            EDGE_POINTS_B[cut + 1], EDGE_POINTS_B[cut], !pixelFade));
                }
                if (!Double.isFinite(distanceSq)) {
                    continue;
                }
                // 正常由着色器按像素淡出；着色器不可用才沿用整片防闪。
                float nearFade = pixelFade ? 1.0F : cameraFade(distanceSq);
                if (nearFade <= 0.0F) {
                    continue;
                }
                float intensity = SURFACE_OPACITY * fade * nearFade;
                for (int cut = 0; cut < 4; cut++) {
                    drawEdge(consumer, matrix, EDGE_POINTS_A[cut], cut, rgbA, a * intensity, lift, shoulder);
                    drawEdge(consumer, matrix, EDGE_POINTS_A[cut + 1], cut + 1, rgbA, a * intensity, lift, shoulder);
                    drawEdge(consumer, matrix, EDGE_POINTS_B[cut + 1], cut + 1, rgbB, b * intensity, lift, shoulder);
                    drawEdge(consumer, matrix, EDGE_POINTS_B[cut], cut, rgbB, b * intensity, lift, shoulder);
                }
            }
        }
    }

    private static Vector3d[] edgePoints() {
        return new Vector3d[]{new Vector3d(), new Vector3d(), new Vector3d(), new Vector3d(), new Vector3d()};
    }

    private static void spanEdges(Section section, Vector3d[] points, float width, float core) {
        double half = width * 0.5D, inner = core * half;
        section.inner.lerp(section.outer, 0.5D - half, points[0]);
        section.inner.lerp(section.outer, 0.5D - inner, points[1]);
        section.inner.lerp(section.outer, 0.5D, points[2]);
        section.inner.lerp(section.outer, 0.5D + inner, points[3]);
        section.inner.lerp(section.outer, 0.5D + half, points[4]);
    }

    /** 截面在屏幕上比最小宽度还细时，沿「屏幕内垂直于拖尾」的方向补足；翼面侧对镜头时相当于补出厚度。 */
    private static void widen(Vector3d[] points, Section section, Vec3 forward, double pixel) {
        CENTER.set(section.inner).add(section.outer);
        if (CENTER.lengthSquared() <= EPS) {
            return;
        }
        VIEW.set(CENTER).normalize(); // 位置是镜头相对坐标：从镜头指向截面中心
        SPREAD.set(TANGENT).cross(VIEW);
        if (SPREAD.lengthSquared() <= 1.0E-10D) {
            // 视线与拖尾几乎平行，屏幕内任何方向都等价。
            SPREAD.set(0.0D, 1.0D, 0.0D).cross(VIEW);
            if (SPREAD.lengthSquared() <= 1.0E-10D) {
                SPREAD.set(1.0D, 0.0D, 0.0D).cross(VIEW);
            }
        }
        SPREAD.normalize();
        OFFSET.set(section.outer).sub(section.inner);
        double facing = OFFSET.dot(SPREAD) / Math.sqrt(OFFSET.lengthSquared());
        if (crossSign == 0.0D || Math.abs(facing) > 0.25D) {
            crossSign = facing >= 0.0D ? 1.0D : -1.0D;
        }
        CENTER.mul(0.5D);
        double minimum = TrailStyleProfile.MINIMUM_PIXELS * pixel
                * Math.max(0.05D, CENTER.dot(forward.x, forward.y, forward.z));
        for (int i = 0; i < points.length; i++) {
            double want = crossSign * MIN_OFFSET[i] * minimum;
            OFFSET.set(points[i]).sub(CENTER);
            double along = OFFSET.dot(SPREAD);
            if (Math.abs(along) < Math.abs(want)) {
                double add = want - along;
                points[i].add(SPREAD.x * add, SPREAD.y * add, SPREAD.z * add);
            }
        }
    }

    private static void drawEdge(VertexConsumer consumer, Matrix4f matrix, Vector3d point, int edge,
                                 int color, float alpha, float lift, float shoulder) {
        if (edge == 2) {
            color = TrailStyleProfile.lighter(color, lift);
        } else if (edge == 1 || edge == 3) {
            color = TrailStyleProfile.lighter(color, lift * 0.25F);
            alpha *= shoulder;
        } else {
            alpha *= 0.045F;
        }
        vertex(consumer, matrix, point, (color >>> 16) & 255, (color >>> 8) & 255, color & 255, alpha);
    }

    /** 两端始终一起推进和裁断；只用截面中点测量弧长。 */
    private static int collect(Deque<ClientTrailManager.WingSection> history, Vec3 camera,
                               Vec3 headInner, Vec3 headOuter, int sampleLimit, int ageLimit, double arcLimit) {
        long newestTick = history.getFirst().tick();
        long previousTick = newestTick;
        int count = 0;
        for (ClientTrailManager.WingSection point : history) {
            if (count >= sampleLimit || count > 0 && point.tick() != previousTick - 1
                    || newestTick - point.tick() > ageLimit) {
                break;
            }
            Vec3 inner = count == 0 && headInner != null ? headInner : point.inner();
            Vec3 outer = count == 0 && headOuter != null ? headOuter : point.outer();
            Section next = SECTIONS[count];
            next.inner.set(inner.x - camera.x, inner.y - camera.y, inner.z - camera.z);
            next.outer.set(outer.x - camera.x, outer.y - camera.y, outer.z - camera.z);
            if (!next.inner.isFinite() || !next.outer.isFinite() || next.inner.distanceSquared(next.outer) <= EPS) {
                break;
            }
            next.arc = 0.0D;
            if (count > 0) {
                Section previous = SECTIONS[count - 1];
                double dx = (next.inner.x - previous.inner.x + next.outer.x - previous.outer.x) * 0.5D;
                double dy = (next.inner.y - previous.inner.y + next.outer.y - previous.outer.y) * 0.5D;
                double dz = (next.inner.z - previous.inner.z + next.outer.z - previous.outer.z) * 0.5D;
                double step = Math.sqrt(dx * dx + dy * dy + dz * dz);
                next.arc = previous.arc + step;
                if (next.arc > arcLimit) {
                    next.interpolate(previous, next, (arcLimit - previous.arc) / step);
                    return count + 1;
                }
            }
            previousTick = point.tick();
            count++;
        }
        return count;
    }

    /** 排除折叠的面片。需要回退淡出时，测两个三角面的最近距离。 */
    private static double checkedFaceDistance(Vector3d innerNew, Vector3d outerNew, Vector3d outerOld, Vector3d innerOld,
                                              boolean measureDistance) {
        outerNew.sub(innerNew, EDGE_A);
        outerOld.sub(innerOld, EDGE_B);
        if (EDGE_A.dot(EDGE_B) <= 0.0D) {
            return Double.NaN;
        }
        outerOld.sub(innerNew, DIAGONAL);
        EDGE_A.cross(DIAGONAL, NORMAL_A);
        innerOld.sub(innerNew, EDGE_B);
        DIAGONAL.cross(EDGE_B, NORMAL_B);
        double squareA = NORMAL_A.lengthSquared(), squareB = NORMAL_B.lengthSquared();
        if (squareA <= EPS || squareB <= EPS || NORMAL_A.dot(NORMAL_B) <= 0.0D) {
            // 折到背面的两半不能再当成一个连续面片。
            return Double.NaN;
        }
        return measureDistance ? Math.min(nearestTriangleSquared(innerNew, outerNew, outerOld, NORMAL_A, squareA),
                nearestTriangleSquared(innerNew, outerOld, innerOld, NORMAL_B, squareB)) : 0.0D;
    }

    private static double nearestTriangleSquared(Vector3d a, Vector3d b, Vector3d c, Vector3d normal, double normalSquared) {
        double offset = normal.dot(a);
        normal.mul(offset / normalSquared, PROJECTED);
        if (insideEdge(a, b, normal) && insideEdge(b, c, normal) && insideEdge(c, a, normal)) {
            return offset * offset / normalSquared;
        }
        return Math.min(nearestEdgeSquared(a, b), Math.min(nearestEdgeSquared(b, c), nearestEdgeSquared(c, a)));
    }

    private static boolean insideEdge(Vector3d a, Vector3d b, Vector3d normal) {
        b.sub(a, EDGE);
        PROJECTED.sub(a, CROSS);
        return EDGE.cross(CROSS, CROSS).dot(normal) >= 0.0D;
    }

    private static double nearestEdgeSquared(Vector3d a, Vector3d b) {
        b.sub(a, EDGE);
        double squared = EDGE.lengthSquared();
        if (squared <= EPS) {
            return a.lengthSquared();
        }
        double t = Mth.clamp(-a.dot(EDGE) / squared, 0.0D, 1.0D);
        return EDGE.mul(t).add(a).lengthSquared();
    }

    private static float cameraFade(double distanceSquared) {
        double near = ClientTrailRenderer.NEAR_CULL;
        if (!Double.isFinite(distanceSquared) || distanceSquared <= near * near) {
            return 0.0F;
        }
        return (float) Mth.clamp((Math.sqrt(distanceSquared) - near) / near, 0.0D, 1.0D);
    }

    private static void vertex(VertexConsumer consumer, Matrix4f matrix, Vector3d p, int red, int green, int blue, float alpha) {
        consumer.vertex(matrix, (float) p.x, (float) p.y, (float) p.z)
                .color(red, green, blue, Mth.clamp(Math.round(alpha * 255.0F), 0, 255)).endVertex();
    }

    private static final class Section {
        final Vector3d inner = new Vector3d(), outer = new Vector3d();
        double arc;

        void interpolate(Section a, Section b, double t) {
            inner.set(Mth.lerp(t, a.inner.x, b.inner.x), Mth.lerp(t, a.inner.y, b.inner.y), Mth.lerp(t, a.inner.z, b.inner.z));
            outer.set(Mth.lerp(t, a.outer.x, b.outer.x), Mth.lerp(t, a.outer.y, b.outer.y), Mth.lerp(t, a.outer.z, b.outer.z));
            arc = Mth.lerp(t, a.arc, b.arc);
        }
    }
}
