package com.smartbuilder.execute;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ProgressCheckpointTest {
    private Progress progress(int count, String status, List<BlockPos> temps, List<String> pits) {
        return new Progress("key", "fixture", temps, count, status, pits);
    }

    @Test void ownershipAndStatusAreSavedImmediatelyWhileRedundantCountersAreBatched(@TempDir Path dir) throws Exception {
        var writer=new Progress.Checkpointer();
        var file=dir.resolve("progress.json");
        assertTrue(writer.save(progress(0,"running",List.of(),List.of()),file));
        for(int i=1;i<64;i++) assertFalse(writer.save(progress(i,"running",List.of(),List.of()),file));
        assertTrue(writer.save(progress(64,"running",List.of(),List.of()),file));
        var scaffold=List.of(new BlockPos(1,2,3));
        assertTrue(writer.save(progress(65,"running",scaffold,List.of()),file));
        assertEquals(scaffold,Progress.load(file,"key").temps());
        assertTrue(writer.save(progress(66,"running",List.of(),List.of("1,0,3,minecraft:dirt")),file));
        assertEquals(List.of("1,0,3,minecraft:dirt"),Progress.load(file,"key").pits());
        assertTrue(writer.save(progress(66,"paused",List.of(),List.of()),file));
        assertEquals("paused",Progress.load(file,"key").status());
        assertTrue(writer.save(progress(66,"done",List.of(),List.of()),file));
        assertEquals(66,Progress.load(file,"key").stepsDone());
    }

    @Test void aFailedOwnershipWriteIsRetriedAndASeparateFileIsNeverSkipped(@TempDir Path dir) throws Exception {
        var writer=new Progress.Checkpointer();
        var blocked=dir.resolve("blocked");
        Files.writeString(blocked,"a file cannot be the parent directory");
        var next=progress(1,"running",List.of(new BlockPos(1,2,3)),List.of());
        assertThrows(java.io.IOException.class,()->writer.save(next,blocked.resolve("progress.json")));
        var file=dir.resolve("progress.json");
        assertTrue(writer.save(next,file));
        assertTrue(writer.save(next,dir.resolve("other.json")));
        assertEquals(next.temps(),Progress.load(file,"key").temps());
    }
}
