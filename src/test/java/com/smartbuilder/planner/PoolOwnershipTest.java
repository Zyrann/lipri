package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class PoolOwnershipTest {
    @TempDir Path directory;
    @Test void aClearedSlimePoolCanBeRediscoveredOnlyAfterItsFootprintIsKnownEmpty() throws Exception {
        Pos origin = new Pos(78, -60, 6005);
        var layout = RefillPoolPlan.at(origin);
        var owned = new java.util.LinkedHashMap<Pos, String>();
        for (Pos wall : layout.walls()) owned.put(wall, "minecraft:dirt");
        Path file = directory.resolve("slime-pool.json");
        PoolOwnership.save(file, new PoolOwnership.Saved("slime", origin, "BUILDING", owned));
        var saved = PoolOwnership.load(file, "slime");
        assertTrue(saved.confirmedGone(pos -> true));
        assertFalse(saved.confirmedGone(pos -> !pos.equals(layout.walls().getFirst())), "live or unloaded wall");
        assertFalse(saved.confirmedGone(pos -> !pos.equals(layout.water().getFirst())), "remaining or unloaded seed cell");
    }

    @Test void ownershipSurvivesReloadButAnotherWorldOrPlacementCannotClaimIt() throws Exception {
        Pos origin = new Pos(10, 1, -30), wall = origin.offset(-1, 0, 0);
        Path file = directory.resolve("pool.json");
        var saved = new PoolOwnership.Saved("world-A:placement", origin, "READY", Map.of(wall, "minecraft:dirt"));
        PoolOwnership.save(file, saved);
        assertEquals(saved, PoolOwnership.load(file, saved.key()));
        assertNull(PoolOwnership.load(file, "world-B:placement"));
        assertNull(PoolOwnership.load(file, "world-A:another-placement"));
    }
    @Test void originalGroundAndUnrelatedCoordinatesCannotBecomeOwned() throws Exception {
        Path file = directory.resolve("pool.json");
        Pos origin = new Pos(0, 1, 0);
        PoolOwnership.save(file, new PoolOwnership.Saved("same", origin, "READY", Map.of(origin.offset(0, -1, 0), "minecraft:dirt")));
        assertNull(PoolOwnership.load(file, "same"));
        PoolOwnership.save(file, new PoolOwnership.Saved("same", origin, "READY", Map.of(new Pos(90, 1, 90), "minecraft:dirt")));
        assertNull(PoolOwnership.load(file, "same"));
    }
}
