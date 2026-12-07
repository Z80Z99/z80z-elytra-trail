package com.github.z80z.elytratrail;

import net.minecraft.util.Mth;

/** 以裁剪后的弧长为基准，窄线和翼面使用同一套轮廓、实段和粒子规则。 */
final class TrailStyleProfile {
    /** 游戏没有抗锯齿：截面在屏幕上至少保持这个宽度，细丝、侧看的翼面和收尾才不会散成虚线。 */
    static final double MINIMUM_PIXELS = 2.5D;
    /** 其中亮芯保证的最小宽度。 */
    static final double CORE_PIXELS = 1.5D;
    private static final double EPS = 1.0E-7D;
    private static final double PULSE_HEAD = 0.31D;
    private static final double PULSE_START = 0.35D;
    private static final double STARDUST_END = 0.84D;

    private TrailStyleProfile() {
    }

    static int bands(TrailConfig.TrailStyle style, double length) {
        return style == TrailConfig.TrailStyle.ION_PULSE ? 1 + Mth.clamp((int) (length / 2.2D), 2, 7) : 1;
    }

    private static double bandStart(TrailConfig.TrailStyle style, int band, int bands) {
        if (style != TrailConfig.TrailStyle.ION_PULSE || band == 0) {
            return 0.0D;
        }
        double t = (band - 1.0D) / (bands - 1);
        return Mth.lerp(1.0D - (1.0D - t) * (1.0D - 0.36D * t), PULSE_START, 0.99D);
    }

    private static double bandEnd(TrailConfig.TrailStyle style, int band, int bands) {
        if (style == TrailConfig.TrailStyle.STARDUST) {
            return STARDUST_END;
        }
        if (style != TrailConfig.TrailStyle.ION_PULSE) {
            return 1.0D;
        }
        if (band == 0) {
            return PULSE_HEAD;
        }
        double start = bandStart(style, band, bands), next = bandStart(style, band + 1, bands);
        return Mth.lerp(0.71D, start, next);
    }

    private static float tipShape(double progress, double start, double end) {
        float t = (float) Mth.clamp((progress - start) / (end - start), 0.0D, 1.0D);
        return Mth.sin(Mth.PI * t);
    }

    static float width(TrailConfig.TrailStyle style, double progress, float momentum, boolean wing, float tip) {
        float p = (float) progress;
        if (wing) {
            // 头截面保持真实翼展，只收后续截面；不移动任何采样挂点。
            return switch (style) {
                case ION_PULSE -> (1.0F - 0.62F * smooth(0.0F, 0.27F, p)) * (0.13F + 0.87F * tip);
                case STARDUST -> 1.0F - 0.94F * smooth(0.0F, 0.26F, p);
                case MOMENTUM -> 1.0F - 0.97F * smooth(0.08F + 0.1F * momentum, 1.0F, p);
                default -> 1.0F - 0.93F * smooth(0.33F, 1.0F, p);
            };
        }
        return switch (style) {
            case ION_PULSE -> (0.45F + 0.22F * smooth(0.0F, 0.28F, p)) * (0.13F + 0.87F * tip);
            case STARDUST -> 0.29F - 0.25F * smooth(0.0F, 0.72F, p);
            case MOMENTUM -> Mth.lerp(momentum, 0.43F, 1.38F) * (0.07F + 0.93F * (1.0F - smooth(0.16F, 1.0F, p)));
            default -> Mth.lerp(smooth(0.0F, 0.38F, p), 0.24F, 1.18F) * (1.0F - 0.96F * smooth(0.42F, 1.0F, p));
        };
    }

    static float opacity(TrailConfig.TrailStyle style, double progress, float momentum, float tip) {
        float p = (float) progress;
        float tail = 1.0F - smooth(0.58F, 1.0F, p);
        return switch (style) {
            case ION_PULSE -> 0.98F * tail * smooth(0.0F, 0.38F, tip);
            case STARDUST -> 0.82F * (1.0F - smooth(0.48F, (float) STARDUST_END, p));
            case MOMENTUM -> Mth.lerp(momentum, 0.075F, 1.22F) * (1.0F - smooth(0.25F, 1.0F, p));
            default -> 0.92F * tail;
        };
    }

    static float coreWidth(TrailConfig.TrailStyle style) {
        return switch (style) {
            case ION_PULSE -> 0.52F;
            case STARDUST -> 0.10F;
            case MOMENTUM -> 0.42F;
            default -> 0.18F;
        };
    }

    static float coreLift(TrailConfig.TrailStyle style) {
        return switch (style) {
            case ION_PULSE -> 0.24F;
            case STARDUST -> 0.32F;
            case MOMENTUM -> 0.42F;
            default -> 0.55F;
        };
    }

    static int colorAt(TrailGradient gradient, int solid, int brightness, double progress) {
        return gradient == null ? solid : TrailTuning.brightened(gradient.sample(progress), brightness);
    }

    static int lighter(int rgb, float lift) {
        int r = (rgb >>> 16) & 255, g = (rgb >>> 8) & 255, b = rgb & 255;
        int max = Math.max(r, Math.max(g, b));
        // 向当前颜色的最大通道靠拢，不把低明度和黑色强行变成白光。
        return Math.round(Mth.lerp(lift, r, max)) << 16 | Math.round(Mth.lerp(lift, g, max)) << 8
                | Math.round(Mth.lerp(lift, b, max));
    }

    static float shoulderAlpha(TrailConfig.TrailStyle style) {
        return switch (style) {
            case ION_PULSE -> 0.72F;
            case STARDUST -> 0.22F;
            case MOMENTUM -> 0.48F;
            default -> 0.40F;
        };
    }

    static double particleProgress(TrailConfig.TrailStyle style, double length, double random) {
        return switch (style) {
            case ION_PULSE -> {
                int n = bands(style, length);
                int band = 1 + Math.min(n - 2, (int) (random * (n - 1)));
                double along = random * (n - 1) - (band - 1);
                yield Mth.lerp(0.2D + 0.6D * along, bandStart(style, band, n), bandEnd(style, band, n));
            }
            case STARDUST -> Mth.lerp(random, 0.62D, 0.99D);
            case MOMENTUM -> Mth.lerp(random, 0.02D, 0.36D);
            default -> Mth.lerp(random, 0.20D, 0.59D);
        };
    }

    private static float smooth(float start, float end, float value) {
        float t = Mth.clamp((value - start) / (end - start), 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }

    /** 按几何段、实段边界和色标切分；空隙从不交给顶点缓冲区。 */
    static final class Slices {
        private TrailConfig.TrailStyle style;
        private TrailGradient gradient;
        private double cursor, target, activeStart, activeEnd;
        private int band, count;
        double from, to;

        void begin(TrailConfig.TrailStyle style, TrailGradient gradient, double length, double fromArc, double toArc) {
            this.style = style;
            this.gradient = gradient;
            cursor = fromArc / length;
            target = toArc / length;
            band = 0;
            count = bands(style, length);
        }

        boolean next() {
            while (band < count && cursor + EPS < target) {
                activeStart = bandStart(style, band, count);
                activeEnd = bandEnd(style, band, count);
                from = Math.max(cursor, activeStart);
                double end = Math.min(target, activeEnd);
                if (from + EPS >= end) {
                    band++;
                    continue;
                }
                // 即使只剩几个采样点，也在宽度/透明度变化处保留足够的截面。
                to = Math.min(end, (Math.floor((from + EPS) * 16.0D) + 1.0D) / 16.0D);
                if (style == TrailConfig.TrailStyle.ION_PULSE && band > 0) {
                    double middle = (activeStart + activeEnd) * 0.5D;
                    if (middle > from + EPS) {
                        to = Math.min(to, middle);
                    }
                }
                if (gradient != null) {
                    for (int i = 1; i < gradient.stops().size() - 1; i++) {
                        double stop = gradient.stops().get(i).position() / 100.0D;
                        if (stop > from + EPS) {
                            to = Math.min(to, stop);
                            break;
                        }
                    }
                }
                cursor = to;
                return true;
            }
            return false;
        }

        float tip(double p) {
            return style == TrailConfig.TrailStyle.ION_PULSE && band > 0 ? tipShape(p, activeStart, activeEnd) : 1.0F;
        }
    }
}
