package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.*;
import com.smartbuilder.planner.validate.PlanValidator;
import net.minecraft.block.Blocks;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.Direction;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class WaterloggedStagingTest {
    @Test void aLadderBucketCanUseTheStandingRayAboveAnObstruction() {
        McBootstrap.init();
        var state = Blocks.LADDER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.WEST)
            .with(Properties.WATERLOGGED, true);
        var wet = BlockRulesMapper.rulesFor(state);
        Grid grid = new Grid(-4, -1, -2, 4, 6, 2);
        int floor = grid.idx(-2, 0, 0), target = grid.idx(1, 2, 0);
        grid.fill(floor, 1, BlockRules.solid());
        grid.fill(grid.idx(-1, 2, 0), 2, BlockRulesMapper.rulesFor(Blocks.STONE_SLAB.getDefaultState()));
        grid.fill(target, Grid.DRY, wet.traits().dryPlacement());
        grid.fill(grid.idx(2, 2, 0), 1, BlockRules.solid());
        Walk walk = new Walk(grid, 3);
        walk.setDescend(false);
        Reach reach = new Reach(walk, grid.size);
        reach.recompute(floor);
        var click = new Placer(grid, walk, reach, 4.25).find(target, wet, floor, false, null, floor, true);
        assertNotNull(click, "standing eye clears the slab; crouching rays hit it");
        assertFalse(click.sneak(), "a ladder has no block action to bypass");
        assertEquals(target, click.neighbor());
    }

    @Test void resumesTheInstalledDryBlockWithoutMiningOrRequiringItsItemAgain() {
        McBootstrap.init();
        var state = Blocks.LADDER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.WEST)
            .with(Properties.WATERLOGGED, true);
        var wet = BlockRulesMapper.rulesFor(state);
        var dry = wet.traits().dryPlacement();
        var terrain = new MapWorldView(-1, 1, BlockRules.solid());
        Pos ladder = new Pos(0, 1, 0);
        terrain.put(ladder, 3, dry).put(new Pos(0, 0, 0), 1, BlockRules.solid());
        for (Face side : Face.HORIZONTAL) terrain.put(ladder.offset(side), 1, BlockRules.solid());
        var input = new PlanInput(List.of(new Target(ladder, 2, wet, 3)), terrain, new Pos(0, 0, 3), PlannerConfig.defaults());
        var plan = new Planner(input).plan();
        var validation = PlanValidator.validate(input, plan);
        assertTrue(validation.ok(), validation.errors().toString());
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        assertEquals(1, plan.count(Plan.StepType.WATERLOG));
        assertEquals(0, plan.count(Plan.StepType.PLACE_DRY));
        assertEquals(0, plan.count(Plan.StepType.BREAK_WORLD));
        var need = com.smartbuilder.materials.MaterialMapper.forStep(state, Plan.StepType.WATERLOG);
        assertEquals(List.of(new com.smartbuilder.materials.BlockMaterials.ItemNeed(net.minecraft.item.Items.WATER_BUCKET, 1)), need.items());
    }

    @Test void dryNativeRulesSurviveThePlannerExport() {
        McBootstrap.init();
        var state = Blocks.OAK_TRAPDOOR.getDefaultState().with(Properties.WATERLOGGED, true);
        var wet = BlockRulesMapper.rulesFor(state);
        String wetName = net.minecraft.command.argument.BlockArgumentParser.stringifyBlockState(state);
        String dryName = net.minecraft.command.argument.BlockArgumentParser.stringifyBlockState(state.with(Properties.WATERLOGGED, false));
        var data = new com.smartbuilder.planner.io.PlanInputFile.Data("dry", new Pos(0, 0, 3),
            List.of("minecraft:air", wetName, dryName), List.of(BlockRules.AIR, wet, wet.traits().dryPlacement()),
            new int[]{0, 1, 0, 1, 1}, new int[]{0, 1, 0, 2, 2});
        var read = com.smartbuilder.planner.io.PlanInputFile.read(com.smartbuilder.planner.io.PlanInputFile.write(data));
        var target = read.toPlanInput(PlannerConfig.defaults()).targets().getFirst();
        assertEquals(wet.traits().dryPlacement(), target.rules().traits().dryPlacement());
        assertEquals(2, target.dryStateId());
    }

    @Test void installsAnEnclosedLadderAndFillsItBeforeClosingTheLid() {
        McBootstrap.init();
        var state = Blocks.LADDER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.WEST)
            .with(Properties.WATERLOGGED, true);
        var wet = BlockRulesMapper.rulesFor(state);
        assertEquals(BlockRulesMapper.rulesFor(state.with(Properties.WATERLOGGED, false)), wet.traits().dryPlacement());
        var cube = BlockRulesMapper.rulesFor(Blocks.GLASS.getDefaultState());
        Pos ladder = new Pos(0, 1, 0), lid = new Pos(0, 2, 0);
        List<Target> targets = new ArrayList<>();
        targets.add(new Target(ladder, 2, wet));
        for (Pos pos : List.of(new Pos(0, 0, 0), new Pos(1, 1, 0), new Pos(-1, 1, 0),
            new Pos(0, 1, -1), new Pos(0, 1, 1), lid)) targets.add(new Target(pos, 1, cube));
        var input = new PlanInput(targets, new MapWorldView(-1, 1, BlockRules.solid()), new Pos(0, 0, 3), PlannerConfig.defaults());
        var plan = new Planner(input).plan();
        var validation = PlanValidator.validate(input, plan);
        assertTrue(validation.ok(), validation.errors().toString());
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        int install = -1, fill = -1, close = -1;
        for (int i = 0; i < plan.steps().size(); i++) {
            var step = plan.steps().get(i);
            if (step.pos().equals(ladder) && step.type() == Plan.StepType.PLACE_DRY) install = i;
            if (step.pos().equals(ladder) && step.type() == Plan.StepType.WATERLOG) fill = i;
            if (step.pos().equals(lid) && step.type() == Plan.StepType.PLACE) close = i;
        }
        assertTrue(install >= 0 && fill > install && close > fill, plan.steps().toString());
        List<Plan.PlanStep> unfinished = plan.steps().stream().filter(s -> s.type() != Plan.StepType.WATERLOG).toList();
        assertFalse(PlanValidator.validate(input, new Plan(unfinished, plan.stats(), plan.log(), plan.startStand())).ok(),
            "a dry ladder is not a completed wet ladder");
    }
}
