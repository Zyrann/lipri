package com.smartbuilder.ui.model;

import com.smartbuilder.ui.core.EventFeed;
import com.smartbuilder.ui.core.ToastQueue;

import java.util.function.Consumer;

/**
 * Where the build tells the interface what happened: one call and the event goes into the dashboard's "last events" list, becomes a toast and may
 * play a sound. The build code only ever calls {@link #post}; it knows nothing about screens. Main thread only (the game's tick and render
 * threads are the same thread).
 */
public final class UiEvents {
    private UiEvents() {
    }

    public static final EventFeed FEED = new EventFeed(60);
    public static final ToastQueue<Toast> TOASTS = new ToastQueue<>(3);

    /** Seconds a toast stays (set from the module's setting). */
    private static volatile double toastSeconds = 5.5;
    private static volatile boolean toastsOn = true;
    private static volatile Consumer<Toast> soundHook = t -> {
    };

    public static void configure(boolean toasts, double seconds, Consumer<Toast> sound) {
        toastsOn = toasts;
        toastSeconds = seconds;
        soundHook = sound == null ? t -> {
        } : sound;
    }

    /** Tell the interface. {@code feedText} is the line for the events list (null: the toast's title and detail). */
    public static void post(Toast toast, String feedText) {
        String text = feedText != null ? feedText : feedLine(toast);
        FEED.add(System.currentTimeMillis(), toast.kind().mood, text);
        if (toastsOn) {
            // the same kind of notice refreshes the one still showing instead of piling up
            TOASTS.post(toast, toast.kind().name(), toastSeconds + (toast.kind() == Toast.Kind.PROBLEM || toast.kind() == Toast.Kind.FINISHED ? 2.5 : 0));
        }
        try {
            soundHook.accept(toast);
        } catch (RuntimeException ignored) {
            // a sound that cannot play must never stop the build
        }
    }

    /**
     * The events list line of a toast: one sentence. A plain information toast is titled "SmartBuilder" (the sender, not part of the words), a toast whose detail says it
     * all adds nothing, the others put their kind in front ("Paused: game menu open") and the detail continues in lower case.
     */
    public static String feedLine(Toast toast) {
        if (toast.detail().isEmpty()) return toast.title();
        Toast.Kind k = toast.kind();
        if (k.feedPrefix.isEmpty()) return toast.detail();
        boolean continues = k == Toast.Kind.PAUSED || k == Toast.Kind.RESUMED || k == Toast.Kind.RESTOCK;
        return k.feedPrefix + (continues ? InfoText.lowerFirst(toast.detail()) : toast.detail());
    }

    public static void post(Toast.Kind kind, String detail) {
        post(Toast.of(kind, detail), null);
    }

    /** A line for the events list only (no toast, no sound): small things like "re-planned". */
    public static void note(EventFeed.Mood mood, String text) {
        FEED.add(System.currentTimeMillis(), mood, text);
    }
}
