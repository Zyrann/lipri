package com.smartbuilder.restock;

import com.smartbuilder.SmartBuilder;
import com.smartbuilder.planner.io.Json;
import net.minecraft.client.MinecraftClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * "Never lose a shulker" (Stage 7): every shulker box the builder takes out of the inventory and puts into the world to open it is written here BEFORE it is
 * placed and crossed out only when it is back in the inventory. If the game is closed or crashes in between, the file still says where it stands: the next
 * {@code /sb start} walks there and picks it up first, and {@code /sb source list} shows it. Saved per world next to the sources file.
 */
public final class ShulkerLedger {
    /** A shulker box of the builder that stands in the world: where, what kind of box (its item id), when it was placed. */
    public record Entry(String dim, int x, int y, int z, String item, String placedAt) {
        public String where() {
            return x + ", " + y + ", " + z;
        }
    }

    private static ShulkerLedger current;

    public static synchronized ShulkerLedger get(MinecraftClient mc) {
        String key = SourceBook.worldKey(mc);
        if (current == null || !current.worldKey.equals(key)) current = new ShulkerLedger(key);
        return current;
    }

    private final String worldKey;
    private final List<Entry> entries = new ArrayList<>();

    private ShulkerLedger(String worldKey) {
        this.worldKey = worldKey;
        try {
            Path f = file();
            if (Files.isRegularFile(f)) {
                for (Object o : Json.arr(Json.obj(Json.parse(Files.readString(f, StandardCharsets.UTF_8))).get("placed"))) {
                    Map<String, Object> m = Json.obj(o);
                    entries.add(new Entry(String.valueOf(m.get("dim")), Json.intOf(m.get("x")), Json.intOf(m.get("y")), Json.intOf(m.get("z")), String.valueOf(m.get("item")),
                        String.valueOf(m.get("placedAt"))));
                }
            }
        } catch (IOException | RuntimeException e) {
            SmartBuilder.LOG.warn("The shulker ledger could not be read ({}): a shulker box placed before is not tracked", e.getMessage());
        }
    }

    private Path file() throws IOException {
        String safe = worldKey.replaceAll("[\\\\/:*?\"<>|]", "_");
        return SmartBuilder.files().dataDir().resolve("sources").resolve(safe + "-shulkers.json");
    }

    private void save() {
        try {
            Path f = file();
            if (entries.isEmpty()) {
                Files.deleteIfExists(f);
                return;
            }
            Files.createDirectories(f.getParent());
            StringBuilder b = new StringBuilder("{\n\"format\": \"smartbuilder-shulkers\",\n\"version\": 1,\n\"note\": \"shulker boxes SmartBuilder placed to open them and has not picked up again\",\n\"placed\": [");
            for (int i = 0; i < entries.size(); i++) {
                Entry e = entries.get(i);
                b.append(i == 0 ? "\n  " : ",\n  ").append("{\"dim\": ");
                Json.quote(b, e.dim());
                b.append(", \"x\": ").append(e.x()).append(", \"y\": ").append(e.y()).append(", \"z\": ").append(e.z()).append(", \"item\": ");
                Json.quote(b, e.item());
                b.append(", \"placedAt\": ");
                Json.quote(b, e.placedAt());
                b.append('}');
            }
            b.append("\n]\n}\n");
            Files.writeString(f, b.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            SmartBuilder.LOG.warn("The shulker ledger could not be written: {}", e.getMessage());
        }
    }

    /** The builder is about to place a shulker box at this cell: written down first. */
    public synchronized void placing(String dim, int x, int y, int z, String item) {
        entries.removeIf(e -> e.dim().equals(dim) && e.x() == x && e.y() == y && e.z() == z);
        entries.add(new Entry(dim, x, y, z, item, LocalDateTime.now().withNano(0).toString()));
        save();
    }

    /** The shulker box is back in the inventory (or never got placed): crossed out. */
    public synchronized void recovered(String dim, int x, int y, int z) {
        if (entries.removeIf(e -> e.dim().equals(dim) && e.x() == x && e.y() == y && e.z() == z)) save();
    }

    /** The shulker boxes of the builder that are not back yet, in this dimension. */
    public synchronized List<Entry> open(String dim) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) if (e.dim().equals(dim)) out.add(e);
        return out;
    }

    /** Forgets every entry (dev self-test only: a scenario starts without the ledger of an earlier one). */
    public synchronized void clear() {
        entries.clear();
        save();
    }

    public synchronized List<Entry> all() {
        return List.copyOf(entries);
    }
}
