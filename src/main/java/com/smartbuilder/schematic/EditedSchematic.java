package com.smartbuilder.schematic;

import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.selection.AreaSelection;
import fi.dy.masa.litematica.selection.Box;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;

/** A new, baked placement: rotations/mirrors have already been applied by the schematic world reader.
 * API source: Litematica 0.19.61 LitematicaSchematic.createEmptySchematic/writeToFile/createFromFile,
 * LitematicaBlockStateContainer.get/set. Never mutates the loaded schematic. */
public final class EditedSchematic {
    private EditedSchematic() { }
    public static Path save(TargetSet intended, Path file, boolean overwrite) throws IOException {
        if (intended.unloadedChunks() > 0 || intended.litematicaBusy()) {
            throw new IOException("Load the whole schematic in Litematica and wait for it to finish before saving.");
        }
        if (intended.blocks().isEmpty()) throw new IOException("Nothing selected to save.");
        if (!file.getFileName().toString().endsWith(".litematic")) throw new IOException("Choose a .litematic file.");
        if (Files.exists(file) && !overwrite) throw new IOException("File exists. Choose Overwrite explicitly.");
        BlockPos lo = intended.min(), hi = intended.max(), size = hi.subtract(lo).add(1,1,1);
        long volume = (long)size.getX()*size.getY()*size.getZ();
        if (volume > 16_000_000) throw new IOException("Selected box is too large to export safely. Select a smaller part.");
        AreaSelection area = new AreaSelection(); area.setName(file.getFileName().toString());
        area.setExplicitOrigin(BlockPos.ORIGIN);
        BlockPos origin=com.smartbuilder.filter.FilteredTargets.origin(intended);
        if(origin==null) origin=lo;
        BlockPos offset=lo.subtract(origin);
        area.addSubRegionBox(new Box(offset,hi.subtract(origin),"edited"),true);
        LitematicaSchematic schematic = LitematicaSchematic.createEmptySchematic(area, "SmartBuilder");
        if (schematic == null) throw new IOException("Litematica could not create the edited schematic.");
        var container = schematic.getSubRegionContainer("edited");
        Map<BlockPos, BlockState> expected = new HashMap<>();
        for (TargetBlock b : intended.blocks()) {
            BlockPos p = b.pos().subtract(lo); expected.put(p, b.state());
            container.set(p.getX(),p.getY(),p.getZ(), b.state());
        }
        // Litematica 0.19.61 SchematicMetadata setters keep its file browser's counts truthful.
        schematic.getMetadata().setTotalBlocks(expected.size());
        schematic.getMetadata().setTimeCreated(System.currentTimeMillis());
        schematic.getMetadata().setTimeModifiedToNow();
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path staging = Files.createTempDirectory(file.toAbsolutePath().getParent(), ".smartbuilder-edit-");
        Path tmp = staging.resolve("verified.litematic");
        try {
            if (!schematic.writeToFile(staging.toFile(), tmp.getFileName().toString(), false)) throw new IOException("Litematica could not write the file.");
            LitematicaSchematic loaded = LitematicaSchematic.createFromFile(staging.toFile(), tmp.getFileName().toString());
            if (loaded == null) throw new IOException("Saved file could not be reloaded.");
            var read = loaded.getSubRegionContainer("edited");
            if (read == null || !size.equals(loaded.getAreaSize("edited")) || !offset.equals(loaded.getSubRegionPosition("edited"))) throw new IOException("Saved region size changed.");
            // Compare air too: a missing/extra palette entry must not pass verification.
            for (int y=0;y<size.getY();y++) for (int z=0;z<size.getZ();z++) for (int x=0;x<size.getX();x++) {
                BlockPos p = new BlockPos(x,y,z);
                if (!read.get(x,y,z).equals(expected.getOrDefault(p, Blocks.AIR.getDefaultState()))) throw new IOException("Saved state differs at " + p.toShortString());
            }
            if (Files.exists(file)) Files.copy(file, file.resolveSibling(file.getFileName()+".backup-"+System.currentTimeMillis()), StandardCopyOption.COPY_ATTRIBUTES);
            if (overwrite) Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING); else Files.move(tmp,file);
            return file;
        } finally { Files.deleteIfExists(tmp); Files.deleteIfExists(staging); }
    }
}
