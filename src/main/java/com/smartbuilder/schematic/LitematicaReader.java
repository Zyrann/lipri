package com.smartbuilder.schematic;

import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement.RequiredEnabled;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.world.ChunkManagerSchematic;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Reads the target blocks of the schematic(s) currently placed in Litematica.
 *
 * <h3>Litematica API used (source: sakura-ryoko/litematica, branch LTS/1.21 = version 0.19.61, the owner's jar;
 * read and cited class by class before writing this)</h3>
 * <ul>
 *   <li>{@code fi.dy.masa.litematica.data.DataManager#getSchematicPlacementManager()} - static; the manager of all placements.</li>
 *   <li>{@code fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager#getAllSchematicsPlacements()} - every
 *       loaded placement; {@code #getSelectedSchematicPlacement()} - the one selected in the GUI (nullable);
 *       {@code #hasQueuedChunks()} - chunks still waiting to be written into the schematic world.</li>
 *   <li>{@code fi.dy.masa.litematica.schematic.placement.SchematicPlacement}: {@code #isEnabled()}, {@code #getName()},
 *       {@code #getSchematicFile()}, {@code #getOrigin()}, {@code #getRotation()}, {@code #getMirror()},
 *       {@code #getSubRegionCount()}, {@code #getEnabledRelativeSubRegionPlacements()} and
 *       {@code #getSubRegionBoxes(RequiredEnabled.PLACEMENT_ENABLED)} - the world-space box of every ENABLED sub-region
 *       (already transformed by the placement's origin, rotation and mirror).</li>
 *   <li>{@code fi.dy.masa.litematica.world.SchematicWorldHandler#getSchematicWorld()} - static; the {@code WorldSchematic}
 *       (a {@code World}) that holds the blocks Litematica renders. Nullable until a world is joined.</li>
 *   <li>{@code fi.dy.masa.litematica.world.WorldSchematic#getBlockState(BlockPos)} (inherited from {@code World}) and
 *       {@code WorldSchematic#getChunkProvider()} -> {@code ChunkManagerSchematic#isChunkLoaded(int,int)}.</li>
 *   <li>{@code fi.dy.masa.litematica.config.Configs.Generic.LOAD_ENTIRE_SCHEMATICS} - "loadEntireSchematics" option.</li>
 * </ul>
 *
 * <h3>WHY the schematic world and not the .litematic file</h3>
 * {@code SchematicPlacementManager#processQueuedChunks} fills the schematic world through
 * {@code SchematicPlacingUtils#placeToWorldWithinChunk}/{@code #placeBlocksWithinChunk}. That code (a) skips
 * disabled sub-regions and STRUCTURE_VOID, (b) applies the placement's mirror, the sub-region's mirror and the combined
 * rotation to every BlockState ({@code state.mirror(..)}, {@code state.rotate(..)}), and (c) forces the paste-layer
 * behaviour to ALL for the schematic world, so Litematica's render-layer range never hides blocks from us. Reading
 * the schematic world therefore gives exactly the states Litematica shows, for every format Litematica can load, and
 * we never re-implement its rotation/mirror math (a mistake of the old attempt, see LESSONS.md).
 *
 * <h3>Known limitation</h3>
 * The schematic world only contains chunks that are loaded in the real world near the player, unless Litematica's
 * "loadEntireSchematics" option is on. {@link ChunkManagerSchematic#getChunk} returns a blank (all-air) chunk for
 * chunks that are not loaded, so we check {@code isChunkLoaded} per chunk and report how many were skipped instead of
 * silently treating them as air.
 */
public final class LitematicaReader {
    /** Litematica 0.19.61 SchematicPlacement.getSchematicFile: only the selected file can be explicitly overwritten. */
    public static File selectedFile() {
        var placement = DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement();
        return placement == null ? null : placement.getSchematicFile();
    }
    private LitematicaReader() {
    }

    /**
     * Reads the targets of the chosen placement(s). Must be called on the game's main thread.
     *
     * @throws SchematicReadException with a plain-English reason if there is nothing to read
     */
    public static TargetSet read(PlacementChoice choice) throws SchematicReadException {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null) {
            throw new SchematicReadException("You are not in a world. Join a world first, then load your schematic in Litematica.");
        }

        WorldSchematic schematicWorld = SchematicWorldHandler.getSchematicWorld();
        if (schematicWorld == null) {
            throw new SchematicReadException("Litematica's schematic world is not ready yet. Wait a second and try again.");
        }

        SchematicPlacementManager manager = DataManager.getSchematicPlacementManager();
        List<SchematicPlacement> all = manager.getAllSchematicsPlacements();
        if (all.isEmpty()) {
            throw new SchematicReadException("Litematica has no schematic placement. Load a schematic in Litematica first "
                + "(default key: M, then 'Load Schematics') and place it in the world.");
        }

        SchematicPlacement selected = manager.getSelectedSchematicPlacement();
        List<SchematicPlacement> used = choosePlacements(all, selected, choice);
        if (used.isEmpty()) {
            throw new SchematicReadException("Litematica has " + all.size() + " placement(s), but none is enabled. "
                + "Enable one in Litematica (M, then 'Loaded Schematics' or 'Schematic Placements').");
        }

        ChunkManagerSchematic chunks = schematicWorld.getChunkProvider();
        Long2ObjectOpenHashMap<BlockState> found = new Long2ObjectOpenHashMap<>();
        LongOpenHashSet touchedChunks = new LongOpenHashSet();
        LongOpenHashSet unloadedChunks = new LongOpenHashSet();
        List<PlacementInfo> infos = new ArrayList<>();
        List<TargetSet.BuildBox> boxes = new ArrayList<>();

        for (SchematicPlacement placement : used) {
            infos.add(describe(placement, placement == selected));
            for (Box box : placement.getSubRegionBoxes(RequiredEnabled.PLACEMENT_ENABLED).values()) {
                readBox(schematicWorld, chunks, box, found, touchedChunks, unloadedChunks);
                TargetSet.BuildBox b = boxOf(schematicWorld, box);
                if (b != null) boxes.add(b);
            }
        }

        List<TargetBlock> blocks = new ArrayList<>(found.size());
        for (Long2ObjectOpenHashMap.Entry<BlockState> entry : found.long2ObjectEntrySet()) {
            blocks.add(new TargetBlock(BlockPos.fromLong(entry.getLongKey()), entry.getValue()));
        }
        // Deterministic order (bottom layer first, then z, then x): the same schematic always gives the same file.
        blocks.sort(Comparator.comparingInt((TargetBlock t) -> t.pos().getY())
            .thenComparingInt(t -> t.pos().getZ())
            .thenComparingInt(t -> t.pos().getX()));

        BlockPos min = null;
        BlockPos max = null;
        if (!blocks.isEmpty()) {
            int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
            int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
            for (TargetBlock t : blocks) {
                BlockPos p = t.pos();
                x0 = Math.min(x0, p.getX()); y0 = Math.min(y0, p.getY()); z0 = Math.min(z0, p.getZ());
                x1 = Math.max(x1, p.getX()); y1 = Math.max(y1, p.getY()); z1 = Math.max(z1, p.getZ());
            }
            min = new BlockPos(x0, y0, z0);
            max = new BlockPos(x1, y1, z1);
        }

        return new TargetSet(blocks, min, max, infos, touchedChunks.size(), unloadedChunks.size(),
            Configs.Generic.LOAD_ENTIRE_SCHEMATICS.getBooleanValue(), manager.hasQueuedChunks(), boxes, null, null);
    }

    /**
     * The box of one enabled sub-region in world coordinates (both corners inclusive), clamped to the dimension's height: "Clear area FULL"
     * makes every cell of it that the schematic marks as air empty (Stage 5). Litematica's own {@code Box#getPos1 / getPos2} give the corners
     * in either order.
     */
    private static TargetSet.BuildBox boxOf(WorldSchematic world, Box box) {
        BlockPos p1 = box.getPos1(), p2 = box.getPos2();
        if (p1 == null || p2 == null) return null;
        int minY = Math.max(Math.min(p1.getY(), p2.getY()), world.getBottomY());
        int maxY = Math.min(Math.max(p1.getY(), p2.getY()), world.getTopY() - 1);
        if (minY > maxY) return null;
        return new TargetSet.BuildBox(new BlockPos(Math.min(p1.getX(), p2.getX()), minY, Math.min(p1.getZ(), p2.getZ())),
            new BlockPos(Math.max(p1.getX(), p2.getX()), maxY, Math.max(p1.getZ(), p2.getZ())));
    }

    /**
     * A cheap fingerprint of "what {@link #read} would return": which placements are used, where they are, how they are
     * turned/mirrored, which sub-regions are enabled, how many schematic chunks are loaded, and whether Litematica is
     * still loading. The debug render compares it every half second and only re-reads the (possibly huge) schematic when
     * it changes. Returns 0 when Litematica has nothing to read yet.
     */
    public static long signature(PlacementChoice choice) {
        if (MinecraftClient.getInstance().world == null) return 0L;
        WorldSchematic schematicWorld = SchematicWorldHandler.getSchematicWorld();
        if (schematicWorld == null) return 0L;

        SchematicPlacementManager manager = DataManager.getSchematicPlacementManager();
        List<SchematicPlacement> used = choosePlacements(manager.getAllSchematicsPlacements(), manager.getSelectedSchematicPlacement(), choice);

        long h = 1125899906842597L;
        h = 31 * h + used.size();
        for (SchematicPlacement placement : used) {
            h = 31 * h + placement.getHashId().hashCode();
            h = 31 * h + placement.getOrigin().asLong();
            h = 31 * h + placement.getRotation().ordinal();
            h = 31 * h + placement.getMirror().ordinal();
            for (var region : placement.getEnabledRelativeSubRegionPlacements().values()) {
                h = 31 * h + region.getName().hashCode();
                h = 31 * h + region.getPos().asLong();
                h = 31 * h + region.getRotation().ordinal();
                h = 31 * h + region.getMirror().ordinal();
            }
        }
        h = 31 * h + schematicWorld.getChunkProvider().getLoadedChunkCount();
        h = 31 * h + (manager.hasQueuedChunks() ? 1 : 0);
        return h;
    }

    /**
     * Which placements to read: the selected one if it is enabled (SELECTED_OR_ALL), otherwise every enabled placement.
     * Disabled placements are never read.
     */
    static List<SchematicPlacement> choosePlacements(List<SchematicPlacement> all, SchematicPlacement selected, PlacementChoice choice) {
        if (choice == PlacementChoice.SELECTED_OR_ALL && selected != null && selected.isEnabled()) {
            return List.of(selected);
        }
        List<SchematicPlacement> enabled = new ArrayList<>();
        for (SchematicPlacement placement : all) {
            if (placement.isEnabled()) enabled.add(placement);
        }
        return enabled;
    }

    private static PlacementInfo describe(SchematicPlacement placement, boolean selected) {
        File file = placement.getSchematicFile();
        return new PlacementInfo(
            placement.getName(),
            file == null ? null : file.getName(),
            placement.getOrigin(),
            placement.getRotation(),
            placement.getMirror(),
            placement.getEnabledRelativeSubRegionPlacements().size(),
            placement.getSubRegionCount(),
            selected);
    }

    /**
     * Copies every non-air block of one sub-region box out of the schematic world. Works chunk by chunk so that
     * "is this chunk loaded" is asked once per chunk, not once per block.
     */
    private static void readBox(WorldSchematic world, ChunkManagerSchematic chunks, Box box,
                                Long2ObjectOpenHashMap<BlockState> found, LongOpenHashSet touched, LongOpenHashSet unloaded) {
        BlockPos p1 = box.getPos1();
        BlockPos p2 = box.getPos2();
        if (p1 == null || p2 == null) return;

        int minX = Math.min(p1.getX(), p2.getX());
        int maxX = Math.max(p1.getX(), p2.getX());
        int minZ = Math.min(p1.getZ(), p2.getZ());
        int maxZ = Math.max(p1.getZ(), p2.getZ());
        // The schematic world only has blocks inside the dimension's height range.
        int minY = Math.max(Math.min(p1.getY(), p2.getY()), world.getBottomY());
        int maxY = Math.min(Math.max(p1.getY(), p2.getY()), world.getTopY() - 1);

        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                long chunkKey = ChunkPos.toLong(cx, cz);
                touched.add(chunkKey);
                if (!chunks.isChunkLoaded(cx, cz)) {
                    unloaded.add(chunkKey);
                    continue;
                }
                int x0 = Math.max(minX, cx << 4);
                int x1 = Math.min(maxX, (cx << 4) + 15);
                int z0 = Math.max(minZ, cz << 4);
                int z1 = Math.min(maxZ, (cz << 4) + 15);
                for (int y = minY; y <= maxY; y++) {
                    for (int z = z0; z <= z1; z++) {
                        for (int x = x0; x <= x1; x++) {
                            pos.set(x, y, z);
                            BlockState state = world.getBlockState(pos);
                            if (state.isAir()) continue; // air, cave air, void air: nothing to build
                            found.put(pos.asLong(), state);
                        }
                    }
                }
            }
        }
    }
}
