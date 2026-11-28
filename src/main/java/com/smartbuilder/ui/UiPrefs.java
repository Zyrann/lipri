package com.smartbuilder.ui;

import com.smartbuilder.SmartBuilder;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * The few things the interface remembers between games ({@code smartbuilder/ui.properties}): whether the HUD panel was put on the screen already
 * (so a player who removes it is not given it back), and the materials tab's sort order. A file that cannot be read is simply "nothing remembered".
 */
public final class UiPrefs {
    private UiPrefs() {
    }

    private static Properties props;

    private static Path file() throws IOException {
        return SmartBuilder.files().dataDir().resolve("ui.properties");
    }

    private static synchronized Properties load() {
        if (props == null) {
            props = new Properties();
            try {
                Path f = file();
                if (Files.isRegularFile(f)) {
                    try (InputStream in = Files.newInputStream(f)) {
                        props.load(in);
                    }
                }
            } catch (IOException e) {
                SmartBuilder.LOG.warn("Could not read the interface preferences: {}", e.getMessage());
            }
        }
        return props;
    }

    private static synchronized void save() {
        try {
            Path f = file();
            Files.createDirectories(f.getParent());
            try (OutputStream out = Files.newOutputStream(f)) {
                load().store(out, "SmartBuilder interface preferences");
            }
        } catch (IOException e) {
            SmartBuilder.LOG.warn("Could not write the interface preferences: {}", e.getMessage());
        }
    }

    public static String get(String key, String fallback) {
        return load().getProperty(key, fallback);
    }

    public static void set(String key, String value) {
        load().setProperty(key, value);
        save();
    }

    public static boolean hudAdded() {
        return Boolean.parseBoolean(get("hudAdded", "false"));
    }

    public static void setHudAdded() {
        set("hudAdded", "true");
    }

    /** Which default layout of the HUD panels was put on the screen (0 = none yet; see HudStack.LAYOUT_VERSION). */
    public static int hudLayout() {
        try {
            return Integer.parseInt(get("hudLayout", "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static void setHudLayout(int version) {
        set("hudLayout", Integer.toString(version));
    }
}
