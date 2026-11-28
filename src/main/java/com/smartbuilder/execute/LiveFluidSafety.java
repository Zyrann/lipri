package com.smartbuilder.execute;

import com.smartbuilder.export.BlockRulesMapper;
import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Fluid;
import com.smartbuilder.planner.FluidFlow;
import com.smartbuilder.planner.Outline;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;

import java.util.HashMap;
import java.util.Map;

/** Rechecks the planner's flow guard against the actual walls immediately before a bucket click. */
final class LiveFluidSafety {
    private LiveFluidSafety() { }

    record Check(FluidFlow.Result flow, String refusal) { }

    /** Also reserves room for the walker's final small positioning error. */
    static boolean clearBody(FluidFlow.Result flow, Box body, boolean lava, double slack) {
        if (!flow.safe()) return false;
        for (long cell : flow.reached()) {
            var p = FluidFlow.decode(cell);
            Box wet = new Box(p.x(), p.y(), p.z(), p.x() + 1, p.y() + 1, p.z() + 1);
            if (wet.expand((lava ? 2 : 0) + slack).intersects(body)) return false;
        }
        return true;
    }

    static Check check(ExecContext c, BlockPos origin, BlockState source) {
        BlockRules sourceRules = BlockRulesMapper.rulesFor(source, c.mc.world, origin);
        Fluid kind = sourceRules.traits().waterlogged() ? Fluid.WATER : sourceRules.traits().fluid();
        if (kind == Fluid.NONE) throw new IllegalArgumentException("Not a fluid source: " + origin);
        // Yarn FlowableFluid.receivesFlow uses the two actual collision shapes.
        // BlockRulesMapper keeps these separate from outlines used by clicking.
        Map<BlockPos, BlockRules> read = new HashMap<>();
        FluidFlow.Cells cells = new FluidFlow.Cells() {
            private BlockRules rules(int x, int y, int z) {
                BlockPos p = new BlockPos(x, y, z);
                if (p.equals(origin)) return sourceRules;
                if (c.temps.contains(p)) return BlockRules.AIR;
                return read.computeIfAbsent(p, at -> BlockRulesMapper.rulesFor(c.state(at), c.mc.world, at));
            }

            public boolean in(int x, int y, int z) {
                // Unknown ground is refused rather than assuming an unloaded chunk seals it.
                return Math.abs(x - origin.getX()) <= 16 && Math.abs(z - origin.getZ()) <= 16
                    && y >= origin.getY() - 32 && y <= origin.getY() + 8
                    && c.mc.world.getChunkManager().isChunkLoaded(x >> 4, z >> 4);
            }

            public Outline outlineAt(int x, int y, int z) { return rules(x, y, z).fluidShape(); }
            public boolean fillable(int x, int y, int z) { return FluidFlow.flowCanEnter(rules(x, y, z)); }

            public boolean fluidExpected(int x, int y, int z) {
                BlockPos at = new BlockPos(x, y, z);
                BlockState wanted = c.fluidTargets.get(at);
                if (wanted == null) wanted = c.auxiliaryFluidTargets.get(at);
                // A flowing cell is not a placement target, but still belongs to the schematic.
                if (wanted != null && !wanted.getFluidState().isEmpty()) {
                    var expectedType = kind == Fluid.WATER ? net.minecraft.fluid.Fluids.WATER : net.minecraft.fluid.Fluids.LAVA;
                    return expectedType.matchesType(wanted.getFluidState().getFluid());
                }
                var traits = rules(x, y, z).traits();
                return traits.fluid() == kind || kind == Fluid.WATER && traits.waterlogged();
            }
        };
        FluidFlow.Result flow = FluidFlow.simulate(cells, kind, origin.getX(), origin.getY(), origin.getZ(), p -> false);
        if (!flow.safe()) {
            var first = flow.escapes().getFirst().pos();
            return new Check(flow, "FLUID_ESCAPE: " + kind + " would escape to " + first + "; finish or seal the walls before placing it");
        }
        Box body = c.player().getBoundingBox();
        for (long cell : flow.reached()) {
            var p = FluidFlow.decode(cell);
            Box wet = new Box(p.x(), p.y(), p.z(), p.x() + 1, p.y() + 1, p.z() + 1);
            if (wet.intersects(body)) return new Check(flow, "The player is in the predicted flow at " + p);
            if (kind == Fluid.LAVA && wet.expand(2).intersects(body)) {
                return new Check(flow, "Lava would approach within two blocks of the player at " + p);
            }
        }
        return new Check(flow, null);
    }
}
