package com.smartbuilder.planner;

import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MoveVetoTest {
    @Test
    void recordedChestRecoveryDoesNotScheduleTheSameUnderfootBreak() throws IOException {
        PlanInputFile.Data snapshot;
        try (var stream = getClass().getResourceAsStream("/regression/slime1-upper-chest-cleanup.json")) {
            snapshot = PlanInputFile.read(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertEquals(new Pos(106, -33, 6009), snapshot.player());
        assertEquals(78, snapshot.temps().size());
        Pos dirt = new Pos(106, -35, 6009);
        var config = PlannerConfig.defaults().withClearMode(PlannerConfig.ClearMode.OFF);
        var original = new Planner(snapshot.toPlanInput(config)).plan();
        assertEquals(dirt, original.steps().getFirst().pos());
        assertEquals(dirt, original.steps().getFirst().stand());

        var failedWalk = new MoveVeto(dirt, dirt);
        var input = snapshot.withMoveVetoes(List.of(failedWalk)).toPlanInput(config);
        var retry = new Planner(input).plan();
        assertFalse(retry.steps().stream().anyMatch(step -> dirt.equals(step.pos()) && dirt.equals(step.stand())));
        assertEquals(78L, retry.count(Plan.StepType.BREAK_TEMP));
        var validation = PlanValidator.validate(input, retry);
        assertTrue(validation.ok(), () -> validation.errors().toString());
    }

    @Test
    void replansTheSameTargetFromAnotherStand() {
        Pos target = new Pos(106, -33, 6009);
        Pos stand = new Pos(106, -34, 6010);
        int[] floor = {106, -34, 6009, 1, 1, 106, -34, 6010, 1, 1, 107, -34, 6009, 1, 1};
        var data = new PlanInputFile.Data("move veto replay", new Pos(106, -33, 6010), List.of("air", "dirt"),
            List.of(BlockRules.AIR, BlockRules.solid()), new int[]{target.x(), target.y(), target.z(), 1, 1}, floor);
        var config = PlannerConfig.defaults();
        var original = new Planner(data.toPlanInput(config)).plan();
        assertTrue(original.steps().stream().anyMatch(step -> target.equals(step.pos()) && stand.equals(step.stand())));

        var veto = new MoveVeto(target, stand);
        var replay = PlanInputFile.read(PlanInputFile.write(data.withMoveVetoes(List.of(veto)))).toPlanInput(config);
        var retry = new Planner(replay).plan();
        assertEquals(List.of(veto), replay.moveVetoes());
        assertTrue(retry.manualSteps().isEmpty(), retry::toString);
        assertFalse(retry.steps().stream().anyMatch(step -> target.equals(step.pos()) && stand.equals(step.stand())));
        var validation = PlanValidator.validate(replay, retry);
        assertTrue(validation.ok(), () -> validation.errors().toString());
        assertFalse(PlanValidator.validate(replay, original).ok(), "reject the repeated stand during independent replay");
    }
}
