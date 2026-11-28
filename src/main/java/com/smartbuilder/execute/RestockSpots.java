package com.smartbuilder.execute;

import com.smartbuilder.execute.solve.ClickSolver;
import com.smartbuilder.execute.solve.Posture;
import com.smartbuilder.planner.BlockRules;
import net.minecraft.block.BlockState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Where to stand to open a container, and where to put a shulker box down (Stage 7). Both answer from the LIVE world: a spot is only good if it is a spot the
 * player can stand on, that the walker can reach, and from which the game's own ray reaches the face to click - the same checks as for every other click.
 */
final class RestockSpots {
    private RestockSpots() {
    }

    /** Is the cell a floor the player can stand on, with two free cells above it and no fluid in them? */
    static boolean standable(World w, BlockPos floor) {
        BlockState fs = w.getBlockState(floor);
        if (!fs.isSideSolidFullSquare(w, floor, Direction.UP)) return false;
        BlockPos f1 = floor.up(), f2 = floor.up(2);
        if (!w.getBlockState(f1).getCollisionShape(w, f1).isEmpty() || !w.getBlockState(f2).getCollisionShape(w, f2).isEmpty()) return false;
        return w.getFluidState(f1).isEmpty() && w.getFluidState(f2).isEmpty() && w.getFluidState(floor).isEmpty();
    }

    /**
     * A spot next to {@code container} (and {@code partner}, the other half of a double chest) from which a right-click opens it, that the walker can reach: the
     * nearest to the player of the cells within 3 blocks of the container that pass both tests. Null if there is none.
     */
    static StandHint standFor(ExecContext c, BlockPos container, BlockPos partner) {
        World w = c.mc.world;
        ClientPlayerEntity p = c.player();
        double reach = c.settings.reach();
        record Cand(BlockPos floor, double d2) {
        }
        List<Cand> cands = new ArrayList<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int fy = -2; fy <= 1; fy++) { // feet from two below to one above the container's own cell
                    BlockPos floor = container.add(dx, fy - 1, dz);
                    if (floor.equals(container) || floor.equals(partner) || !standable(w, floor)) continue;
                    BlockPos feet = floor.up();
                    if (feet.equals(container) || feet.equals(partner)) continue;
                    Posture at = Posture.at(floor.getX() + 0.5, floor.getY() + 1.0, floor.getZ() + 0.5, false);
                    boolean sees = ClickSolver.use(container.getX(), container.getY(), container.getZ(), at, reach, 0f, 0f, c.view) != null
                        || (partner != null && ClickSolver.use(partner.getX(), partner.getY(), partner.getZ(), at, reach, 0f, 0f, c.view) != null);
                    if (!sees) continue;
                    double ddx = floor.getX() + 0.5 - p.getX(), ddz = floor.getZ() + 0.5 - p.getZ(), ddy = floor.getY() + 1.0 - p.getY();
                    cands.add(new Cand(floor, ddx * ddx + ddz * ddz + ddy * ddy * 4));
                }
            }
        }
        cands.sort(Comparator.comparingDouble(Cand::d2));
        int tried = 0;
        for (Cand k : cands) {
            if (tried++ >= 10) break;
            StandHint h = new StandHint(k.floor().getX() + 0.5, StandHint.feetOn(k.floor()), k.floor().getZ() + 0.5, k.floor(), false, 0.45);
            if (c.nearSpot(h) || c.walker.canWalkTo(h)) return h;
        }
        return null;
    }

    /** A cell for a shulker box and the spot to stand on to put it there. */
    record ShulkerSpot(StandHint stand, BlockPos floor) {
        BlockPos cell() {
            return floor.up();
        }
    }

    /**
     * Where to put a shulker box down to open it: on the flat top of a solid block, with the cell above free (the box sits there) and the cell above that free
     * too (the lid opens into it), OUTSIDE the build ({@code inBuild}: the schematic's box, a margin included, and the cells to clear), not next to a fluid, and
     * from a spot of the same kind within 12 blocks of the player that the walker can reach and from which the click works. The nearest to the player first.
     */
    /**
     * How far from the player (blocks, each way) a place to put a shulker box down is looked for. It was 5: a player standing INSIDE a build 15 blocks wide (Bone Bottem:
     * the box of the build plus a margin of 2 is no place for it) had no candidate at all within 5 blocks, and the second restock trip skipped the box with "no flat, free
     * place": the walker takes him to a spot further out (it checks it can walk there).
     */
    static final int SEARCH = 12;
    /** ... and how far BELOW the player's feet: he may stand five blocks up on the structure (Bone Bottem's walkway), with the only flat ground at the bottom. */
    static final int DEPTH = 9;

    static ShulkerSpot shulkerSpot(ExecContext c, net.minecraft.item.Item item, Predicate<BlockPos> inBuild, Set<BlockPos> avoid) {
        c.view.wanting(item, s -> s.getBlock() instanceof net.minecraft.block.ShulkerBoxBlock); // (what the placement check calls right: any shulker box)
        World w = c.mc.world;
        ClientPlayerEntity p = c.player();
        double reach = c.settings.reach();
        BlockPos at = p.getBlockPos();
        record Cand(BlockPos stand, BlockPos floor, double d2) {
        }
        List<Cand> cands = new ArrayList<>();
        for (int dx = -SEARCH; dx <= SEARCH; dx++) {
            for (int dz = -SEARCH; dz <= SEARCH; dz++) {
                for (int dy = -DEPTH; dy <= 1; dy++) {
                    BlockPos stand = at.add(dx, dy - 1, dz); // the floor the player would stand on
                    if (inBuild.test(stand.up()) || !standable(w, stand)) continue;
                    for (Direction d : Direction.Type.HORIZONTAL) {
                        BlockPos floor = stand.offset(d);
                        BlockPos cell = floor.up();
                        if (avoid.contains(cell) || inBuild.test(cell) || inBuild.test(floor)) continue;
                        if (!standable(w, floor)) continue; // (a flat solid top, the cell and the one above it free)
                        if (fluidNear(w, cell)) continue;
                        double ddx = stand.getX() + 0.5 - p.getX(), ddz = stand.getZ() + 0.5 - p.getZ(), ddy = stand.getY() + 1.0 - p.getY();
                        cands.add(new Cand(stand, floor, ddx * ddx + ddz * ddz + ddy * ddy * 4));
                    }
                }
            }
        }
        cands.sort(Comparator.comparingDouble(Cand::d2));
        int tried = 0;
        for (Cand k : cands) {
            if (tried++ >= 40) break;
            Posture from = Posture.at(k.stand().getX() + 0.5, k.stand().getY() + 1.0, k.stand().getZ() + 0.5, false);
            // the click on the top face of the floor cell must exist from the stand's centre: a ray with nothing in the way, within reach
            if (ClickSolver.place(k.floor().getX(), k.floor().getY() + 1, k.floor().getZ(), BlockRules.solid(), from, reach, 0f, 0f, false, c.view, c.view) == null) continue;
            StandHint h = new StandHint(k.stand().getX() + 0.5, StandHint.feetOn(k.stand()), k.stand().getZ() + 0.5, k.stand(), false, 0.3);
            if (c.nearSpot(h) || c.walker.canWalkTo(h)) return new ShulkerSpot(h, k.floor());
        }
        return null;
    }

    private static boolean fluidNear(World w, BlockPos cell) {
        for (Direction d : Direction.values()) if (!w.getFluidState(cell.offset(d)).isEmpty()) return true;
        return !w.getFluidState(cell).isEmpty();
    }
}
