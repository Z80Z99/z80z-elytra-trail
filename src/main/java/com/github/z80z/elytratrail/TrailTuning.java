package com.github.z80z.elytratrail;

import net.minecraft.util.Mth;

/** 普通拖尾与全翼面共用的视觉比例；不改变同步色或样式本身的参数。 */
final class TrailTuning {
    private static final int DEFAULT_SAMPLES = 40;
    static final int MAX_SAMPLES = DEFAULT_SAMPLES * 2;
    private static final int DEFAULT_MOMENTUM_TICKS = 10;

    private TrailTuning() {
    }

    static int sampleCount(int lengthPercent) {
        return Mth.clamp((DEFAULT_SAMPLES * lengthPercent + 50) / 100, 2, MAX_SAMPLES);
    }

    static int momentumTicks(int lengthPercent) {
        return Math.max(1, (DEFAULT_MOMENTUM_TICKS * lengthPercent + 50) / 100);
    }

    static double momentumArcLimit(float momentum, int lengthPercent) {
        return Mth.lerp(momentum, 1.9D, 9.5D) * (lengthPercent / 100.0D);
    }

    static int brightened(int rgb, int brightnessPercent) {
        float gain = brightnessPercent / 100.0F;
        int r = channel((rgb >>> 16) & 255, gain);
        int g = channel((rgb >>> 8) & 255, gain);
        int b = channel(rgb & 255, gain);
        return r << 16 | g << 8 | b;
    }

    private static int channel(int value, float gain) {
        return Mth.clamp(Math.round(value * gain), 0, 255);
    }
}
