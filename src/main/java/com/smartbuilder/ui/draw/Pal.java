package com.smartbuilder.ui.draw;

import java.util.function.IntSupplier;

/**
 * The colours of the SmartBuilder interface (UI.md section 2): flat near-black surfaces and neutral greys, ONE accent colour (a module setting; the experience-bar
 * lime by default) used for the progress bar and the primary button and nothing else, and three status colours that only ever mean enough / in a chest / missing.
 * Everything is a plain ARGB int; nothing here is a gradient.
 */
public final class Pal {
    private Pal() {
    }

    // ---- surfaces
    public static final int BLACK = 0xFF000000;
    /** The inner edge of the panel (the outer edge is black, like the game's own windows). */
    public static final int EDGE = 0xFF2E2E33;
    public static final int BG = 0xFF121214, SIDE = 0xFF0B0B0C, SEL = 0xFF1A1A1E, LINE = 0xFF26262B, TRACK = 0xFF222226;
    /** The flat veil over the game while the screen is open (no blur). */
    public static final int VEIL = 0x78000000;
    /** The dim strip behind HUD text, the F3 screen's own value. */
    public static final int STRIP = 0x90505050;

    // ---- text
    public static final int TXT = 0xFFE6E6EA, DIM = 0xFF8B8B94, DIM2 = 0xFF5E5E66;

    // ---- status: only ever "enough", "in a chest", "missing"
    public static final int GOOD = 0xFF4CB782, WARN = 0xFFE0B341, BAD = 0xFFE5534B;

    // ---- controls
    public static final int BTN_LINE = 0xFF3A3A42, BTN_LINE_HOVER = 0xFF7A7A84, BTN_HOVER = 0xFF1E1E22;
    public static final int SLOT_IN = 0xFF0F0F0F, SLOT_LIGHT = 0xFF3E3E3E;

    // ---- the accent
    public static final int DEFAULT_ACCENT = 0xFF80FF20;
    private static volatile IntSupplier accentSource = () -> DEFAULT_ACCENT;

    /** Set once by the module: reads the "accent-color" setting each time it is asked (a change shows at once). */
    public static void accentFrom(IntSupplier source) {
        accentSource = source;
    }

    public static int accent() {
        return 0xFF000000 | (accentSource.getAsInt() & 0xFFFFFF);
    }

    /** The accent a little lighter (a primary button under the mouse). */
    public static int accentHover() {
        return lerp(accent(), 0xFFFFFFFF, 0.22);
    }

    /** Text on an accent fill. */
    public static final int ON_ACCENT = 0xFF0A0A0A;

    // ---- helpers
    public static int alpha(int c) {
        return c >>> 24;
    }

    public static int withAlpha(int c, int a) {
        return (Math.max(0, Math.min(255, a)) << 24) | (c & 0xFFFFFF);
    }

    public static int mulAlpha(int c, double f) {
        if (f >= 0.999) return c;
        return withAlpha(c, (int) Math.round(alpha(c) * Math.max(0, f)));
    }

    public static int lerp(int a, int b, double t) {
        if (t <= 0) return a;
        if (t >= 1) return b;
        int aa = alpha(a), ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int ba = alpha(b), br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        return ((int) Math.round(aa + (ba - aa) * t) << 24) | ((int) Math.round(ar + (br - ar) * t) << 16) | ((int) Math.round(ag + (bg - ag) * t) << 8) | (int) Math.round(ab + (bb - ab) * t);
    }
}
