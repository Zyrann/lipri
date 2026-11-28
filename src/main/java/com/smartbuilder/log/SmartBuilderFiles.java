package com.smartbuilder.log;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Where SmartBuilder writes its files: {@code <game dir>/smartbuilder/} (for the owner's Prism instance that is
 * {@code ...\instances\1.21.1\minecraft\smartbuilder\}), with build logs in {@code logs/}.
 *
 * WHY a class of its own: every stage writes files (plan targets, material lists, build logs). Keeping the
 * naming rule ("<prefix>-<timestamp>.<ext>", never overwrite) in one place means the owner always knows where
 * to look, and unit tests can point it at a temporary folder instead of the real game directory.
 */
public final class SmartBuilderFiles {
    // Windows does not allow ':' in file names, so no HH:mm:ss here.
    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    private final Path dataDir;

    public SmartBuilderFiles(Path dataDir) {
        this.dataDir = dataDir;
    }

    /** {@code <game dir>/smartbuilder}; created on demand. */
    public Path dataDir() throws IOException {
        Files.createDirectories(dataDir);
        return dataDir;
    }

    /** {@code <game dir>/smartbuilder/logs}; created on demand. */
    public Path logsDir() throws IOException {
        Path dir = dataDir.resolve("logs");
        Files.createDirectories(dir);
        return dir;
    }

    /** "2026-09-20_19-55-01" */
    public static String timestamp() {
        return FILE_STAMP.format(LocalDateTime.now());
    }

    /** A new, not yet existing file {@code <dir>/<prefix>-<timestamp><ext>}; adds "-2", "-3"... if two are made in one second. */
    public static Path uniqueFile(Path dir, String prefix, String extension) {
        String stamp = timestamp();
        Path candidate = dir.resolve(prefix + "-" + stamp + extension);
        for (int n = 2; Files.exists(candidate); n++) {
            candidate = dir.resolve(prefix + "-" + stamp + "-" + n + extension);
        }
        return candidate;
    }
}
