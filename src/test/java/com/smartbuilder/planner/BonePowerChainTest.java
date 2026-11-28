package com.smartbuilder.planner;

import com.smartbuilder.planner.io.PlanInputFile;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The saved live replan's torch → comparator → repeater → observers → note block → piston chain. */
class BonePowerChainTest {
    @Test
    void theTorchReachesThePistonAtItsActualPlacementStep() throws Exception {
        var data = PlanInputFile.read(Files.readString(Path.of("src/test/resources/real/bone_bottem_replan2.json")));
        var result = InTheWay.plan(data.toPlanInput(PlannerConfig.defaults(), List.of()));
        assertTrue(result.validation().ok(), () -> result.validation().errors().toString());
        int lavaStep = -1;
        int index = 0;
        Planner planner = new Planner(result.input()).initForTest();
        for (var step : result.plan().steps()) {
            int cell = planner.g.idx(step.pos());
            if (step.type() == Plan.StepType.PLACE && step.pos().equals(new Pos(112, -55, 4007))) lavaStep = index;
            if (step.type() == Plan.StepType.PLACE && step.pos().equals(new Pos(106, -58, 4005))) {
                assertTrue(lavaStep >= 0 && lavaStep < index, "the rescued lava cell must precede the torch");
                var power = planner.redstone().new Power(cell, planner.targetAt[cell].rules(), false);
                power.run(List.of(cell));
                assertTrue(planner.redstone().poweredAt(power, new Pos(103, -55, 4007)), () -> "current chain missed; gate="
                    + planner.redstone().gate(cell) + "; reached=" + power.reached().stream().map(planner.g::pos)
                    .sorted(java.util.Comparator.comparing(Pos::toString)).toList() + "; checker=" + result.validation().errors());
                return;
            }
            switch (step.type()) {
                case PLACE -> {
                    planner.g.set(cell, step.stateId(), planner.targetAt[cell].rules());
                    planner.remaining[cell] = false;
                }
                case PLACE_TEMP -> planner.g.set(cell, Grid.TEMP, BlockRules.solid());
                case BREAK_TEMP, BREAK_WORLD -> planner.g.set(cell, 0, BlockRules.AIR);
                case MANUAL -> planner.remaining[cell] = false;
                default -> { }
            }
            index++;
        }
        org.junit.jupiter.api.Assertions.fail("the fixture did not place its torch");
    }

    @Test
    void theTorchReachesThePistonInTheFinishedBoneBottemReplan() throws Exception {
        var data = PlanInputFile.read(Files.readString(Path.of("src/test/resources/real/bone_bottem_replan2.json")));
        var input = data.toPlanInput(PlannerConfig.defaults(), List.of());
        Planner planner = new Planner(input).initForTest();
        RedstoneGuard guard = planner.redstone();
        var power = guard.finishedPower(List.of(new Pos(106, -58, 4005)), false);
        Pos piston = new Pos(103, -55, 4007);
        assertTrue(guard.poweredAt(power, piston), () -> "torch chain did not reach the piston; reached: "
            + power.reached().stream().map(planner.g::pos).sorted(java.util.Comparator.comparing(Pos::toString)).toList());
    }
}
