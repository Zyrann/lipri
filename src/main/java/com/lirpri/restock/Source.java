package com.lirpri.restock;

import com.lirpri.data.StorageFormat;
import com.lirpri.planner.io.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A container the builder takes materials from: a chest, trapped chest, barrel, ender chest or placed shulker box that the owner MARKED with
 * {@code /lipri source add}. Saved per world in {@code Lirpri/sources/<world>.json}. Zero Minecraft imports (unit-tested without a game).
 *
 * @param dim    the dimension id ("minecraft:overworld"): the same x, y, z in the Nether is another place
 * @param kind   "chest", "trapped_chest", "barrel", "shulker_box" or "ender_chest"
 * @param seen   what the container held the last time the builder looked inside (item id -> count); empty = never looked
 * @param seenAt when it looked (an ISO time) or ""
 */
public record Source(String dim, int x, int y, int z, String kind, Map<String, Integer> seen, String seenAt) {

    public Source {
        seen = seen == null ? Map.of() : Map.copyOf(seen);
        seenAt = seenAt == null ? "" : seenAt;
    }

    public Source(String dim, int x, int y, int z, String kind) {
        this(dim, x, y, z, kind, Map.of(), "");
    }

    /** Has the builder ever looked inside? An unknown container is looked into before the materials report says "missing everywhere". */
    public boolean looked() {
        return !seenAt.isEmpty();
    }

    public boolean at(String dim, int x, int y, int z) {
        return this.dim.equals(dim) && this.x == x && this.y == y && this.z == z;
    }

    public Source withContents(Map<String, Integer> contents, String when) {
        return new Source(dim, x, y, z, kind, contents, when);
    }

    public String where() {
        return x + ", " + y + ", " + z;
    }

    // ------------------------------------------------------------------------------------------------ the file

    public static String toJson(String world, List<Source> sources) {
        StringBuilder b = new StringBuilder("{\n\"format\": \"lirpri-sources\",\n\"version\": 1,\n\"world\": ");
        Json.quote(b, world);
        b.append(",\n\"sources\": [");
        for (int i = 0; i < sources.size(); i++) {
            Source s = sources.get(i);
            b.append(i == 0 ? "\n  " : ",\n  ").append("{\"dim\": ");
            Json.quote(b, s.dim);
            b.append(", \"x\": ").append(s.x).append(", \"y\": ").append(s.y).append(", \"z\": ").append(s.z).append(", \"kind\": ");
            Json.quote(b, s.kind);
            b.append(", \"seenAt\": ");
            Json.quote(b, s.seenAt);
            b.append(", \"seen\": {");
            int n = 0;
            for (Map.Entry<String, Integer> e : s.seen.entrySet()) {
                if (n++ > 0) b.append(", ");
                Json.quote(b, e.getKey());
                b.append(": ").append(e.getValue());
            }
            b.append("}}");
        }
        b.append(sources.isEmpty() ? "]\n}\n" : "\n]\n}\n");
        return b.toString();
    }

    /** The sources of a file written by {@link #toJson}. A file that is not ours is an error with a plain message. */
    public static List<Source> fromJson(String text) {
        Map<String, Object> root;
        try {
            root = Json.obj(Json.parse(text));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("not a Lipri sources file: " + e.getMessage());
        }
        if (!StorageFormat.accepts("lirpri-sources", root.get("format"))) throw new IllegalArgumentException("not a Lipri sources file (no format line)");
        List<Source> out = new ArrayList<>();
        for (Object o : Json.arr(root.get("sources"))) {
            Map<String, Object> m = Json.obj(o);
            Map<String, Integer> seen = new LinkedHashMap<>();
            Object seenObj = m.get("seen");
            if (seenObj != null) for (Map.Entry<String, Object> e : Json.obj(seenObj).entrySet()) seen.put(e.getKey(), Json.intOf(e.getValue()));
            out.add(new Source(String.valueOf(m.get("dim")), Json.intOf(m.get("x")), Json.intOf(m.get("y")), Json.intOf(m.get("z")), String.valueOf(m.get("kind")), seen,
                m.get("seenAt") == null ? "" : String.valueOf(m.get("seenAt"))));
        }
        return out;
    }
}
