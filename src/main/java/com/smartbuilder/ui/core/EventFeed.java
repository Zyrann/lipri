package com.smartbuilder.ui.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The short "last events" list of the dashboard: the newest things that happened to the build, each with a time and a mood. A fixed-size ring: the
 * oldest entry drops out. No Minecraft imports: unit-tested.
 */
public final class EventFeed {
    public enum Mood { INFO, GOOD, WARN, BAD }

    /** @param millis wall-clock time the event happened (the dashboard shows "12 s ago") */
    public record Event(long millis, Mood mood, String text) {
    }

    private final int capacity;
    private final ArrayList<Event> events = new ArrayList<>();

    public EventFeed(int capacity) {
        this.capacity = Math.max(1, capacity);
    }

    public synchronized void add(long millis, Mood mood, String text) {
        // the same words twice in a row are one event (a re-plan that repeats, a toast that is refreshed)
        if (!events.isEmpty()) {
            Event last = events.get(events.size() - 1);
            if (last.text().equals(text) && last.mood() == mood && millis - last.millis() < 3000) return;
        }
        events.add(new Event(millis, mood, text));
        while (events.size() > capacity) events.remove(0);
    }

    /** Newest first, at most {@code max}. */
    public synchronized List<Event> latest(int max) {
        List<Event> out = new ArrayList<>();
        for (int i = events.size() - 1; i >= 0 && out.size() < max; i--) out.add(events.get(i));
        return out;
    }

    public synchronized void clear() {
        events.clear();
    }

    public synchronized int size() {
        return events.size();
    }

    /** The short form for a narrow column: "now", "12s", "3m", "1h". */
    public static String agoShort(long nowMillis, long thenMillis) {
        long s = Math.max(0, (nowMillis - thenMillis) / 1000);
        if (s < 4) return "now";
        if (s < 60) return s + "s";
        if (s < 3600) return (s / 60) + "m";
        return (s / 3600) + "h";
    }

    /** "just now", "12 s ago", "3 min ago". */
    public static String ago(long nowMillis, long thenMillis) {
        long s = Math.max(0, (nowMillis - thenMillis) / 1000);
        if (s < 4) return "just now";
        if (s < 60) return s + " s ago";
        if (s < 3600) return (s / 60) + " min ago";
        return (s / 3600) + " h ago";
    }
}
