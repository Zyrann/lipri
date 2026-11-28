package com.smartbuilder.watch;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The file of everything a build left for the owner (Stage 6): {@code smartbuilder/reports/left-for-you-<name>-<time>.txt}. Human-readable, one block per
 * item with the coordinates first, so the owner can walk down the list and tick things off; the same words as the chat. Pure Java.
 */
public final class LeftReport {
    private LeftReport() {
    }

    /**
     * @param title   e.g. "NEW AUTO BREWER"
     * @param summary the lines of the end-of-build summary (counts, time, ...)
     * @param items   everything left for the owner (may be empty: then the file says so)
     */
    public static List<String> lines(String title, List<String> summary, List<LeftItem> items) {
        List<String> out = new ArrayList<>();
        out.add("SmartBuilder - what is left for you: " + title);
        out.add("=".repeat(Math.max(20, out.get(0).length())));
        out.addAll(summary);
        out.add("");
        if (items.isEmpty()) {
            out.add("Nothing is left for you: every block of the schematic is in its place.");
            return out;
        }
        out.add(items.size() + " thing(s) left for you (coordinates are x y z):");
        out.add("");
        int n = 0;
        for (LeftItem it : items) {
            n++;
            out.add(n + ". " + it.coords() + "   " + it.block());
            out.add("   why:     " + it.code() + " - " + it.why());
            out.add("   to do:   " + it.todo());
            out.add("");
        }
        return out;
    }

    public static void write(Path file, String title, List<String> summary, List<LeftItem> items) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, lines(title, summary, items), StandardCharsets.UTF_8);
    }
}
