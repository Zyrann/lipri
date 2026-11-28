package com.smartbuilder.config;

import java.util.Locale;

/** A colour with 8 bits per channel (what the colour settings hold). */
public record Rgba(int r, int g, int b, int a) {
    public Rgba {
        r = clamp(r);
        g = clamp(g);
        b = clamp(b);
        a = clamp(a);
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    /** {@code 0xAARRGGBB}. */
    public int argb() {
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** "#80FF20" (the alpha is not shown: the colours of SmartBuilder are opaque, the outlines make their own faint sides). */
    public String hex() {
        return String.format(Locale.ROOT, "#%02X%02X%02X", r, g, b);
    }

    public Rgba withAlpha(int alpha) {
        return new Rgba(r, g, b, alpha);
    }

    /** Parses "#RRGGBB" or "RRGGBB" (keeping {@code keepAlpha}); null when it is not six hex digits. */
    public static Rgba parseHex(String text, int keepAlpha) {
        if (text == null) return null;
        String s = text.trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() != 6) return null;
        try {
            int v = Integer.parseInt(s, 16);
            return new Rgba((v >> 16) & 255, (v >> 8) & 255, v & 255, keepAlpha);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
