package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.Redstone;
import com.smartbuilder.planner.Redstone.Kind;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The power-model audit against the game's own block registry (PLANNER.md "Power-sensitive blocks"). Every block of Minecraft 1.21.1 whose class reads
 * {@code isReceivingRedstonePower} to change its OWN state is a receiver of the model, under the kind this table says; no other block is. The table is the
 * audit: a block that the mapper forgets (or that a registry entry adds) fails here, naming the block.
 */
class PowerAuditTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    private static Kind kindOf(Block b) {
        return BlockRulesMapper.redstoneOf(b.getDefaultState()).kind();
    }

    private static String id(Block b) {
        return Registries.BLOCK.getId(b).getPath();
    }

    /** The audited kind of a block id, or null when the audit does not list it as power-sensitive. */
    private static Kind audited(String id) {
        if (id.equals("hopper")) return Kind.HOPPER;
        if (id.equals("powered_rail")) return Kind.POWERED_RAIL;
        if (id.equals("activator_rail")) return Kind.ACTIVATOR_RAIL;
        if (id.endsWith("_door")) return Kind.DOOR;
        if (id.endsWith("_trapdoor")) return Kind.TRAPDOOR;
        if (id.endsWith("_fence_gate")) return Kind.FENCE_GATE;
        if (id.equals("note_block")) return Kind.NOTE_BLOCK;
        if (id.equals("bell")) return Kind.BELL;
        if (id.equals("redstone_lamp")) return Kind.LAMP;
        if (id.endsWith("copper_bulb")) return Kind.COPPER_BULB;
        if ((id.endsWith("_head") && !id.equals("piston_head")) || id.endsWith("_skull")) return Kind.SKULL;
        return null;
    }

    @Test
    void everyReceiverOfTheGameIsMappedUnderItsKindAndNothingElseIs() {
        Map<String, String> wrong = new TreeMap<>();
        int receivers = 0;
        for (Block b : Registries.BLOCK) {
            String id = id(b);
            Kind want = audited(id);
            Kind have = kindOf(b);
            if (want != null) {
                receivers++;
                if (have != want) wrong.put(id, "audit says " + want + ", the mapper says " + have);
            } else if (Redstone.of(have, null).isReceiver()) {
                wrong.put(id, "the mapper makes it a " + have + " but the audit does not list it");
            }
        }
        assertTrue(wrong.isEmpty(), wrong.toString());
        // a sanity floor so that the patterns above cannot silently match nothing (doors, trapdoors, gates, skulls, bulbs, rails, hopper, lamp, note block, bell)
        System.out.println("POWER AUDIT: " + receivers + " receiver blocks in the 1.21.1 registry");
        assertTrue(receivers >= 70, "only " + receivers + " receiver blocks found - the name patterns of the audit match too little");
    }

    @Test
    void theNamedExamplesOfTheOwnersListAreAllThere() {
        assertEquals(Kind.HOPPER, kindOf(Blocks.HOPPER));
        assertEquals(Kind.POWERED_RAIL, kindOf(Blocks.POWERED_RAIL));
        assertEquals(Kind.ACTIVATOR_RAIL, kindOf(Blocks.ACTIVATOR_RAIL));
        assertEquals(Kind.DOOR, kindOf(Blocks.OAK_DOOR));
        assertEquals(Kind.DOOR, kindOf(Blocks.IRON_DOOR));
        assertEquals(Kind.TRAPDOOR, kindOf(Blocks.IRON_TRAPDOOR));
        assertEquals(Kind.FENCE_GATE, kindOf(Blocks.CRIMSON_FENCE_GATE));
        assertEquals(Kind.NOTE_BLOCK, kindOf(Blocks.NOTE_BLOCK));
        assertEquals(Kind.BELL, kindOf(Blocks.BELL));
        assertEquals(Kind.LAMP, kindOf(Blocks.REDSTONE_LAMP));
        assertEquals(Kind.COPPER_BULB, kindOf(Blocks.COPPER_BULB));
        assertEquals(Kind.COPPER_BULB, kindOf(Blocks.WAXED_OXIDIZED_COPPER_BULB));
        assertEquals(Kind.SKULL, kindOf(Blocks.DRAGON_HEAD));
        assertEquals(Kind.SKULL, kindOf(Blocks.PIGLIN_WALL_HEAD));
        // machines and sources keep their kinds
        assertEquals(Kind.PISTON, kindOf(Blocks.STICKY_PISTON));
        assertEquals(Kind.DISPENSER, kindOf(Blocks.DROPPER));
        assertEquals(Kind.CRAFTER, kindOf(Blocks.CRAFTER));
        assertEquals(Kind.TNT, kindOf(Blocks.TNT));
        assertEquals(Kind.SOURCE, kindOf(Blocks.DETECTOR_RAIL), "a detector rail gives power; it takes none");
        assertEquals(Kind.SOURCE, kindOf(Blocks.SCULK_SENSOR));
        assertEquals(Kind.SOURCE, kindOf(Blocks.CALIBRATED_SCULK_SENSOR));
        assertEquals(Kind.SOURCE, kindOf(Blocks.DAYLIGHT_DETECTOR));
        assertEquals(Kind.OBSERVER, kindOf(Blocks.OBSERVER));
    }

    @Test
    void theConductorsAreTheOpaqueFullCubes() {
        // the lamp and the note block are full opaque cubes (they pass strong power on); the copper bulb (the game says so: its settings make it no
        // conductor), a hopper, a door and a rail are not
        List<String> conductors = new ArrayList<>();
        for (Block b : new Block[]{Blocks.REDSTONE_LAMP, Blocks.NOTE_BLOCK, Blocks.COPPER_BULB, Blocks.HOPPER, Blocks.OAK_DOOR, Blocks.POWERED_RAIL, Blocks.BELL}) {
            if (BlockRulesMapper.redstoneOf(b.getDefaultState()).conductor()) conductors.add(id(b));
        }
        assertEquals(List.of("redstone_lamp", "note_block"), conductors);
    }
}
