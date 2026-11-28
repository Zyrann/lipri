package com.smartbuilder.execute;

import com.smartbuilder.ui.core.Fmt;
import com.smartbuilder.ui.model.InfoText;
import com.smartbuilder.ui.model.Toast;
import com.smartbuilder.ui.model.UiEvents;
import net.minecraft.item.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The build's one-way line to the interface: turns what {@link BuildSession} just did (in the session's own technical words) into the plain
 * sentences of the toasts and the dashboard's event list. It only ever PUBLISHES - nothing here is read back by the build, so the interface
 * can never change what the builder does.
 */
final class UiBridge {
    private UiBridge() {
    }

    /** "MISSING_ITEM: 12 x Stone ..." -> "Missing item: 12 x Stone ...", "game menu open" -> "Game menu open" (capitalised, nothing else changed). */
    static String friendly(String why) {
        if (why == null || why.isBlank()) return "";
        String s = why.strip();
        int colon = s.indexOf(": ");
        if (colon > 2 && colon < 24 && s.substring(0, colon).matches("[A-Z_]+")) {
            String kind = s.substring(0, colon);
            String rest = s.substring(colon + 2);
            s = switch (kind) {
                case "MISSING_ITEM" -> "Missing items: " + rest;
                case "RESTOCK" -> "Restocking: " + rest;
                case "MOVE_STUCK" -> "Cannot walk there: " + rest;
                case "SERVER_REJECTED" -> "The server turned down actions: " + rest;
                case "NO_PLACEMENT" -> "No schematic loaded: " + rest;
                case "NOT_LOADED" -> "Schematic not loaded yet: " + rest;
                default -> pretty(kind) + ": " + rest;
            };
        }
        s = s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
        return s;
    }

    private static String pretty(String kind) {
        String t = kind.toLowerCase(Locale.ROOT).replace('_', ' ');
        return t.substring(0, 1).toUpperCase(Locale.ROOT) + t.substring(1);
    }

    static void started(String name, int blocks) {
        UiEvents.post(Toast.of(Toast.Kind.STARTED, name + " - " + Fmt.count(blocks, false) + " blocks"), null);
    }

    static void paused(String why) {
        // the toast has its own box: "Game menu open"; the events line is one sentence: "Paused: game menu open"
        UiEvents.post(Toast.of(Toast.Kind.PAUSED, friendly(why)), "Paused: " + InfoText.lowerFirst(friendly(why)));
    }

    static void resumed() {
        UiEvents.post(Toast.Kind.RESUMED, "Back to work");
    }

    /** A quiet note for the events list (the menu pausing / resuming the build): no toast, no sound. */
    static void note(com.smartbuilder.ui.core.EventFeed.Mood mood, String text) {
        UiEvents.note(mood, text);
    }

    /** What the build lacks: icons for up to five items, "12 x Stone Bricks, 4 x Hopper" as the detail. */
    static void missing(Map<Item, Integer> lacking, String fallbackText) {
        List<Object> icons = new ArrayList<>();
        StringBuilder detail = new StringBuilder();
        int shown = 0;
        for (Map.Entry<Item, Integer> e : lacking.entrySet()) {
            if (e.getValue() <= 0) continue;
            if (icons.size() < 5) icons.add(e.getKey());
            if (shown < 3) detail.append(shown++ == 0 ? "" : ", ").append(e.getValue()).append(" x ").append(e.getKey().getName().getString());
        }
        int more = (int) lacking.values().stream().filter(v -> v > 0).count() - shown;
        if (more > 0) detail.append(" and ").append(more).append(" more");
        UiEvents.post(new Toast(Toast.Kind.MISSING, "Missing items", detail.length() == 0 ? friendly(fallbackText) : detail.toString(), icons), "Missing: " + (detail.length() == 0 ? friendly(fallbackText) : detail));
    }

    static void restock(String what) {
        UiEvents.post(Toast.Kind.RESTOCK, restockText(what));
    }

    private static final java.util.regex.Pattern TRIP = java.util.regex.Pattern.compile("go to (\\d+) container\\(s\\) for (.*)", java.util.regex.Pattern.DOTALL);

    /**
     * The trip as a short sentence for a toast and the events list: "go to 2 container(s) for 64 x Stone Bricks, 12 x Hopper, 8 x Glass" (the build log keeps the whole
     * list) becomes "64 x Stone Bricks and more from 2 containers" - whole words, one item named, never cut in the middle.
     */
    static String restockText(String message) {
        if (message == null) return "";
        java.util.regex.Matcher m = TRIP.matcher(message.strip());
        if (!m.matches()) return message;
        int n = Integer.parseInt(m.group(1));
        String items = m.group(2).strip();
        int comma = items.indexOf(", ");
        String first = comma < 0 ? items : items.substring(0, comma);
        return first + (comma < 0 ? "" : " and more") + " from " + n + (n == 1 ? " container" : " containers");
    }

    static void problem(String text) {
        UiEvents.post(Toast.Kind.PROBLEM, text);
    }

    static void finished(int right, int total, double seconds, int left) {
        String detail = Fmt.count(right, false) + " of " + Fmt.count(total, false) + " blocks in " + Fmt.duration(seconds)
            + (left > 0 ? " - " + left + " thing" + (left == 1 ? "" : "s") + " left for you" : "");
        UiEvents.post(Toast.of(Toast.Kind.FINISHED, detail), null);
    }

    static void stopped() {
        UiEvents.note(com.smartbuilder.ui.core.EventFeed.Mood.INFO, "Build stopped");
    }
}
