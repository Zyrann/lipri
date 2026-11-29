package com.lirpri.log;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;

/**
 * Where Lipri writes its files: {@code <game dir>/Lipri/}, with build logs in {@code logs/}.
 *
 * WHY a class of its own: every stage writes files (plan targets, material lists, build logs). Keeping the
 * naming rule ("<prefix>-<timestamp>.<ext>", never overwrite) in one place means the owner always knows where
 * to look, and unit tests can point it at a temporary folder instead of the real game directory.
 */
public final class LirpriFiles {
    public static final String DATA_FOLDER = "Lipri";

    // Windows does not allow ':' in file names, so no HH:mm:ss here.
    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    private final Path dataDir;
    private final Path legacyDir;

    public LirpriFiles(Path dataDir) {
        this(dataDir, null);
    }

    private LirpriFiles(Path dataDir, Path legacyDir) {
        this.dataDir = dataDir;
        this.legacyDir = legacyDir;
    }

    public static LirpriFiles forGameDirectory(Path gameDir, String previousId) {
        Path current = gameDir.resolve(DATA_FOLDER);
        if (Files.notExists(current)) {
            for (Path legacy : legacyDirectories(gameDir, previousId)) {
                if (!legacy.equals(current) && Files.isDirectory(legacy, LinkOption.NOFOLLOW_LINKS)) {
                    return new LirpriFiles(current, legacy);
                }
            }
        }
        return new LirpriFiles(current);
    }

    public static List<Path> legacyDirectories(Path gameDir, String previousId) {
        Path priorRelease = gameDir.resolve("Lirpri");
        if (previousId.isEmpty()) return List.of(priorRelease);
        return List.of(priorRelease, gameDir.resolve(previousId));
    }

    private static void copyDataDirectory(Path legacy, Path current) throws IOException {
        // Publish the copy only after the whole tree is ready, so an interrupted import can be retried.
        Path staging = Files.createTempDirectory(current.getParent(), "lipri-import-");
        try {
            try (var paths = Files.walk(legacy)) {
                for (Path source : paths.toList()) {
                    Path destination = staging.resolve(legacy.relativize(source));
                    if (source.equals(legacy) || Files.isSymbolicLink(source)) continue;
                    if (Files.isDirectory(source)) Files.createDirectory(destination);
                    else if (Files.isRegularFile(source)) Files.copy(source, destination);
                }
            }
            Files.move(staging, current);
        } finally {
            if (Files.exists(staging)) {
                try (var paths = Files.walk(staging)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
                }
            }
        }
    }

    /** {@code <game dir>/Lipri}; created on demand. A failed import keeps the destination absent for the next retry. */
    public synchronized Path dataDir() throws IOException {
        if (legacyDir != null && Files.notExists(dataDir)) {
            try {
                copyDataDirectory(legacyDir, dataDir);
            } catch (IOException | UncheckedIOException e) {
                // Another process may have completed the import first.
                if (!Files.isDirectory(dataDir)) throw new IOException("Could not copy " + legacyDir + " to " + dataDir, e);
            }
        }
        Files.createDirectories(dataDir);
        return dataDir;
    }

    /** {@code <game dir>/Lipri/logs}; created on demand. */
    public Path logsDir() throws IOException {
        Path dir = dataDir().resolve("logs");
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
