package com.smartbuilder.execute;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.execute.solve.Posture;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.fluid.FluidState;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.BlockView;
import net.minecraft.world.RaycastContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WaterRefillAimTest {
    @BeforeAll static void boot() { McBootstrap.init(); }

    @Test void recordedStoppingOffsetNeedsANewRayFromTheActualEye() {
        // Native BlockView.raycast / RaycastContext SOURCE_ONLY, not a mock ray:
        // the 2x2 ground pond and body offset recorded before Bone's refill stop.
        BlockView world = new BlockView() {
            public BlockEntity getBlockEntity(BlockPos p) { return null; }
            public BlockState getBlockState(BlockPos p) {
                if (p.getY() == -61 && p.getX() >= 93 && p.getX() <= 94 && p.getZ() >= 4007 && p.getZ() <= 4008)
                    return Blocks.WATER.getDefaultState();
                return p.getY() <= -61 ? Blocks.GRASS_BLOCK.getDefaultState() : Blocks.AIR.getDefaultState();
            }
            public FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); }
            public int getHeight() { return 384; }
            public int getBottomY() { return -64; }
        };
        var source = new BlockPos(93, -61, 4007);
        java.util.function.BiFunction<Vec3d, Vec3d, net.minecraft.util.hit.BlockHitResult> ray = (eye, end) ->
            world.raycast(new RaycastContext(eye, end, RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.SOURCE_ONLY, ShapeContext.absent()));
        var nominal = WaterRefillSites.aim(source, Posture.at(95.5, -60, 4005.5, false), 4.25, ray);
        assertNotNull(nominal);
        Vec3d actualEye = new Vec3d(95.5, -58.38, 4005.46);
        var staleHit = ray.apply(actualEye, actualEye.add(Vec3d.fromPolar(nominal.pitch(), nominal.yaw()).multiply(4.25)));
        assertNotEquals(source, staleHit.getBlockPos(), "the saved nominal aim strikes the bank");
        var corrected = WaterRefillSites.aim(source, Posture.at(95.5, -60, 4005.46, false), 4.25, ray);
        assertNotNull(corrected);
        var actualHit = ray.apply(actualEye, actualEye.add(Vec3d.fromPolar(corrected.pitch(), corrected.yaw() + 2880).multiply(4.25)));
        assertEquals(HitResult.Type.BLOCK, actualHit.getType());
        assertEquals(source, actualHit.getBlockPos());
    }
}
