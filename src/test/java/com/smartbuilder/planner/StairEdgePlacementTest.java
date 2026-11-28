package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import com.smartbuilder.walk.RouteBuilder;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StairEdgePlacementTest {
    @Test void crouchedRiserClickKeepsSupportAndRoutesThroughTheFloorCentre() {
        Grid grid = new Grid(-2, -2, -2, 4, 4, 2);
        for (int x = -2; x <= 4; x++) for (int z = -2; z <= 2; z++)
            grid.fill(grid.idx(x, -1, z), 1, BlockRules.solid());
        int floor = grid.idx(0, 0, 0), riser = grid.idx(1, 0, 0);
        grid.fill(floor, 1, BlockRules.solid());
        var walk = new Walk(grid, 3);
        var reach = new Reach(walk, grid.size);
        reach.recompute(floor);
        var placer = new Placer(grid, walk, reach, 4.25);
        var edge = placer.findStairRiserFromEdge(riser, floor);
        assertNotNull(edge);
        assertTrue(edge.edge() && edge.sneak());
        var route = RouteBuilder.build(grid, walk, floor, floor, edge.px(), edge.pz(), null);
        assertEquals(.5, route.nodes().getFirst().x());
        assertEquals(edge.px(), route.last().x());
        assertTrue(route.last().crouch());

        grid.set(riser, Grid.TEMP, BlockRules.solid());
        reach.recompute(floor);
        var mine = placer.findBreak(riser, floor);
        assertNotNull(mine);
        Pos stand = grid.pos(floor), target = grid.pos(riser);
        var cleanup = new Plan.PlanStep(Plan.StepType.BREAK_TEMP, target, Grid.TEMP, Phase.STRUCTURE,
            grid.pos(mine.stand()), mine.px(), mine.pz(), mine.sneak(), false, null, mine.dir(),
            mine.hx(), mine.hy(), mine.hz(), null, "", List.of());
        var terrain = new MapWorldView(-1, 1, BlockRules.solid()).put(stand, 1, BlockRules.solid());
        var input = new PlanInput(List.of(), terrain, stand.offset(Face.UP), PlannerConfig.defaults(), List.of());
        var stats = new Plan.Stats(2, 0, 2, 0, 0, 0, 0, 0);
        var valid = new Plan(List.of(edgeStep(target, stand, edge, true), cleanup), stats, List.of(), stand);
        var invalid = new Plan(List.of(edgeStep(target, stand, edge, false), cleanup), stats, List.of(), stand);
        assertTrue(PlanValidator.validate(input, valid).ok(), () -> PlanValidator.validate(input, valid).errors().toString());
        assertFalse(PlanValidator.validate(input, invalid).ok(), "the ordinary click cannot use an outside pose");
    }

    @Test void minesTheCoveredRiserFromThePreviousTread() {
        Pos floor = new Pos(0, 0, 0), riser = new Pos(1, 0, 0), tread = riser.offset(Face.UP);
        Grid grid = new Grid(-2, -2, -2, 4, 4, 2);
        grid.fill(grid.idx(floor), 1, BlockRules.solid());
        grid.fill(grid.idx(tread), 1, BlockRules.solid());
        grid.set(grid.idx(riser), Grid.TEMP, BlockRules.solid());
        var walk = new Walk(grid, 3);
        var reach = new Reach(walk, grid.size);
        reach.recompute(grid.idx(floor));
        var placer = new Placer(grid, walk, reach, 4.25);
        var click = placer.findStairRiserBreakFromEdge(grid.idx(riser), grid.idx(floor));
        assertNotNull(click);
        assertTrue(click.edge() && click.sneak());
        assertEquals(0, click.dir().dx, "mine a side perpendicular to the stair direction");

        var terrain = new MapWorldView(-1, 1, BlockRules.solid()).put(floor, 1, BlockRules.solid())
            .put(riser, 1, BlockRules.solid()).put(tread, 1, BlockRules.solid());
        var input = new PlanInput(List.of(), terrain, floor.offset(Face.UP), PlannerConfig.defaults(), List.of(riser));
        var stats = new Plan.Stats(1, 0, 1, 0, 0, 0, 0, 0);
        var marked = new Plan(List.of(edgeBreak(riser, floor, click, true)), stats, List.of(), floor);
        var ordinary = new Plan(List.of(edgeBreak(riser, floor, click, false)), stats, List.of(), floor);
        var result = PlanValidator.validate(input, marked);
        assertTrue(result.ok(), result.errors().toString());
        assertFalse(PlanValidator.validate(input, ordinary).ok());
    }

    private static Plan.PlanStep edgeBreak(Pos target, Pos floor, Placer.Option click, boolean edge) {
        return new Plan.PlanStep(Plan.StepType.BREAK_TEMP, target, Grid.TEMP, Phase.STRUCTURE, floor,
            click.px(), click.pz(), true, false, null, click.dir(), click.hx(), click.hy(), click.hz(),
            null, "", List.of(), null, edge);
    }

    private static Plan.PlanStep edgeStep(Pos target, Pos floor, Placer.Option click, boolean edge) {
        return new Plan.PlanStep(Plan.StepType.PLACE_TEMP, target, Grid.TEMP, Phase.STRUCTURE, floor,
            click.px(), click.pz(), true, false, floor, click.dir().opposite(), click.hx(), click.hy(), click.hz(),
            null, "", List.of(), null, edge);
    }
}
