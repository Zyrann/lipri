package com.smartbuilder.dev;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.command.argument.BlockArgumentParser;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

import java.util.List;
import java.util.Random;

/**
 * DEV ONLY. The rough ground a self-test build has to be WALKED to (Stage 4): the player starts 21 blocks west of the build on
 * uneven terrain, in the flat test world (grass at y = -61, its top at y = -60 = feet level):
 * <pre>
 *   x -19..-18  a raised platform 1 block high, full width  (a jump up, then a drop of 1)
 *   x -16..-15  a trench 3 deep and 2 wide across the middle (a gap that must be walked around)
 *   x -13       a step 1 high, x -12..-11 a platform 2 high, full width (two jumps up, then a drop of 2 at x -10)
 *   x  -9..-8   a lava pool 2 x 2 in the middle (to avoid)
 *   x  -7..-6   a water pond 2 x 2 in the middle (to avoid)
 *   everywhere  tall grass on part of the ground (single-player test only)
 * </pre>
 * All coordinates are relative to the build's west edge and its middle z. "Full width" = 61 blocks across, so the player has to
 * really jump; the trench, lava and water only cover the middle, so there is always a way around.
 *
 * <p>The course is written through a {@link BlockSink}: straight into the integrated server's world (single-player self-test), or
 * as {@code /fill} commands typed by the test player on a real server (Paper + GrimAC test server).
 */
final class TerrainCourse {
    private TerrainCourse() {
    }

    /** Where the player starts, relative to the west edge of the build. */
    static final int START_DX = -21;
    static final int HALF_WIDTH = 30;

    /** Where blocks go: a world, or a list of commands. */
    interface BlockSink {
        void set(BlockPos p, BlockState s);

        /** Fills the box between a and b (inclusive, any corner order). */
        void fill(BlockPos a, BlockPos b, BlockState s);

        /** Does this sink take single blocks cheaply (a world: yes; commands: one command per block)? */
        boolean cheapSingles();
    }

    /** Straight into a server world (no neighbour updates, no drops). */
    static final class WorldSink implements BlockSink {
        private final ServerWorld w;
        private final int flags = Block.NOTIFY_LISTENERS | Block.FORCE_STATE | Block.SKIP_DROPS;

        WorldSink(ServerWorld w) {
            this.w = w;
        }

        @Override
        public void set(BlockPos p, BlockState s) {
            w.setBlockState(p, s, flags);
        }

        @Override
        public void fill(BlockPos a, BlockPos b, BlockState s) {
            for (BlockPos p : BlockPos.iterate(a, b)) w.setBlockState(p, s, flags);
        }

        @Override
        public boolean cheapSingles() {
            return true;
        }
    }

    /** {@code /fill} and {@code /setblock} commands, for the test player (an operator) to send on a real server. */
    static final class CommandSink implements BlockSink {
        final List<String> commands;

        CommandSink(List<String> commands) {
            this.commands = commands;
        }

        @Override
        public void set(BlockPos p, BlockState s) {
            commands.add("setblock " + p.getX() + " " + p.getY() + " " + p.getZ() + " " + BlockArgumentParser.stringifyBlockState(s));
        }

        @Override
        public void fill(BlockPos a, BlockPos b, BlockState s) {
            commands.add("fill " + a.getX() + " " + a.getY() + " " + a.getZ() + " " + b.getX() + " " + b.getY() + " " + b.getZ() + " " + BlockArgumentParser.stringifyBlockState(s));
        }

        @Override
        public boolean cheapSingles() {
            return false;
        }
    }

    /** The player's start position for a build whose west edge is at (buildMinX, groundY = feet level, midZ). */
    static BlockPos start(int buildMinX, int groundY, int midZ) {
        return new BlockPos(buildMinX + START_DX, groundY, midZ);
    }

    static void build(BlockSink w, int buildMinX, int groundY, int midZ, long seed) {
        BlockState air = Blocks.AIR.getDefaultState(), grass = Blocks.GRASS_BLOCK.getDefaultState(), dirt = Blocks.DIRT.getDefaultState();
        int x0 = buildMinX + START_DX - 4, x1 = buildMinX - 3, z0 = midZ - HALF_WIDTH - 2, z1 = midZ + HALF_WIDTH + 2;
        // 1. pristine ground over the whole course (grass on top, dirt below, air above)
        w.fill(new BlockPos(x0, groundY, z0), new BlockPos(x1, groundY + 8, z1), air);
        w.fill(new BlockPos(x0, groundY - 1, z0), new BlockPos(x1, groundY - 1, z1), grass);
        w.fill(new BlockPos(x0, groundY - 3, z0), new BlockPos(x1, groundY - 2, z1), dirt);
        // 2. platforms across the whole width
        int pz0 = midZ - HALF_WIDTH, pz1 = midZ + HALF_WIDTH;
        platform(w, buildMinX - 19, buildMinX - 18, pz0, pz1, groundY, 1);
        platform(w, buildMinX - 13, buildMinX - 13, pz0, pz1, groundY, 1);
        platform(w, buildMinX - 12, buildMinX - 11, pz0, pz1, groundY, 2);
        // 3. the trench: 3 deep (down to the bedrock), 2 wide, across the middle only
        w.fill(new BlockPos(buildMinX - 16, groundY - 3, midZ - 4), new BlockPos(buildMinX - 15, groundY - 1, midZ + 4), air);
        // 4. lava and water (source blocks in a shallow pit in the ground: the sides are solid, nothing flows)
        w.fill(new BlockPos(buildMinX - 9, groundY - 1, midZ - 2), new BlockPos(buildMinX - 8, groundY - 1, midZ - 1), Blocks.LAVA.getDefaultState());
        w.fill(new BlockPos(buildMinX - 7, groundY - 1, midZ), new BlockPos(buildMinX - 6, groundY - 1, midZ + 1), Blocks.WATER.getDefaultState());
        // 5. tall grass on about a third of the free ground (one block per command on a real server: skipped there)
        if (w.cheapSingles()) {
            Random rnd = new Random(seed);
            for (int dx = START_DX; dx <= -4; dx++) {
                for (int dz = -HALF_WIDTH; dz <= HALF_WIDTH; dz++) {
                    if (rnd.nextInt(3) != 0) continue;
                    int x = buildMinX + dx, z = midZ + dz;
                    if (isPlatformOrHole(dx, dz)) continue;
                    w.set(new BlockPos(x, groundY, z), Blocks.SHORT_GRASS.getDefaultState());
                }
            }
        }
    }

    /** Columns where tall grass must not be put (platforms and the trench, lava and water pits). */
    private static boolean isPlatformOrHole(int dx, int dz) {
        if (dx == -19 || dx == -18 || dx == -13 || dx == -12 || dx == -11) return true;
        if ((dx == -16 || dx == -15) && Math.abs(dz) <= 4) return true;
        if ((dx == -9 || dx == -8) && (dz == -2 || dz == -1)) return true;
        return (dx == -7 || dx == -6) && (dz == 0 || dz == 1);
    }

    private static void platform(BlockSink w, int xa, int xb, int za, int zb, int groundY, int height) {
        if (height > 1) w.fill(new BlockPos(xa, groundY, za), new BlockPos(xb, groundY + height - 2, zb), Blocks.DIRT.getDefaultState());
        w.fill(new BlockPos(xa, groundY + height - 1, za), new BlockPos(xb, groundY + height - 1, zb), Blocks.GRASS_BLOCK.getDefaultState());
    }
}
