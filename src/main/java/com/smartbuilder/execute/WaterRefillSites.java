package com.smartbuilder.execute;

import com.smartbuilder.execute.solve.Click;
import com.smartbuilder.execute.solve.Posture;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.WaterRefillProof;
import net.minecraft.block.Blocks;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameRules;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/** Existing refill water is ordinary source water outside the entire schematic box. */
public final class WaterRefillSites {
    private WaterRefillSites() { }
    record Site(BlockPos source, StandHint stand, Click click) { }

    public static boolean regenerates(World world, BlockPos pos) {
        var source = world.getBlockState(pos);
        boolean ordinary = source.isOf(Blocks.WATER) && source.getFluidState().isStill();
        if (!ordinary) return false;
        // Exact WaterFluid.isInfinite / FlowableFluid.getUpdatedState. A remote
        // server's actual regeneration is still observed AFTER every drained use.
        return WaterRefillProof.regenerates(world.getGameRules().getBoolean(GameRules.WATER_SOURCE_CONVERSION), true,
            cell(world, pos.down()), face -> cell(world, pos.offset(LiveWorldView.dir(face))));
    }

    private static WaterRefillProof.Cell cell(World world, BlockPos pos) {
        var state = world.getBlockState(pos);
        var fluid = state.getFluidState();
        boolean water = !fluid.isEmpty() && net.minecraft.fluid.Fluids.WATER.matchesType(fluid.getFluid()) && fluid.isStill();
        return new WaterRefillProof.Cell(water, state.isSolid(),
            com.smartbuilder.export.BlockRulesMapper.rulesFor(state, world, pos).fluidShape());
    }

    static List<BlockPos> sources(World world, BlockPos center, int radius, Predicate<BlockPos> protectedCell) {
        List<BlockPos> candidates = new ArrayList<>();
        for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
            if (!world.getChunkManager().isChunkLoaded((center.getX() + x) >> 4, (center.getZ() + z) >> 4)) continue;
            for (int y = -radius; y <= radius; y++) {
                if (x * x + y * y + z * z > radius * radius) continue;
                BlockPos at = center.add(x, y, z);
                if (protectedCell.test(at) || !world.getBlockState(at).isOf(Blocks.WATER)) continue;
                if (regenerates(world, at)) candidates.add(at);
            }
        }
        candidates.sort(Comparator.comparingDouble((BlockPos p) -> p.getSquaredDistance(center))
            .thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getY).thenComparingInt(BlockPos::getZ));
        return candidates;
    }

    /** Inspect a bounded number of cells per tick, nearest Chebyshev shell first. */
    static final class Search {
        private final BlockPos center;
        private final int radius;
        private final Predicate<BlockPos> protectedCell;
        private int shell = 1, face, a = -1, b = -1;
        private boolean done;
        Search(BlockPos center, int radius, Predicate<BlockPos> protectedCell) {
            this.center = center.toImmutable(); this.radius = radius; this.protectedCell = protectedCell;
        }
        boolean done() { return done; }
        List<BlockPos> tick(World world, int budget) {
            List<BlockPos> found = new ArrayList<>();
            for (int read = 0; read < budget && !done; read++) {
                int x = face < 2 ? (face == 0 ? -shell : shell) : a;
                int y = face >= 2 && face < 4 ? (face == 2 ? -shell : shell) : face < 2 ? a : b;
                int z = face >= 4 ? (face == 4 ? -shell : shell) : b;
                boolean duplicate = face >= 2 && Math.abs(x) == shell || face >= 4 && Math.abs(y) == shell;
                BlockPos pos = center.add(x, y, z);
                if (!duplicate && x * x + y * y + z * z <= radius * radius
                    && world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)
                    && !protectedCell.test(pos) && world.getBlockState(pos).isOf(Blocks.WATER) && regenerates(world, pos)) found.add(pos);
                if (++b > shell) { b = -shell; if (++a > shell) {
                    a = -shell;
                    if (++face == 6) { face = 0; if (++shell > radius) done = true; a = b = -shell; }
                } }
                if (!found.isEmpty()) break;
            }
            return found;
        }
    }

    static Site locate(ExecContext c, List<BlockPos> sources) {
        for (BlockPos source : sources) {
            record Candidate(StandHint hint, Click click, double distance) { }
            List<Candidate> stands = new ArrayList<>();
            for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) for (int y = -2; y <= 1; y++) {
                BlockPos floor = source.add(x, y, z);
                if (!RestockSpots.standable(c.mc.world, floor)) continue;
                StandHint stand = new StandHint(floor.getX() + .5, floor.getY() + 1, floor.getZ() + .5, floor, false, .04);
                Click click = aim(c, source, Posture.at(stand.x(), stand.y(), stand.z(), false));
                if (click != null) stands.add(new Candidate(stand, click, c.player().getPos().squaredDistanceTo(stand.x(), stand.y(), stand.z())));
            }
            stands.sort(Comparator.comparingDouble(Candidate::distance));
            int tried = 0;
            for (Candidate stand : stands) {
                if (++tried > 10) break;
                if (c.nearSpot(stand.hint()) || c.walker.roundTrip(stand.hint())) return new Site(source, stand.hint(), stand.click());
            }
        }
        return null;
    }

    static Click aim(ExecContext c, BlockPos source, Posture stand) {
        return aim(source, stand, c.settings.reach(), (eye, end) -> c.mc.world.raycast(new RaycastContext(eye, end,
            RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.SOURCE_ONLY, c.player())));
    }

    static Click aim(BlockPos source, Posture stand, double reach,
                     java.util.function.BiFunction<Vec3d, Vec3d, net.minecraft.util.hit.BlockHitResult> ray) {
        double[] at = stand.eye(false);
        Vec3d eye = new Vec3d(at[0], at[1], at[2]);
        Vec3d aim = new Vec3d(source.getX() + .5, source.getY() + .5, source.getZ() + .5).subtract(eye).normalize();
        var hit = ray.apply(eye, eye.add(aim.multiply(reach)));
        if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(source)) return null;
        float yaw = (float) Math.toDegrees(Math.atan2(-aim.x, aim.z));
        float pitch = (float) Math.toDegrees(Math.atan2(-aim.y, Math.hypot(aim.x, aim.z)));
        return new Click(source.getX(), source.getY(), source.getZ(), Face.valueOf(hit.getSide().name()),
            hit.getPos().x, hit.getPos().y, hit.getPos().z, yaw, pitch, false, eye.distanceTo(hit.getPos()));
    }
}
