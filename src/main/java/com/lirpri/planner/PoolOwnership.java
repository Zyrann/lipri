package com.lirpri.planner;

import com.lirpri.data.StorageFormat;
import com.lirpri.planner.io.Json;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/** Only pool walls/plugs actually claimed by this build may be removed after a relog. */
public final class PoolOwnership {
    private PoolOwnership() { }
    public record Saved(String key, Pos origin, String status, Map<Pos, String> owned) {
        public Saved { owned = Map.copyOf(owned); }

        /** A reset or removal can leave a saved pool with no live footprint. */
        public boolean confirmedGone(java.util.function.Predicate<Pos> loadedAndAir) {
            RefillPoolPlan layout = RefillPoolPlan.at(origin);
            return layout.walls().stream().allMatch(loadedAndAir) && layout.water().stream().allMatch(loadedAndAir);
        }
    }

    public static void save(Path file, Saved pool) throws IOException {
        StringBuilder json = new StringBuilder("{\"format\":\"lirpri-water-pool\",\"version\":1,\"key\":");
        Json.quote(json, pool.key());
        json.append(",\"origin\":[").append(pool.origin().x()).append(',').append(pool.origin().y()).append(',').append(pool.origin().z())
            .append("],\"status\":");
        Json.quote(json, pool.status());
        json.append(",\"owned\":[");
        boolean first = true;
        var cells = pool.owned().entrySet().stream().sorted(java.util.Comparator.comparingInt((Map.Entry<Pos, String> e) -> e.getKey().x())
            .thenComparingInt(e -> e.getKey().y()).thenComparingInt(e -> e.getKey().z())).toList();
        for (var entry : cells) {
            if (!first) json.append(',');
            first = false;
            Pos pos = entry.getKey();
            json.append('[').append(pos.x()).append(',').append(pos.y()).append(',').append(pos.z()).append(',');
            Json.quote(json, entry.getValue()); json.append(']');
        }
        json.append("]}");
        Files.createDirectories(file.getParent());
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, json, StandardCharsets.UTF_8);
        try { Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (java.nio.file.AtomicMoveNotSupportedException ignored) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING); }
    }

    public static Saved load(Path file, String key) throws IOException {
        if (!Files.isRegularFile(file)) return null;
        try {
            var data = Json.obj(Json.parse(Files.readString(file, StandardCharsets.UTF_8)));
            if (!StorageFormat.accepts("lirpri-water-pool", data.get("format")) || Json.intOf(data.get("version")) != 1 || !key.equals(data.get("key"))) return null;
            var originArray = Json.arr(data.get("origin"));
            if (originArray.size() != 3) return null;
            Pos origin = new Pos(Json.intOf(originArray.get(0)), Json.intOf(originArray.get(1)), Json.intOf(originArray.get(2)));
            var layout = RefillPoolPlan.at(origin);
            Map<Pos, String> owned = new LinkedHashMap<>();
            for (Object item : Json.arr(data.get("owned"))) {
                var row = Json.arr(item);
                if (row.size() != 4 || !(row.get(3) instanceof String state)) return null;
                Pos at = new Pos(Json.intOf(row.get(0)), Json.intOf(row.get(1)), Json.intOf(row.get(2)));
                if (!layout.walls().contains(at) && !layout.water().contains(at) || owned.put(at, state) != null) return null;
            }
            return new Saved(key, origin, (String) data.get("status"), owned);
        } catch (RuntimeException broken) { return null; }
    }
}
