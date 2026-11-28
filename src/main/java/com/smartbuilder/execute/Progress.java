package com.smartbuilder.execute;

import com.smartbuilder.planner.io.Json;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What survives a relog or a game restart, in {@code smartbuilder/progress/<placement>.json}, keyed by the placement's fingerprint
 * ({@code PlanJob.key}: which blocks where). It holds only facts about the WORLD that cannot be read back from it: which blocks are
 * this build's own temporary scaffold (so they are removed, and nothing else is ever broken) and (Stage 6) the temporary pits that are still
 * open (a hole dug for the build that a relog or a restart interrupted: "x,y,z,block" - it is filled again at the end). The step index is written for the
 * owner to read but never used: {@code /sb resume} always re-reads the world and plans again.
 */
public record Progress(String key, String name, List<BlockPos> temps, int stepsDone, String status, List<String> pits) {

    /** Keep ownership changes synchronous. Ordinary target placements only
     * change the informational counter; resume re-reads those blocks anyway.
     * Avoid replacing an identical ownership file after every such placement. */
    static final class Checkpointer {
        private Progress previous;
        private Path previousFile;

        boolean save(Progress next, Path file) throws IOException {
            if (file.equals(previousFile) && previous != null
                && next.key.equals(previous.key) && java.util.Objects.equals(next.name, previous.name)
                && next.status.equals(previous.status) && next.temps.equals(previous.temps)
                && next.pits.equals(previous.pits) && next.stepsDone >= previous.stepsDone
                && next.stepsDone - previous.stepsDone < 64) return false;
            next.save(file);
            // A failed write must never suppress the next attempt.
            previous = new Progress(next.key, next.name, List.copyOf(next.temps), next.stepsDone,
                next.status, List.copyOf(next.pits));
            previousFile = file;
            return true;
        }
    }

    /** Without pits (an older caller, a file written before pits were saved). */
    public Progress(String key, String name, List<BlockPos> temps, int stepsDone, String status) {
        this(key, name, temps, stepsDone, status, List.of());
    }

    /** The file for a placement (the name is only there to make it readable; the key's hash makes it unique). */
    public static Path file(Path dataDir, String key, String name) {
        String safe = name == null || name.isBlank() ? "build" : name.replaceAll("[^A-Za-z0-9._-]+", "_");
        return dataDir.resolve("progress").resolve(safe + "-" + Integer.toHexString(key.hashCode()) + ".json");
    }

    public void save(Path file) throws IOException {
        StringBuilder b = new StringBuilder();
        b.append("{\n\"format\": \"smartbuilder-progress\",\n\"version\": 1,\n\"key\": ");
        Json.quote(b, key);
        b.append(",\n\"name\": ");
        Json.quote(b, name == null ? "" : name);
        b.append(",\n\"status\": ");
        Json.quote(b, status);
        b.append(",\n\"updated\": ");
        Json.quote(b, LocalDateTime.now().withNano(0).toString());
        b.append(",\n\"stepsDone\": ").append(stepsDone);
        b.append(",\n\"note\": \"stepsDone is for reading only: resuming always re-reads the world and plans again\"");
        b.append(",\n\"temps\": [");
        for (int i = 0; i < temps.size(); i++) {
            BlockPos p = temps.get(i);
            if (i > 0) b.append(", ");
            b.append('[').append(p.getX()).append(',').append(p.getY()).append(',').append(p.getZ()).append(']');
        }
        b.append("],\n\"pits\": [");
        for (int i = 0; i < pits.size(); i++) {
            if (i > 0) b.append(", ");
            Json.quote(b, pits.get(i));
        }
        b.append("]\n}\n");
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, b.toString(), StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); // never a half-written file after a crash
    }

    /** The saved progress, or null if there is none (or it is for another placement / unreadable). */
    public static Progress load(Path file, String key) {
        if (!Files.isRegularFile(file)) return null;
        try {
            Map<String, Object> root = Json.obj(Json.parse(Files.readString(file, StandardCharsets.UTF_8)));
            if (!key.equals(root.get("key"))) return null;
            List<BlockPos> temps = new ArrayList<>();
            for (Object o : Json.arr(root.get("temps"))) {
                List<Object> a = Json.arr(o);
                temps.add(new BlockPos(Json.intOf(a.get(0)), Json.intOf(a.get(1)), Json.intOf(a.get(2))));
            }
            List<String> pits = new ArrayList<>();
            if (root.get("pits") != null) for (Object o : Json.arr(root.get("pits"))) pits.add((String) o);
            return new Progress(key, (String) root.get("name"), temps, Json.intOf(root.get("stepsDone")), (String) root.get("status"), pits);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
