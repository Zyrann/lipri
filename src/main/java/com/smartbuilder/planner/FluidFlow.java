package com.smartbuilder.planner;

import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * CLAUDE.md Stage 5 task 4: before placing a fluid source or waterlogging a block, simulate its flow with vanilla's own rules (zero
 * Minecraft imports, like every other class in this package - see {@link Outline} for why the real shape matters). The build never
 * commits a fluid whose flow would escape into a cell the schematic did not put fluid in.
 *
 * <p>Vanilla's real rules, simplified to what a build needs to check (a source or a waterlogged block's leak, not a whole running
 * river): water spreads at most {@link #WATER_RANGE} cells from where it last had a full drop, lava at most {@link #LAVA_RANGE} (the
 * overworld number: lava spreads much further in the Nether, which is out of scope - no acceptance schematic is there); a fall resets
 * the range to 0 the moment it lands. Fluid crosses from a cell into a neighbour only when
 * <ul>
 * <li>the shared face is not sealed - vanilla's {@code VoxelShapes.adjacentSidesCoverSquare}: the two blocks' own faces, TOGETHER, must
 * cover the whole 1x1 square to stop it (a slab's flat top blocks water sitting on it, its open side does not, an open trapdoor blocks
 * almost nothing, two half-height blocks side by side can seal a gap neither seals alone) - and</li>
 * <li>the neighbour is {@link Cells#fillable fillable} - vanilla's {@code FlowableFluid.canFill}: air, a block with no collision (a
 * torch, dust, a lever: the water washes it away, which is exactly why such a cell reached counts as an escape) or a waterloggable
 * block; never a hopper, a chest or any other solid block, whatever partial shape its faces have.</li>
 * </ul>
 */
public final class FluidFlow {
    private FluidFlow() {
    }

    /** How far water spreads on flat ground before thinning out to nothing (vanilla: 7 levels from a source). */
    public static final int WATER_RANGE = 7;
    /** How far lava spreads on flat ground in the overworld (vanilla: level drops by 2 per step from a 0..6 source scale = 3 cells). */
    public static final int LAVA_RANGE = 3;

    /** What the simulation needs to know about the (finished - see {@code Planner.fluidEscapeNote}) structure around the fluid. */
    public interface Cells {
        /** Is (x, y, z) inside the window this simulation can see? Outside it always counts as an escape (unknown ground). */
        boolean in(int x, int y, int z);

        /** The real, RESOLVED outline of the block that will be at (x, y, z) once the build finishes (never null: {@link Outline#FULL} or
         * {@link Outline#EMPTY} already stand in for a plain solid / passable block with no special shape). */
        Outline outlineAt(int x, int y, int z);

        /** Does the schematic itself want some fluid at (x, y, z) (a source, flowing water/lava, or a waterlogged block)? Reaching such a
         * cell is not an escape - two fluids meeting where the schematic put them both is by design. */
        boolean fluidExpected(int x, int y, int z);

        /** Can fluid flow INTO (x, y, z) at all: air, a non-colliding block (torch, dust, lever...), a waterloggable block, or a cell that
         * already holds fluid. False for every other block - a hopper, a chest, a furnace - however open its faces look. */
        boolean fillable(int x, int y, int z);
    }

    /** One cell the flow reaches that the schematic did not put fluid in. */
    public record Escape(Pos pos, boolean insideSchematic) {
    }

    /** {@code escapes} is empty exactly when the fluid is safe to place ({@link #safe()}). */
    public record Result(Set<Long> reached, List<Escape> escapes) {
        public boolean safe() {
            return escapes.isEmpty();
        }
    }

    private static long key(int x, int y, int z) {
        return (((long) x & 0x1FFFFF) << 42) | (((long) y & 0xFFFFF) << 21) | ((long) z & 0x1FFFFF);
    }

    /** The inverse of the internal cell key used in {@link Result#reached()} (tests only need this to check specific positions). */
    public static Pos decode(long key) {
        int x = (int) (key << 1 >> 43);
        int y = (int) (key << 23 >> 44);
        int z = (int) (key << 43 >> 43);
        return new Pos(x, y, z);
    }

    /**
     * A genuinely enclosed fluid (the common, fast case: a few dozen cells at most, bounded by real walls) never comes close to this.
     * A genuinely open one (the brewer's real open side: a fall can reset the spread range at every one of MANY floors the way down, each
     * landing spreading up to {@link #WATER_RANGE} cells of its own) can otherwise explore the whole grid. At least one escape is already
     * certain long before this many cells are reached, so stopping here changes no plan's outcome, only how long an unsafe one takes to
     * report.
     */
    private static final int MAX_EXPLORED = 4000;

    /**
     * Simulates the fluid from a source or a waterlogged block AT (ox, oy, oz) (the placement itself: never an escape, whichever cell
     * it is) outward. {@code insideSchematic} only labels the REPORT - the flow itself never asks it.
     */
    public static Result simulate(Cells cells, Fluid kind, int ox, int oy, int oz, Predicate<Pos> insideSchematic) {
        int maxRange = kind == Fluid.LAVA ? LAVA_RANGE : WATER_RANGE;
        // Minecraft's bundled Fastutil 8.5.12: primitive storage avoids a Long
        // for every visited neighbor and an int[] for every queued cell. JFR
        // identified these allocations as the main native planning GC source.
        Long2IntOpenHashMap reached = new Long2IntOpenHashMap();
        reached.defaultReturnValue(Integer.MAX_VALUE);
        IntArrayFIFOQueue queue = new IntArrayFIFOQueue();
        List<Escape> escapes = new ArrayList<>();
        LongOpenHashSet escapeSeen = new LongOpenHashSet();
        long originKey = key(ox, oy, oz);
        reached.put(originKey, 0);
        enqueue(queue, ox, oy, oz, 0);
        while (!queue.isEmpty()) {
            if (reached.size() > MAX_EXPLORED) {
                if (escapes.isEmpty()) escapes.add(new Escape(new Pos(ox, oy, oz), false)); // never falsely "safe": see MAX_EXPLORED
                break;
            }
            int x = queue.dequeueInt(), y = queue.dequeueInt(), z = queue.dequeueInt(), dist = queue.dequeueInt();
            if (key(x, y, z) != originKey && !cells.fluidExpected(x, y, z)) {
                long here = key(x, y, z);
                if (escapeSeen.add(here)) {
                    Pos position = new Pos(x, y, z);
                    escapes.add(new Escape(position, insideSchematic.test(position)));
                }
            }
            // fall as far as an open, fillable floor lets it, resetting the spread range each time it actually drops
            int fx = x, fy = y, fz = z;
            while (true) {
                if (!cells.in(fx, fy - 1, fz)) {
                    if (escapeSeen.add(key(fx, fy - 1, fz))) escapes.add(new Escape(new Pos(fx, fy - 1, fz), false)); // unseen ground
                    break;
                }
                if (!canCross(cells, fx, fy, fz, Face.DOWN)) break; // a real floor (or a solid block): the fall stops here
                fy -= 1;
                long fkey = key(fx, fy, fz);
                int known = reached.get(fkey);
                if (known <= 0) break; // already explored from a full drop
                reached.put(fkey, 0);
                enqueue(queue, fx, fy, fz, 0); // reported (if it is an escape) when it is taken off the queue
            }
            if (dist >= maxRange) continue; // thinned out: no more HORIZONTAL spread from here (falling above still happened)
            for (Face face : Face.HORIZONTAL) {
                int nx = x + face.dx, ny = y + face.dy, nz = z + face.dz;
                if (!cells.in(nx, ny, nz)) {
                    // the fluid would have to cross the shared face to get out of the window: only if that face is open counts
                    if (!sidesCover(cells.outlineAt(x, y, z), face, Outline.EMPTY, face.opposite())
                        && escapeSeen.add(key(nx, ny, nz))) {
                        escapes.add(new Escape(new Pos(nx, ny, nz), false));
                    }
                    continue;
                }
                if (!canCross(cells, x, y, z, face)) continue;
                int ndist = dist + 1;
                long nkey = key(nx, ny, nz);
                int known = reached.get(nkey);
                if (known <= ndist) continue;
                reached.put(nkey, ndist);
                enqueue(queue, nx, ny, nz, ndist);
            }
        }
        return new Result(reached.keySet(), escapes);
    }

    private static void enqueue(IntArrayFIFOQueue queue, int x, int y, int z, int distance) {
        queue.enqueue(x);
        queue.enqueue(y);
        queue.enqueue(z);
        queue.enqueue(distance);
    }

    /**
     * Can FLOWING fluid enter a cell holding this block? Vanilla's {@code FlowableFluid.canFill} (read in the 1.21.1 sources, 2026-10-03):
     * <ul>
     * <li>a fluid cell: yes;</li>
     * <li>a waterloggable block (stairs, slabs, trapdoors, SIGNS, ladders ...: {@code FluidFillable}): {@code Waterloggable.canFillWithFluid} answers
     * {@code fluid == Fluids.WATER}, the STILL water, and what spreads or falls is always the flowing fluid (lava never matches at all): the block
     * stays dry. Flowing water does not waterlog anything; only a bucket (a source) does. The first version of the guard counted every waterloggable block
     * as fillable: Bone Bottem's real water channel stops at a wall sign after three cells, and every source next to a sign was refused as an escape;</li>
     * <li>any other block that does not block movement (air, a torch, dust, a lever, a button...): yes, the fluid washes it away.</li>
     * </ul>
     * (Doors, sugar cane and bubble columns refuse flow in vanilla too; the model has no trait for them yet, so they count as washable: the guard errs on the
     * side of refusing.)
     */
    public static boolean flowCanEnter(BlockRules r) {
        if (r.traits().fluid() != Fluid.NONE) return true;
        if (r.traits().waterloggable()) return false;
        return r.passable() && r.standableTop() <= 0;
    }

    /** May fluid in (x, y, z) cross into its neighbour in direction {@code face}? (Both cells are inside the window.) */
    private static boolean canCross(Cells cells, int x, int y, int z, Face face) {
        int nx = x + face.dx, ny = y + face.dy, nz = z + face.dz;
        if (!cells.fillable(nx, ny, nz)) return false;
        return !sidesCover(cells.outlineAt(x, y, z), face, cells.outlineAt(nx, ny, nz), face.opposite());
    }

    /** Samples this many points across a face, both ways, to decide whether an irregular shape (a fence, a chunk of stairs) fully
     * covers it: fine enough to match the 16 x 16 grid every vanilla shape is built from ({@code ClickSurfaces}' own comment). */
    private static final int SAMPLES = 16;
    private static final double TOL = 1e-7;

    /**
     * Does {@code outline}'s real shape fully cover the whole 1x1 square of its {@code side} (vanilla's own
     * {@code isSideSolidFullSquare}, reimplemented from the outline boxes rather than asked of a live block)? A full cube covers every
     * side; an empty outline (air, water, a torch, dust) covers none. Anything else is sampled: every point of the face must lie under
     * some box that actually reaches that face's plane - a box stopping short (a slab's own thickness) does not count.
     */
    public static boolean isSideFull(Outline outline, Face side) {
        return sidesCover(outline, side, Outline.EMPTY, side.opposite());
    }

    /**
     * Vanilla's {@code VoxelShapes.adjacentSidesCoverSquare}: do the {@code sideA} face of shape A and the {@code sideB} face of the
     * shape B next to it TOGETHER cover the whole 1x1 square between the two cells? (Every sample point must lie under a box of A that
     * reaches A's face plane, or under a box of B that reaches B's.)
     */
    public static boolean sidesCover(Outline a, Face sideA, Outline b, Face sideB) {
        if (a.isFullCube() || b.isFullCube()) return true;
        if (a.isEmpty() && b.isEmpty()) return false;
        double[] boxesA = a.raw();
        double[] boxesB = b.raw();
        for (int i = 0; i < SAMPLES; i++) {
            double u = (i + 0.5) / SAMPLES;
            for (int j = 0; j < SAMPLES; j++) {
                double v = (j + 0.5) / SAMPLES;
                if (!coversPoint(boxesA, sideA, u, v) && !coversPoint(boxesB, sideB, u, v)) return false;
            }
        }
        return true;
    }

    /** Is the point (u, v) of a cell's {@code side} face under some box of the shape that actually reaches that face's plane? */
    private static boolean coversPoint(double[] boxes, Face side, double u, double v) {
        if (boxes.length == 0) return false;
        int axis = side.dx != 0 ? 0 : side.dy != 0 ? 1 : 2;
        boolean atMax = side.dx > 0 || side.dy > 0 || side.dz > 0;
        double px, py, pz;
        switch (axis) {
            case 0 -> {
                px = atMax ? 1.0 : 0.0;
                py = u;
                pz = v;
            }
            case 1 -> {
                px = u;
                py = atMax ? 1.0 : 0.0;
                pz = v;
            }
            default -> {
                px = u;
                py = v;
                pz = atMax ? 1.0 : 0.0;
            }
        }
        for (int b = 0; b < boxes.length; b += 6) {
            double x0 = boxes[b], y0 = boxes[b + 1], z0 = boxes[b + 2], x1 = boxes[b + 3], y1 = boxes[b + 4], z1 = boxes[b + 5];
            boolean touchesPlane = switch (axis) {
                case 0 -> atMax ? x1 >= 1.0 - TOL : x0 <= TOL;
                case 1 -> atMax ? y1 >= 1.0 - TOL : y0 <= TOL;
                default -> atMax ? z1 >= 1.0 - TOL : z0 <= TOL;
            };
            if (!touchesPlane) continue;
            if (px >= x0 - TOL && px <= x1 + TOL && py >= y0 - TOL && py <= y1 + TOL && pz >= z0 - TOL && pz <= z1 + TOL) return true;
        }
        return false;
    }
}
