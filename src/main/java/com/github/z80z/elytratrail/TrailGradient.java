package com.github.z80z.elytratrail;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 视觉配置、渲染和可选同步共用的有界色标。位置 0 为贴身端，100 为尾端。 */
public record TrailGradient(List<Stop> stops) {
    public static final int MIN_STOPS = 2;
    public static final int MAX_STOPS = 5;
    public static final String DEFAULT_CONFIG = "000:#66CCFF,100:#66CCFF";

    public TrailGradient {
        stops = List.copyOf(stops);
        if (stops.size() < MIN_STOPS || stops.size() > MAX_STOPS || stops.get(0).position() != 0
                || stops.get(stops.size() - 1).position() != 100) {
            throw new IllegalArgumentException("A trail gradient needs 2–5 stops, including both endpoints");
        }
        int previous = -1;
        for (Stop stop : stops) {
            if (stop.position() <= previous) {
                throw new IllegalArgumentException("Trail gradient stops must be strictly increasing");
            }
            previous = stop.position();
        }
    }

    public record Stop(int position, int rgb) {
        public Stop {
            if (position < 0 || position > 100 || rgb < 0 || rgb > 0xFFFFFF) {
                throw new IllegalArgumentException("Invalid trail gradient stop");
            }
        }
    }

    public static TrailGradient parse(String text) {
        if (text == null || text.length() < 23 || text.length() > 59) {
            throw new IllegalArgumentException("Invalid trail gradient length");
        }
        String[] parts = text.split(",", -1);
        if (parts.length < MIN_STOPS || parts.length > MAX_STOPS) {
            throw new IllegalArgumentException("Invalid trail gradient stop count");
        }
        List<Stop> result = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (part.length() != 11 || part.charAt(3) != ':' || part.charAt(4) != '#') {
                throw new IllegalArgumentException("Invalid trail gradient encoding");
            }
            int position = 0;
            for (int i = 0; i < 3; i++) {
                int digit = part.charAt(i) - '0';
                if (digit < 0 || digit > 9) {
                    throw new IllegalArgumentException("Invalid trail gradient position");
                }
                position = position * 10 + digit;
            }
            int color = 0;
            for (int i = 5; i < 11; i++) {
                char ch = part.charAt(i);
                int digit = ch <= 127 ? Character.digit(ch, 16) : -1;
                if (digit < 0) {
                    throw new IllegalArgumentException("Invalid trail gradient RGB");
                }
                color = color << 4 | digit;
            }
            result.add(new Stop(position, color));
        }
        return new TrailGradient(result);
    }

    public static boolean isValidConfig(Object value) {
        if (!(value instanceof String text)) {
            return false;
        }
        try {
            parse(text);
            return true;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public String encode() {
        StringBuilder text = new StringBuilder(stops.size() * 12 - 1);
        for (Stop stop : stops) {
            if (text.length() > 0) {
                text.append(',');
            }
            text.append(String.format(Locale.ROOT, "%03d:#%06X", stop.position(), stop.rgb()));
        }
        return text.toString();
    }

    public int headColor() {
        return stops.get(0).rgb();
    }

    public boolean emitsLight() {
        for (int i = 0; i < stops.size(); i++) {
            if (stops.get(i).rgb() != 0) {
                return true;
            }
        }
        return false;
    }

    public int sample(double progress) {
        if (!(progress > 0.0D)) {
            return headColor();
        }
        if (progress >= 1.0D) {
            return stops.get(stops.size() - 1).rgb();
        }
        double position = progress * 100.0D;
        Stop a = stops.get(0);
        for (int i = 1; i < stops.size(); i++) {
            Stop b = stops.get(i);
            if (position <= b.position()) {
                double t = (position - a.position()) / (b.position() - a.position());
                return channel(a.rgb(), b.rgb(), 16, t) << 16 | channel(a.rgb(), b.rgb(), 8, t) << 8
                        | channel(a.rgb(), b.rgb(), 0, t);
            }
            a = b;
        }
        return a.rgb();
    }

    private static int channel(int a, int b, int shift, double t) {
        int start = (a >>> shift) & 255;
        int end = (b >>> shift) & 255;
        return (int) Math.round(start + (end - start) * t);
    }
}
