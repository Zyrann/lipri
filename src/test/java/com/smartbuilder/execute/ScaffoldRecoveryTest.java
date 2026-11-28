package com.smartbuilder.execute;

import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.PlanMetrics;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class ScaffoldRecoveryTest {
    @Test void slimeShortageStopsMiningOnceThreeItemsActuallyEnterInventory() throws Exception {
        var data = PlanInputFile.read(Files.readString(Path.of("src/test/resources/regression/slime_shortage_cleanup.json")));
        var input = data.toPlanInput(PlannerConfig.defaults().withClearMode(PlannerConfig.ClearMode.OFF));
        var cleanup = new Planner(input).plan();
        var checked = PlanValidator.validate(input, cleanup);
        assertTrue(checked.ok(), checked.errors().toString());
        var owned = new HashSet<>(input.temps());
        assertEquals(62, owned.size());
        assertEquals(62, cleanup.steps().stream().filter(step -> step.type() == Plan.StepType.BREAK_TEMP)
            .map(Plan.PlanStep::pos).filter(owned::contains).distinct().count());
        var recovery = ScaffoldRecovery.Partial.start(2, 0, owned.size());
        int[] inventory = {0, 0, 1, 2}; // one of the four drops misses the player
        for (int i = 0; i < inventory.length; i++) {
            var step = cleanup.steps().get(i);
            boolean ownedBreak = step.type() == Plan.StepType.BREAK_TEMP && owned.contains(step.pos());
            assertEquals(ScaffoldRecovery.PartialNext.BREAK, recovery.next(inventory[i], i, ownedBreak));
            assertTrue(owned.remove(step.pos()));
        }
        assertEquals(ScaffoldRecovery.PartialNext.CONTINUE, recovery.next(3, inventory.length, true));
        assertEquals(58, owned.size());
    }

    @Test void unreachableDropsExhaustOnlyTheShortCleanupPrefix() {
        var recovery = ScaffoldRecovery.Partial.start(2, 0, 62);
        for (int i = 0; i < 5; i++) assertEquals(ScaffoldRecovery.PartialNext.BREAK, recovery.next(0, i, true));
        assertEquals(ScaffoldRecovery.PartialNext.FULL_CLEANUP, recovery.next(0, 5, true));
        assertEquals(ScaffoldRecovery.PartialNext.FULL_CLEANUP, recovery.next(0, 2, false));
    }

    @Test void continuationNeedsBothIndependentValidationAndRealStock() {
        assertFalse(ScaffoldRecovery.canContinue(false, true, 2, 3));
        assertFalse(ScaffoldRecovery.canContinue(true, false, 2, 3));
        assertFalse(ScaffoldRecovery.canContinue(true, true, 4, 3));
        assertTrue(ScaffoldRecovery.canContinue(true, true, 3, 3));
    }

    @Test void preflightAddsReserveToPlansThatUseScaffold() {
        assertEquals(68, PlanMetrics.scaffoldWithReserve(64, 4));
        assertEquals(64, PlanMetrics.scaffoldWithReserve(64, 0));
        assertEquals(0, PlanMetrics.scaffoldWithReserve(0, 4));
    }

    @Test void groundPickupCanTopUpAJustFundedClimbOncePerVisit() {
        var recovery = new ScaffoldRecovery();
        int carried = 2; // enough for the next Slime stair tread, before another drop can be collected
        int groundReserve = PlanMetrics.scaffoldWithReserve(3, 4);
        assertEquals(ScaffoldRecovery.StockNext.READY, ScaffoldRecovery.stockNext(2, carried, 0, 0, true));
        assertFalse(recovery.collectGroundReserve(groundReserve, carried, false));
        assertTrue(recovery.collectGroundReserve(groundReserve, carried, true));
        assertFalse(recovery.collectGroundReserve(groundReserve, carried, true));
        recovery.leftGround();
        assertFalse(recovery.collectGroundReserve(groundReserve, groundReserve, true));
        assertTrue(recovery.collectGroundReserve(groundReserve, carried, true));
    }

    @Test void aValidatedCleanupOnlyPlanIsNotJudgedByHowManyTargetsItPlaces() {
        // Slime run 12: 48 owned blocks, 122 validated cleanup steps, zero
        // placement targets. Descending discarded that recovery and replanned
        // 934 scaffold steps while the 48 old supports still stood.
        assertFalse(ScaffoldRecovery.preferGroundPlan(true, true, 0, 122));
    }

    @Test void constructionRetainsTheExistingHighStartCostThreshold() {
        assertTrue(ScaffoldRecovery.preferGroundPlan(true, false, 75, 863));
        assertFalse(ScaffoldRecovery.preferGroundPlan(true, false, 75, 700));
        assertFalse(ScaffoldRecovery.preferGroundPlan(false, false, 75, 863));
    }

    @Test void carriedShulkerOrMarkedStockIsFetchedBeforeAnyDroppedItemTrip() {
        assertEquals(ScaffoldRecovery.StockNext.FETCH, ScaffoldRecovery.stockNext(12,4,16,0,true));
        // Only extracting the real items makes the reserve ready.
        assertEquals(ScaffoldRecovery.StockNext.READY, ScaffoldRecovery.stockNext(12,12,8,0,true));
    }

    @Test void partialStorageIsFetchedBeforeCollectingTheGenuineRemainder() {
        assertEquals(ScaffoldRecovery.StockNext.FETCH, ScaffoldRecovery.stockNext(12,4,2,0,true));
        assertEquals(ScaffoldRecovery.StockNext.COLLECT, ScaffoldRecovery.stockNext(12,6,0,0,true));
        assertEquals(ScaffoldRecovery.StockNext.READY, ScaffoldRecovery.stockNext(12,12,0,0,true));
    }

    @Test void unknownSourcesAreInspectedAndUncollectedDropsAreNeverCreditedAsCarried() {
        assertEquals(ScaffoldRecovery.StockNext.FETCH, ScaffoldRecovery.stockNext(12,4,0,1,true));
        assertEquals(ScaffoldRecovery.StockNext.COLLECT, ScaffoldRecovery.stockNext(12,4,0,0,true));
        assertEquals(ScaffoldRecovery.StockNext.RECOVER, ScaffoldRecovery.stockNext(12,4,0,0,false));
    }

    @Test void slimeShortageOnAnOwnedPillarRequiresDescentBeforeAnotherPickup() {
        assertTrue(new ScaffoldRecovery().descend(2, 0, true, true));
    }

    @Test void sufficientStockAndGroundWorkNeverCauseARecoveryTrip() {
        var recovery = new ScaffoldRecovery();
        assertFalse(recovery.descend(2, 2, true, true));
        assertFalse(recovery.descend(2, 0, false, true));
        assertFalse(recovery.descend(2, 0, true, false));
        assertTrue(recovery.descend(2, 0, true, true));
    }

    @Test void scaffoldChurnAndReplansCannotRenewThreeAttempts() {
        var recovery = new ScaffoldRecovery();
        for (int i = 0; i < 3; i++) assertTrue(recovery.descend(2, 0, true, true));
        assertFalse(recovery.descend(2, 0, true, true));
        assertFalse(recovery.descend(2, 0, true, true));
        recovery.targetProgress();
        assertTrue(recovery.descend(2, 0, true, true));
    }
}
