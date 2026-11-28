package com.smartbuilder.ui.model;

import com.smartbuilder.ui.core.EventFeed;

import java.util.List;

/**
 * One notice for the top right corner: what happened, in plain words, with item icons when items are part of the story.
 *
 * @param icons item stacks' items to show ({@code net.minecraft.item.Item}, opaque here; at most 5 are drawn)
 */
public record Toast(Kind kind, String title, String detail, List<Object> icons) {

    public enum Kind {
        STARTED("Build started", EventFeed.Mood.GOOD, "Build started: "),
        PAUSED("Paused", EventFeed.Mood.WARN, "Paused: "),
        RESUMED("Resumed", EventFeed.Mood.INFO, "Resumed: "),
        MISSING("Missing items", EventFeed.Mood.WARN, "Missing: "),
        RESTOCK("Restock trip", EventFeed.Mood.INFO, "Restock trip: "),
        PROBLEM("Problem found", EventFeed.Mood.BAD, ""),
        FINISHED("Build finished", EventFeed.Mood.GOOD, "Build finished: "),
        COLLECTED("All collected", EventFeed.Mood.GOOD, ""),
        INFO("Lipri", EventFeed.Mood.INFO, "");

        public final String defaultTitle;
        public final EventFeed.Mood mood;
        /** What the events list puts before the detail so the line reads as one sentence ("Paused: game menu open"); empty when the detail already says it all. */
        public final String feedPrefix;

        Kind(String defaultTitle, EventFeed.Mood mood, String feedPrefix) {
            this.defaultTitle = defaultTitle;
            this.mood = mood;
            this.feedPrefix = feedPrefix;
        }
    }

    public Toast {
        icons = icons == null ? List.of() : List.copyOf(icons);
        detail = detail == null ? "" : detail;
    }

    public static Toast of(Kind kind, String detail) {
        return new Toast(kind, kind.defaultTitle, detail, List.of());
    }
}
