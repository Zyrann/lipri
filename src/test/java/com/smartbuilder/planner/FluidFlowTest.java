package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CLAUDE.md Stage 5 task 4 (fluid safety guard): {@link FluidFlow} is pure Java on purpose, so the exact rule ("spreads 7 / 3, blocked
 * only by a face that fully covers the side, falling resets the range") is provable without the game, the same way {@link OutlineLosTest}
 * proves line of sight. {@link #brewerTrapdoorLeaksThroughItsOwnOpenPanelAndTheOpenSideOfTheRoom} reproduces LESSONS.md S5-5 exactly
 * from the real shapes (the trapdoor's own NORTH_SHAPE, read from TrapdoorBlock's bytecode: a full square on the SOUTH face of its cell,
 * empty everywhere else) rather than from the litematic file, so it runs with no schematic loaded at all.
 */
class FluidFlowTest {

    /** A fully open room: every cell is air (empty outline, fillable) until a test puts something in it. */
    private static final class Room implements FluidFlow.Cells {
        final int minX, minY, minZ, maxX, maxY, maxZ;
        final Map<Long, Outline> outlines = new HashMap<>();
        final Set<Long> fluidExpected = new HashSet<>();
        /** Cells fluid can never flow into (a solid block, a hopper, a chest...): everything not listed here is fillable. */
        final Set<Long> blocked = new HashSet<>();

        Room(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
        }

        private static long key(int x, int y, int z) {
            return (((long) x & 0x1FFFFF) << 42) | (((long) y & 0xFFFFF) << 21) | ((long) z & 0x1FFFFF);
        }

        Room solid(int x, int y, int z) {
            outlines.put(key(x, y, z), Outline.FULL);
            blocked.add(key(x, y, z));
            return this;
        }

        /** A block with a partial shape that fluid CAN flow into (a slab, a trapdoor, a stair: waterloggable; or a torch-like thin block). */
        Room shape(int x, int y, int z, Outline o) {
            outlines.put(key(x, y, z), o);
            return this;
        }

        /** A block with a partial shape that fluid can NEVER flow into (a hopper, a chest, a cauldron: solid, not waterloggable). */
        Room solidShape(int x, int y, int z, Outline o) {
            outlines.put(key(x, y, z), o);
            blocked.add(key(x, y, z));
            return this;
        }

        Room fluidTarget(int x, int y, int z) {
            fluidExpected.add(key(x, y, z));
            return this;
        }

        @Override
        public boolean in(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        @Override
        public Outline outlineAt(int x, int y, int z) {
            return outlines.getOrDefault(key(x, y, z), Outline.EMPTY);
        }

        @Override
        public boolean fluidExpected(int x, int y, int z) {
            return fluidExpected.contains(key(x, y, z));
        }

        @Override
        public boolean fillable(int x, int y, int z) {
            return !blocked.contains(key(x, y, z));
        }
    }

    private static final Predicate<Pos> NOWHERE_IS_INSIDE = p -> false;

    // ------------------------------------------------------------------------------------------------ isSideFull

    @Test
    void aFullCubeCoversEveryFaceAnEmptyOutlineCoversNone() {
        for (Face f : Face.ALL) {
            assertTrue(FluidFlow.isSideFull(Outline.FULL, f), f.toString());
            assertFalse(FluidFlow.isSideFull(Outline.EMPTY, f), f.toString());
        }
    }

    @Test
    void aBottomSlabCoversItsOwnBottomButNotItsTop() {
        Outline slab = Outline.of(0, 0, 0, 1, 0.5, 1);
        assertTrue(FluidFlow.isSideFull(slab, Face.DOWN));
        assertFalse(FluidFlow.isSideFull(slab, Face.UP));
        for (Face f : Face.HORIZONTAL) assertFalse(FluidFlow.isSideFull(slab, f), f + " is only half height");
    }

    /** TrapdoorBlock's own NORTH_SHAPE (LESSONS.md S5-5): createCuboidShape(0,0,13,16,16,16) - a full 16x16 square, but only from z=13 to
     * z=16 (the SOUTH edge of the cell): full x, full y, thin z. Facing=north puts the panel against the SOUTH face when open. */
    @Test
    void anOpenTrapdoorCoversOnlyTheFaceItsThinPanelReaches() {
        Outline openNorthFacing = Outline.of(0, 0, 13.0 / 16, 1, 1, 1);
        assertTrue(FluidFlow.isSideFull(openNorthFacing, Face.SOUTH));
        assertFalse(FluidFlow.isSideFull(openNorthFacing, Face.NORTH));
        assertFalse(FluidFlow.isSideFull(openNorthFacing, Face.UP));
        assertFalse(FluidFlow.isSideFull(openNorthFacing, Face.DOWN));
        assertFalse(FluidFlow.isSideFull(openNorthFacing, Face.EAST));
        assertFalse(FluidFlow.isSideFull(openNorthFacing, Face.WEST));
    }

    @Test
    void aFenceIsTooThinToCoverAnySide() {
        // a fence post: a thin column through the middle of the cell, nowhere near any of the 6 faces
        Outline fence = Outline.of(0.375, 0, 0.375, 0.625, 1.5, 0.625);
        for (Face f : Face.ALL) assertFalse(FluidFlow.isSideFull(fence, f), f.toString());
    }

    /** Vanilla's VoxelShapes.adjacentSidesCoverSquare: the two blocks' own faces TOGETHER must cover the square, not each one alone. */
    @Test
    void twoHalfHeightFacesSideBySideTogetherSealAGapNeitherSealsAlone() {
        Outline bottomSlab = Outline.of(0, 0, 0, 1, 0.5, 1);
        Outline topSlab = Outline.of(0, 0.5, 0, 1, 1, 1);
        assertFalse(FluidFlow.isSideFull(bottomSlab, Face.EAST));
        assertFalse(FluidFlow.isSideFull(topSlab, Face.WEST));
        assertTrue(FluidFlow.sidesCover(bottomSlab, Face.EAST, topSlab, Face.WEST));
        assertFalse(FluidFlow.sidesCover(bottomSlab, Face.EAST, bottomSlab, Face.WEST), "two bottom halves still leave the top half open");
    }

    // ------------------------------------------------------------------------------------------------ simulate: safe cases

    /** LESSONS.md S5-7: the first version treated a hopper's open-looking funnel as a way in and reported the hopper cell as an escape. */
    @Test
    void waterNeverEntersACellThatCannotBeFilledWhateverShapeItsFacesHave() {
        Room room = new Room(-3, -3, -3, 3, 3, 3);
        room.solid(0, 0, -1);
        room.solid(0, 0, 1);
        room.solid(1, 0, 0);
        room.solid(-1, 0, 0);
        room.solidShape(0, -1, 0, Outline.of(0.125, 0, 0.125, 0.875, 1, 0.875)); // a chest-like block inset 2 px: no face is full
        FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, NOWHERE_IS_INSIDE);
        assertTrue(r.safe(), r.escapes().toString());
        assertEquals(1, r.reached().size(), "nothing but the source cell itself is ever reached");
    }

    @Test
    void twoHalvesOfDifferentBlocksSealTheOpenSideOfAWaterloggedSlab() {
        Room room = new Room(-3, -3, -3, 3, 3, 3);
        room.shape(0, 0, 0, Outline.of(0, 0, 0, 1, 0.5, 1)); // the waterlogged bottom slab itself
        room.solid(0, -1, 0);
        room.solid(0, 0, -1);
        room.solid(0, 0, 1);
        room.solid(-1, 0, 0);
        room.shape(1, 0, 0, Outline.of(0, 0.5, 0, 1, 1, 1)); // a top slab (waterloggable, so fillable) against its east side
        FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, NOWHERE_IS_INSIDE);
        assertTrue(r.safe(), r.escapes().toString());
        assertEquals(1, r.reached().size(), r.reached().toString());
    }

    @Test
    void theSameSlabWithNothingAgainstItsEastSideLeaks() {
        Room room = new Room(-3, -3, -3, 3, 3, 3);
        room.shape(0, 0, 0, Outline.of(0, 0, 0, 1, 0.5, 1));
        room.solid(0, -1, 0);
        room.solid(0, 0, -1);
        room.solid(0, 0, 1);
        room.solid(-1, 0, 0);
        FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, NOWHERE_IS_INSIDE);
        assertFalse(r.safe());
        assertTrue(r.escapes().stream().anyMatch(e -> e.pos().equals(new Pos(1, 0, 0))), r.escapes().toString());
    }

    /** The owner's lever: a thin block with no collision is washed away by water, so reaching its cell is an escape. */
    @Test
    void waterReachingATorchOrLeverCellIsAnEscape() {
        Room room = new Room(-3, -3, -3, 3, 3, 3);
        room.solid(0, -1, 0);
        room.solid(0, 0, -1);
        room.solid(0, 0, 1);
        room.solid(-1, 0, 0);
        room.shape(1, 0, 0, Outline.of(0.375, 0, 0.375, 0.625, 0.625, 0.625)); // a torch-like post: fillable
        room.solid(1, -1, 0);
        FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, NOWHERE_IS_INSIDE);
        assertFalse(r.safe());
        assertTrue(r.escapes().stream().anyMatch(e -> e.pos().equals(new Pos(1, 0, 0))), r.escapes().toString());
    }

    /** An open fall through a big room re-spreads at every floor the whole way down: the exploration is capped, not unbounded. */
    @Test
    void anOpenFallThroughAHugeRoomStopsAtTheExplorationCap() {
        Room room = new Room(-40, -40, -40, 40, 40, 40);
        FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, NOWHERE_IS_INSIDE);
        assertFalse(r.safe());
        assertTrue(r.reached().size() <= 4200, "explored " + r.reached().size());
    }

    @Test
    void aSourceSealedOnAllSidesEscapesNowhere() {
        Room room = new Room(-3, -3, -3, 3, 3, 3);
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    if (x == 0 && y == 0 && z == 0) continue; // the source cell itself
                    if (Math.abs(x) == 1 || Math.abs(y) == 1 || Math.abs(z) == 1) room.solid(x, y, z);
                }
            }
        }
        // a 1-cell sealed room around the source (walls at |x|,|y|,|z| == 1): every neighbour is solid on the side facing the source
        FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, NOWHERE_IS_INSIDE);
        assertTrue(r.safe(), r.escapes().toString());
    }

    @Test
    void waterReachingAnotherCellTheSchematicAlsoWantsFluidInIsNotAnEscape() {
        Room room = new Room(-2, -2, -2, 2, 2, 2);
        room.solid(0, -1, 0); // floor under the source, so it spreads sideways instead of falling forever
        room.solid(1, -1, 0);
        room.fluidTarget(1, 0, 0); // the schematic's own stream continues here - reaching it is by design
        // everything else around is left open (air / no shape = Outline.EMPTY = never blocks), so without the exception this would
        // escape in every other direction too; keep the room small and let the test only care about the (1,0,0) cell specifically
        FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, NOWHERE_IS_INSIDE);
        assertTrue(r.escapes().stream().noneMatch(e -> e.pos().equals(new Pos(1, 0, 0))), r.escapes().toString());
    }

    // ------------------------------------------------------------------------------------------------ simulate: escapes

    @Test
    void waterWithOneOpenSideEscapesThroughIt() {
        Room room = new Room(-3, -3, -3, 3, 3, 3);
        room.solid(0, -1, 0); // floor: no falling
        room.solid(0, 0, -1); // north wall
        room.solid(0, 0, 1);  // south wall
        room.solid(1, 0, 0);  // east wall
        // west (-1, 0, 0) is left open on purpose
        FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, NOWHERE_IS_INSIDE);
        assertFalse(r.safe());
        assertTrue(r.escapes().stream().anyMatch(e -> e.pos().equals(new Pos(-1, 0, 0))), r.escapes().toString());
    }

    @Test
    void waterFallsThroughAGapInTheFloorAndReportsWhereItLands() {
        Room room = new Room(-2, -5, -2, 2, 2, 2);
        room.solid(0, 0, -1);
        room.solid(0, 0, 1);
        room.solid(1, 0, 0);
        room.solid(-1, 0, 0);
        // no floor under the source at all: it falls all the way to the bottom of the checked window and escapes there
        FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, NOWHERE_IS_INSIDE);
        assertFalse(r.safe());
        assertTrue(r.escapes().stream().anyMatch(e -> e.pos().y() < -4), r.escapes().toString());
    }

    @Test
    void escapingOutsideTheCheckedWindowIsAlwaysUnsafe() {
        Room room = new Room(-1, -1, -1, 1, 1, 1); // a tiny window: the source's own neighbours are already the edge
        FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, NOWHERE_IS_INSIDE);
        assertFalse(r.safe());
    }

    @Test
    void insideVsOutsideTheSchematicBoxIsReportedFromThePredicateGiven() {
        Room room = new Room(-3, -3, -3, 3, 3, 3);
        room.solid(0, -1, 0);
        room.solid(0, 0, -1);
        room.solid(0, 0, 1);
        room.solid(1, 0, 0);
        Predicate<Pos> insideBox = p -> p.x() >= -3 && p.x() <= 0; // only the source's own side of the room counts as "inside"
        FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, insideBox);
        FluidFlow.Escape escape = r.escapes().stream().filter(e -> e.pos().equals(new Pos(-1, 0, 0))).findFirst().orElseThrow();
        assertTrue(escape.insideSchematic());
    }

    // ------------------------------------------------------------------------------------------------ ranges

    @Test
    void waterSpreadsSevenLavaSpreadsThreeOnFlatGround() {
        Room room = new Room(-10, -1, -10, 10, 1, 10);
        for (int x = -10; x <= 10; x++) for (int z = -10; z <= 10; z++) room.solid(x, -1, z); // one big flat floor, no walls
        FluidFlow.Result water = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, NOWHERE_IS_INSIDE);
        FluidFlow.Result lava = FluidFlow.simulate(room, Fluid.LAVA, 0, 0, 0, NOWHERE_IS_INSIDE);
        int waterReach = maxManhattan(water.reached());
        int lavaReach = maxManhattan(lava.reached());
        assertEquals(FluidFlow.WATER_RANGE, waterReach);
        assertEquals(FluidFlow.LAVA_RANGE, lavaReach);
        assertTrue(waterReach > lavaReach);
    }

    private static int maxManhattan(Set<Long> reached) {
        int best = 0;
        for (long k : reached) {
            Pos p = FluidFlow.decode(k);
            best = Math.max(best, Math.abs(p.x()) + Math.abs(p.z()));
        }
        return best;
    }

    @Test
    void decodeIsTheExactInverseOfTheInternalKeyIncludingNegativeCoordinates() {
        // the origin of simulate() is always in reached() (it is the placement itself), whatever else is around it - a tiny 1-cell
        // window with nothing else reachable isolates exactly that key, at a range of coordinate signs and magnitudes.
        for (int[] p : new int[][]{{0, 0, 0}, {5, -5, 5}, {-100, -60, 300}, {-1, -1, -1}, {1, 1, 1}}) {
            Pos expect = new Pos(p[0], p[1], p[2]);
            Room room = new Room(p[0], p[1], p[2], p[0], p[1], p[2]);
            FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, p[0], p[1], p[2], NOWHERE_IS_INSIDE);
            assertEquals(1, r.reached().size(), r.reached().toString());
            assertEquals(expect, FluidFlow.decode(r.reached().iterator().next()));
        }
    }

    // ------------------------------------------------------------------------------------------------ the real regression (LESSONS.md S5-5)

    /**
     * The exact geometry that flooded the owner's lever: an open, north-facing warped trapdoor (its own shape leaks everywhere except
     * the one face its thin panel reaches) sitting on a hopper, with open air immediately east of the whole column - reproduced from
     * the real shapes, not from the litematic file, so this runs standalone and fast. Task 4's guard must refuse to place this water.
     */
    @Test
    void brewerTrapdoorLeaksThroughItsOwnOpenPanelAndTheOpenSideOfTheRoom() {
        Room room = new Room(-5, -5, -5, 5, 5, 5);
        Outline openNorthFacing = Outline.of(0, 0, 13.0 / 16, 1, 1, 1); // TrapdoorBlock.NORTH_SHAPE, open
        room.shape(0, 0, 0, openNorthFacing); // the trapdoor's own cell: mostly open, one thin panel on its SOUTH face
        room.solid(0, -1, 0); // the hopper underneath is treated as a full block here (its own funnel gap is not what leaked, S5-5 found it was the room's open side)
        room.solid(0, 0, 1); // the wall the panel presses against (south neighbour): sealed by the panel from this side too
        // north, east, west and up are all left open: exactly the brewer's real situation (x=102, the whole east side, was open air)
        FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, NOWHERE_IS_INSIDE);
        assertFalse(r.safe(), "the open sides of the trapdoor's own cell must leak - if this ever passes, re-check S5-5 is still guarded");
    }

    /** The same trapdoor, this time really sealed on every open side (what a fixed schematic - or a scaffold seal - looks like): safe. */
    @Test
    void aSealedTrapdoorRoomDoesNotLeak() {
        Room room = new Room(-5, -5, -5, 5, 5, 5);
        Outline openNorthFacing = Outline.of(0, 0, 13.0 / 16, 1, 1, 1);
        room.shape(0, 0, 0, openNorthFacing);
        room.solid(0, -1, 0);
        room.solid(0, 0, 1);
        room.solid(0, 0, -1);
        room.solid(1, 0, 0);
        room.solid(-1, 0, 0);
        room.solid(0, 1, 0);
        FluidFlow.Result r = FluidFlow.simulate(room, Fluid.WATER, 0, 0, 0, NOWHERE_IS_INSIDE);
        assertTrue(r.safe(), r.escapes().toString());
    }
}
