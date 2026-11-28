package com.smartbuilder.restock;

import com.smartbuilder.SmartBuilder;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.WorldChunk;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Where the builder may take materials from (Stage 7): the containers the owner MARKED ({@code /sb source add}, saved per world), the chests, barrels and shulker
 * boxes NEAR the player when the setting "use-nearby-containers" is on, and (the executor's business, not listed here) the shulker boxes in the inventory.
 *
 * <p>What a container holds is only known from the inside: the client is never told (LESSONS.md S5-18). So this book REMEMBERS what the builder saw when it last
 * opened a container - saved with the marked ones, kept for the session for the others - and the materials report shows exactly that, saying which containers it
 * has not looked into yet.
 *
 * <p>Never used, whatever the owner says or marks: a container that belongs to the schematic (the chest the build itself places) or sits in a cell the owner
 * told the builder to ignore - the {@code excluded} cells the session passes in. A trapped chest is used only when it is marked (opening one powers redstone).
 */
public final class SourceBook {
    private static SourceBook current;

    /** The book of the world the player is in now (loaded from its file the first time, and again when the world or server changes). */
    public static synchronized SourceBook get(MinecraftClient mc) {
        String key = worldKey(mc);
        if (current == null || !current.worldKey.equals(key)) current = new SourceBook(key);
        return current;
    }

    /** "sp-<level name>" in single-player, "mp-<server address>" on a server: what the sources file is named after. */
    static String worldKey(MinecraftClient mc) {
        try {
            if (mc.isInSingleplayer() && mc.getServer() != null) return "sp-" + mc.getServer().getSaveProperties().getLevelName();
            if (mc.getCurrentServerEntry() != null) return "mp-" + mc.getCurrentServerEntry().address.toLowerCase(java.util.Locale.ROOT);
        } catch (RuntimeException e) {
            // (fall through: an unknown world is still a world)
        }
        return "world";
    }

    public static String dimension(MinecraftClient mc) {
        return mc.world == null ? "minecraft:overworld" : mc.world.getRegistryKey().getValue().toString();
    }

    private final String worldKey;
    private final List<Source> marked = new ArrayList<>();
    /** What the builder saw in containers that are not marked (this game session only): "dim|x,y,z" -> contents. */
    private final Map<String, Map<String, Integer>> seenNearby = new HashMap<>();

    private SourceBook(String worldKey) {
        this.worldKey = worldKey;
        load();
    }

    private Path file() throws IOException {
        String safe = worldKey.replaceAll("[\\\\/:*?\"<>|]", "_");
        return SmartBuilder.files().dataDir().resolve("sources").resolve(safe + ".json");
    }

    private void load() {
        try {
            Path f = file();
            if (Files.isRegularFile(f)) marked.addAll(Source.fromJson(Files.readString(f, StandardCharsets.UTF_8)));
        } catch (IOException | IllegalArgumentException e) {
            SmartBuilder.LOG.warn("The sources file could not be read ({}): no container is marked until you mark them again", e.getMessage());
        }
    }

    private void save() {
        try {
            Path f = file();
            if (marked.isEmpty()) {
                Files.deleteIfExists(f);
                return;
            }
            Files.createDirectories(f.getParent());
            Files.writeString(f, Source.toJson(worldKey, marked), StandardCharsets.UTF_8);
        } catch (IOException e) {
            SmartBuilder.LOG.warn("The sources file could not be written: {}", e.getMessage());
        }
    }

    public synchronized List<Source> marked() {
        return List.copyOf(marked);
    }

    // ------------------------------------------------------------------------------------------------ marking

    /** What {@code /sb source add} came to. */
    public enum AddResult { ADDED, ALREADY, NOT_A_CONTAINER, PART_OF_SCHEMATIC }

    public synchronized AddResult add(MinecraftClient mc, BlockPos pos, Set<BlockPos> schematicCells) {
        BlockState s = mc.world.getBlockState(pos);
        ContainerKind kind = ContainerKind.of(s);
        if (kind == null) return AddResult.NOT_A_CONTAINER;
        BlockPos partner = ContainerKind.partnerOf(mc.world, pos);
        if (schematicCells.contains(pos) || (partner != null && schematicCells.contains(partner))) return AddResult.PART_OF_SCHEMATIC;
        BlockPos canon = ContainerKind.canonical(mc.world, pos);
        String dim = dimension(mc);
        for (Source m : marked) if (m.at(dim, canon.getX(), canon.getY(), canon.getZ())) return AddResult.ALREADY;
        marked.add(new Source(dim, canon.getX(), canon.getY(), canon.getZ(), kind.id));
        save();
        return AddResult.ADDED;
    }

    /**
     * Marks a container without looking at it (dev self-test only: the harness marks a chest 60 blocks from where the player stands, in a chunk the client has not loaded
     * yet, so the block cannot be asked). The schematic rule still applies.
     */
    public synchronized AddResult addUnchecked(String dim, BlockPos pos, String kind, Set<BlockPos> schematicCells) {
        if (schematicCells.contains(pos)) return AddResult.PART_OF_SCHEMATIC;
        for (Source m : marked) if (m.at(dim, pos.getX(), pos.getY(), pos.getZ())) return AddResult.ALREADY;
        marked.add(new Source(dim, pos.getX(), pos.getY(), pos.getZ(), kind));
        save();
        return AddResult.ADDED;
    }

    /** Removes the mark of the container at {@code pos} (either half of a double chest). */
    public synchronized boolean remove(MinecraftClient mc, BlockPos pos) {
        BlockPos canon = ContainerKind.canonical(mc.world, pos);
        String dim = dimension(mc);
        boolean removed = marked.removeIf(m -> m.at(dim, canon.getX(), canon.getY(), canon.getZ()) || m.at(dim, pos.getX(), pos.getY(), pos.getZ()));
        if (removed) save();
        return removed;
    }

    /** Removes a marked container exactly as the list shows it (any dimension, even one that is gone from the world): the screen's remove button. */
    public synchronized boolean remove(Source source) {
        boolean removed = marked.removeIf(m -> m.at(source.dim(), source.x(), source.y(), source.z()));
        if (removed) save();
        return removed;
    }

    public synchronized int clear() {
        int n = marked.size();
        marked.clear();
        save();
        return n;
    }

    // ------------------------------------------------------------------------------------------------ what was seen inside

    /** The builder opened the container at {@code pos} and saw {@code contents} (item id -> count). */
    public synchronized void looked(MinecraftClient mc, BlockPos pos, Map<String, Integer> contents) {
        BlockPos canon = ContainerKind.canonical(mc.world, pos);
        String dim = dimension(mc);
        String when = LocalDateTime.now().withNano(0).toString();
        for (int i = 0; i < marked.size(); i++) {
            Source m = marked.get(i);
            if (m.at(dim, canon.getX(), canon.getY(), canon.getZ())) {
                marked.set(i, m.withContents(contents, when));
                save();
                return;
            }
        }
        seenNearby.put(key(dim, canon), new LinkedHashMap<>(contents));
    }

    private static String key(String dim, BlockPos p) {
        return dim + "|" + p.getX() + "," + p.getY() + "," + p.getZ();
    }

    // ------------------------------------------------------------------------------------------------ the candidates

    /**
     * One container the builder may use.
     *
     * @param pos    the container (a double chest: the canonical half)
     * @param looked the builder has seen inside it; {@code seen} is what it held then
     */
    public record Candidate(BlockPos pos, ContainerKind kind, boolean marked, boolean looked, Map<String, Integer> seen) {
        public String label() {
            return kind.id.replace('_', ' ') + " at " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + (marked ? " (marked)" : "");
        }
    }

    /**
     * The containers to take from now: every marked one that is still a container (at any distance), and, with {@code useNearby}, every chest, barrel, ender chest
     * and shulker box within {@code radius} blocks of the player. {@code excluded}: cells of the schematic (and cells the owner ignored): never used, marked or not.
     * Found through the loaded chunks' block entities, so nothing is scanned block by block.
     */
    public synchronized List<Candidate> candidates(MinecraftClient mc, Set<BlockPos> excluded, boolean useNearby, int radius) {
        List<Candidate> out = new ArrayList<>();
        Set<BlockPos> seenPos = new java.util.HashSet<>();
        String dim = dimension(mc);
        for (Source m : marked) {
            if (!m.dim().equals(dim)) continue;
            BlockPos pos = new BlockPos(m.x(), m.y(), m.z());
            ContainerKind kind = ContainerKind.of(mc.world.getBlockState(pos));
            if (kind == null) {
                // an unloaded chunk reads as air: a marked container far away is still a source (what the file says it is); a loaded cell that holds no container
                // any more is gone (/sb source list says so)
                if (mc.world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)) continue;
                kind = ContainerKind.ofId(m.kind());
                if (kind == null) continue;
            }
            if (isExcluded(mc, pos, excluded)) continue;
            if (seenPos.add(pos)) out.add(new Candidate(pos, kind, true, m.looked(), m.seen()));
        }
        if (useNearby && mc.player != null) {
            BlockPos p = mc.player.getBlockPos();
            int r = Math.max(1, radius);
            for (int cx = (p.getX() - r) >> 4; cx <= (p.getX() + r) >> 4; cx++) {
                for (int cz = (p.getZ() - r) >> 4; cz <= (p.getZ() + r) >> 4; cz++) {
                    WorldChunk chunk = mc.world.getChunkManager().getWorldChunk(cx, cz);
                    if (chunk == null) continue;
                    for (Map.Entry<BlockPos, BlockEntity> e : chunk.getBlockEntities().entrySet()) {
                        BlockPos q = e.getKey();
                        if (Math.abs(q.getX() - p.getX()) > r || Math.abs(q.getY() - p.getY()) > r || Math.abs(q.getZ() - p.getZ()) > r) continue;
                        ContainerKind kind = ContainerKind.of(mc.world.getBlockState(q));
                        if (kind == null || kind == ContainerKind.TRAPPED_CHEST) continue; // a trapped chest only when the owner marked it
                        BlockPos canon = ContainerKind.canonical(mc.world, q);
                        if (isExcluded(mc, canon, excluded) || !seenPos.add(canon)) continue;
                        Map<String, Integer> seen = seenNearby.get(key(dim, canon));
                        out.add(new Candidate(canon, kind, false, seen != null, seen == null ? Map.of() : seen));
                    }
                }
            }
        }
        return out;
    }

    private static boolean isExcluded(MinecraftClient mc, BlockPos pos, Set<BlockPos> excluded) {
        if (excluded.contains(pos)) return true;
        BlockPos partner = ContainerKind.partnerOf(mc.world, pos);
        return partner != null && excluded.contains(partner);
    }
}
