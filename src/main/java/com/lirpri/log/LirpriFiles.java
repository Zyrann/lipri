package com.lirpri.log;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

/**
 * Where Lirpri writes its files: {@code <game dir>/Lirpri/}, with build logs in {@code logs/}.
 *
 * WHY a class of its own: every stage writes files (plan targets, material lists, build logs). Keeping the
 * naming rule ("<prefix>-<timestamp>.<ext>", never overwrite) in one place means the owner always knows where
 * to look, and unit tests can point it at a temporary folder instead of the real game directory.
 */
public final class LirpriFiles {
    public static final String DATA_FOLDER = "Lirpri";

    // Windows does not allow ':' in file names, so no HH:mm:ss here.
    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    private final Path dataDir;

    public LirpriFiles(Path dataDir) {
        this.dataDir = dataDir;
    }

    public static LirpriFiles forGameDirectory(Path gameDir, String previousId, Consumer<String> warn) {
        Path current = gameDir.resolve(DATA_FOLDER);
        if (previousId.isEmpty()) return new LirpriFiles(current);

        Path legacy = gameDir.resolve(previousId);
        if (Files.isDirectory(legacy)) {
            if (Files.notExists(current)) {
                try {
                    Files.move(legacy, current);
                } catch (IOException e) {
                    warn.accept("Could not rename " + legacy + " to " + current + ". Using the existing folder. " + e);
                    return new LirpriFiles(legacy);
                }
            } else {
                warn.accept("Both data folders exist. Using " + current + " and keeping the files in " + legacy + ".");
            }
        }
        return new LirpriFiles(current);
    }

    /** {@code <game dir>/Lirpri}; created on demand. */
    public Path dataDir() throws IOException {
        Files.createDirectories(dataDir);
        return dataDir;
    }

    /** {@code <game dir>/Lirpri/logs}; created on demand. */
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
