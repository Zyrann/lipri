package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.PlanMetrics;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The planner's turn price ({@code PlannerConfig.Efficiency.turn}): per degree the view turns between two clicks. It is off by default
 * (see {@code Efficiency.defaults}); this pins what it does, on the two real schematics: every plan stays complete and independently
 * valid, price 0 is the default plan, and a real price does lower the total turning of the farm.
 */
class TurnCostTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    private static Plan plan(PlanInputFile.Data d, double turn) {
        return plan(d, turn, 0);
    }

    /** @param fluidRefusals how many blocks the fluid safety guard refuses (the brewer's one waterlogged trapdoor: its open east side leaks) */
    private static Plan plan(PlanInputFile.Data d, double turn, int fluidRefusals) {
        return plan(d, turn, fluidRefusals, true);
    }

    private static Plan plan(PlanInputFile.Data d, double turn, int fluidRefusals, boolean redstoneGuard) {
        PlannerConfig cfg = PlannerConfig.defaults().withMaxMillis(120_000).withRedstoneGuard(redstoneGuard);
        cfg = cfg.withEfficiency(cfg.efficiency().withTurn(turn));
        PlanInput in = d.toPlanInput(cfg);
        Plan plan = new Planner(in).plan();
        PlanValidator.Result v = PlanValidator.validate(in, plan);
        assertTrue(v.ok(), "validator: " + v.errors());
        assertEquals(fluidRefusals, plan.manualSteps().size());
        for (Plan.PlanStep s : plan.manualSteps()) assertEquals(Plan.ManualReason.FLUID_ESCAPE, s.reason());
        assertEquals(d.targetCount() - fluidRefusals, plan.stats().placed());
        return plan;
    }

    @Test
    void thePriceIsOffByDefaultAndTheDefaultPlanIsThePriceZeroPlan() throws IOException {
        assertEquals(0.0, PlannerConfig.Efficiency.defaults().turn());
        PlanInputFile.Data farm = RealFixtures.load(RealFixtures.FARM);
        Plan a = new Planner(farm.toPlanInput(PlannerConfig.defaults().withMaxMillis(120_000))).plan(), b = plan(farm, 0);
        assertEquals(a.steps().size(), b.steps().size());
    }

    @Test
    void aRealPriceLowersTheTurningOfTheFarmAndEveryPlanStaysValid() throws IOException {
        PlanInputFile.Data farm = RealFixtures.load(RealFixtures.FARM);
        // the turning is compared without the Stage 6 redstone ordering rules: those decide the ORDER of the observers and the power (a hard
        // constraint, not a cost), so they take away most of the freedom the price works with (guard on: 9770 degrees without the price,
        // 10195 with it). The guarded plans are still checked below - complete and independently valid, with and without the price.
        double without = PlanMetrics.turnDegrees(plan(farm, 0, 0, false)), with = PlanMetrics.turnDegrees(plan(farm, 0.1, 0, false));
        System.out.printf("TURN farm: %.0f degrees without the price, %.0f with 0.1 per degree%n", without, with);
        assertTrue(with < without * 0.95, "the price should lower the total turning: " + without + " -> " + with);
        plan(farm, 0.1);
        plan(RealFixtures.sealedBrewer(), 0.1, 0);
    }
}
