package com.smartbuilder.ui;

import com.smartbuilder.config.SbConfig;

/** The interface settings, read from {@link SbConfig} (a thin reader so the interface code has one short name for each). */
public final class UiConfig {
    private UiConfig() {
    }

    public static Chat.Mode chatMode() {
        return SbConfig.get().chatMessages.get();
    }

    public static boolean toasts() {
        return SbConfig.get().toasts.get();
    }

    public static int toastSeconds() {
        return SbConfig.get().toastSeconds.get();
    }

    public static boolean sounds() {
        return SbConfig.get().sounds.get();
    }

    public static double soundVolume() {
        return SbConfig.get().soundVolume.get();
    }
}
