package com.smartbuilder.ui.core;

import java.util.Locale;

/** Number and time formatting for the interface: short, friendly, never technical. No Minecraft imports: unit-tested. */
public final class Fmt {
    private Fmt() {
    }

    /** 0..1 -> "62%" (never "100%" before it is really done: 99.6% shows as 99%). */
    public static String percent(double fraction) {
        if (Double.isNaN(fraction) || fraction <= 0) return "0%";
        if (fraction >= 1) return "100%";
        return Math.min(99, (int) Math.floor(fraction * 100)) + "%";
    }

    /** 1234 -> "1,234"; 12345 -> "12.3k" when {@code compact}. */
    public static String count(int n, boolean compact) {
        if (compact && n >= 10_000) return String.format(Locale.ROOT, "%.1fk", n / 1000.0);
        return String.format(Locale.ROOT, "%,d", n);
    }

    /** The count a small badge on an icon shows: 64 -> "64", 1500 -> "1.5k", 12 000 -> "12k". */
    public static String badge(int n) {
        if (n < 1000) return Integer.toString(n);
        if (n < 10_000) return String.format(Locale.ROOT, "%.1fk", n / 1000.0);
        return (n / 1000) + "k";
    }

    /** Seconds left -> "45 s", "3 min 20 s", "1 h 05 min"; negative (unknown) -> "calculating". */
    public static String eta(double seconds) {
        if (seconds < 0 || Double.isNaN(seconds)) return "calculating";
        long s = Math.round(seconds);
        if (s < 5) return "a few seconds";
        if (s < 60) return s + " s";
        long m = s / 60;
        if (m < 60) return m + " min" + (s % 60 >= 5 && m < 10 ? " " + (s % 60) + " s" : "");
        long h = m / 60;
        return h + " h " + String.format(Locale.ROOT, "%02d", m % 60) + " min";
    }

    /** Seconds -> "1:32", "12:05", "1:02:10"; negative (not known yet) -> "--:--". The digits of a clock stay put in a column of equal-width digits. */
    public static String clock(double seconds) {
        if (seconds < 0 || Double.isNaN(seconds)) return "--:--";
        long s = Math.round(seconds);
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        if (h > 0) return h + ":" + String.format(Locale.ROOT, "%02d:%02d", m, sec);
        return m + ":" + String.format(Locale.ROOT, "%02d", sec);
    }

    /** The elapsed time of a finished build: "4 min 12 s", "1 h 03 min". */
    public static String duration(double seconds) {
        long s = Math.max(0, Math.round(seconds));
        if (s < 60) return s + " s";
        long m = s / 60;
        if (m < 60) return m + " min " + String.format(Locale.ROOT, "%02d", s % 60) + " s";
        return (m / 60) + " h " + String.format(Locale.ROOT, "%02d", m % 60) + " min";
    }

    /** "minecraft:oak_planks" or "Oak Planks" -> "Oak Planks" (used for sorting and searching by name). */
    public static String titleCase(String id) {
        String s = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
        StringBuilder b = new StringBuilder();
        for (String w : s.replace('_', ' ').split(" ")) {
            if (w.isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return b.toString();
    }

    /** Cuts a label to {@code max} characters with an ellipsis (a fallback; real layouts measure the text). */
    public static String ellipsis(String s, int max) {
        if (s.length() <= max) return s;
        return s.substring(0, Math.max(0, max - 1)).stripTrailing() + "…";
    }
}
