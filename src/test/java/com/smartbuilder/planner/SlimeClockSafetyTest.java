package com.smartbuilder.planner;

import com.smartbuilder.planner.Redstone.Kind;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SlimeClockSafetyTest {
    @Test
    void finalLeverCheckIncludesTntAlreadyStandingOutsideTheSchematic() {
        Pos lever = new Pos(0, 1, 0);
        Pos tnt = new Pos(1, 1, 0);
        BlockRules switchRules = BlockRules.solid().withTraits(Traits.NONE.withRedstone(Redstone.of(Kind.SWITCH, Face.DOWN)));
        BlockRules tntRules = BlockRules.solid().withTraits(Traits.NONE.withRedstone(Redstone.of(Kind.TNT, null)));
        var view = new MapWorldView(0, 1, Rs.stone()).put(tnt, 2, tntRules);
        var input = new PlanInput(List.of(), view, new Pos(-1, 1, 0), PlannerConfig.defaults());

        assertNull(PlanValidator.poweredStandingTnt(input));
        view.put(lever, 3, switchRules);
        assertEquals(tnt, PlanValidator.poweredStandingTnt(input));
    }

    @Test
    void closingTheClockOnAReplanWaitsForRemoteConstruction() {
        Scene scene = new Scene();
        scene.legend.put('a', new Scene.Def(Rs.observer(Face.SOUTH), true));
        scene.legend.put('c', new Scene.Def(Rs.stone(), true));
        var crafter = Rs.stone().withTraits(Rs.stone().traits().withRedstone(new Redstone(Kind.CRAFTER, Face.WEST, true)));
        scene.legend.put('m', new Scene.Def(crafter, true));
        scene.def('B', Rs.observer(Face.NORTH));
        scene.def('D', Rs.dust());
        scene.def('X', Rs.stone());
        // From Slime1: a's rear conductor c powers m directly above it.
        // D on top of B creates the old phase relaxation; X is outside the machine's local guard.
        scene.layers("c......\na......\nB......", "m.....X\n.......\nD......");
        Planner p = new Planner(scene.input()).initForTest();
        Pos closing = new Pos(0, 0, 2);
        Pos dust = new Pos(0, 1, 2);
        assertTrue(p.redstone().relaxLast(List.of(p.g.idx(dust))), "exercise the dead-end relaxation on this replan");
        String note = p.redstone().gate(p.g.idx(closing));
        assertNotNull(note, "closing the clock fires the crafter before the distant target is built");
        assertTrue(note.contains("crafter"), note);
    }

    @Test
    void theLowerClockCannotFireWhileItsBranchObserversAreMissing() {
        Scene scene = new Scene();
        scene.legend.put('a', new Scene.Def(Rs.observer(Face.SOUTH), true));
        scene.legend.put('c', new Scene.Def(Rs.stone(), true));
        var crafter = Rs.stone().withTraits(Rs.stone().traits().withRedstone(Redstone.of(Kind.CRAFTER, Face.WEST)));
        scene.legend.put('m', new Scene.Def(crafter, true));
        scene.def('B', Rs.observer(Face.NORTH));
        scene.def('C', Rs.observer(Face.WEST));
        scene.def('D', Rs.observer(Face.SOUTH));
        // The Slime1 clock at 104,-58,6006/6007 and its two branches beside it.
        scene.layers("cD\naC\nB.", "m.\n..\n..");
        Planner p = new Planner(scene.input()).initForTest();
        var closing = new Pos(0, 0, 2);
        assertNull(p.redstone().gate(p.g.idx(new Pos(1, 0, 1))), "an inert branch can watch the installed clock member before closure");
        String note = p.redstone().gate(p.g.idx(closing));
        assertNotNull(note, "the standing crafter receives the clock pulse before the branch observers stand");
        assertTrue(note.contains("crafter"), note);

        PlanInput input = scene.input();
        var onlyClosing = input.targets().stream().filter(t -> t.pos().equals(closing)).toList();
        var cornerCut = new PlanInput(onlyClosing, input.world(), input.playerFeet(), input.config().withRedstoneGuard(false));
        Plan unsafe = new Planner(cornerCut).plan();
        assertEquals(1, unsafe.stats().placed(), "the unsafe first step must still be a legal physical placement");
        var checked = PlanValidator.validate(input, unsafe);
        assertFalse(checked.ok());
        assertTrue(checked.errors().stream().anyMatch(error -> error.contains("crafter") && error.contains("around it")
            && error.contains("hard redstone rule")), checked.errors().toString());
    }

    @Test
    void cleanupOrRecoveryStillAccountsForConstructionOmittedFromThePlan() {
        Scene scene = new Scene();
        scene.legend.put('a', new Scene.Def(Rs.observer(Face.SOUTH), true));
        scene.legend.put('c', new Scene.Def(Rs.stone(), true));
        var crafter = Rs.stone().withTraits(Rs.stone().traits().withRedstone(new Redstone(Kind.CRAFTER, Face.WEST, true)));
        scene.legend.put('m', new Scene.Def(crafter, true));
        scene.def('B', Rs.observer(Face.NORTH));
        scene.layers("c\na\nB", "m\n.\n.");
        Pos missing = new Pos(20, 0, 20);
        Planner planner = new Planner(scene.input().withDeferredConstruction(missing)).initForTest();
        String note = planner.redstone().gate(planner.g.idx(new Pos(0, 0, 2)));
        assertNotNull(note);
        assertTrue(note.contains(missing.toString()), note);
    }

    @Test
    void aCrafterDoesNotReadPowerAtTheCellAboveIt() {
        Scene scene = new Scene();
        var crafter = Rs.stone().withTraits(Rs.stone().traits().withRedstone(new Redstone(Kind.CRAFTER, Face.WEST, true)));
        scene.def('M', crafter);
        scene.def('S', Rs.redstoneBlock());
        scene.layers("M.", ".S");
        var guard = new Planner(scene.input()).initForTest().redstone();
        assertFalse(guard.poweredAt(guard.finishedPower(List.of(new Pos(1, 1, 0)), false), new Pos(0, 0, 0)));
    }

    @Test
    void theSlimeClockFeedsAllThreeCraftersThroughTheirConcreteFloors() {
        Scene scene = new Scene();
        var crafter = Rs.stone().withTraits(Rs.stone().traits().withRedstone(new Redstone(Kind.CRAFTER, Face.WEST, true)));
        scene.def('M', crafter);
        scene.def('A', Rs.observer(Face.SOUTH));
        scene.def('B', Rs.observer(Face.NORTH));
        scene.def('C', Rs.observer(Face.WEST));
        scene.layers(".#.\n#A.\nAC#\nB..", ".M.\nM..\n..M\n...");
        RedstoneGuard guard = new Planner(scene.input()).initForTest().redstone();
        var powered = guard.finishedPower(List.of(new Pos(0, 0, 2), new Pos(0, 0, 3)), false);
        for (Pos pos : List.of(new Pos(0, 1, 1), new Pos(2, 1, 2), new Pos(1, 1, 0))) {
            assertTrue(guard.poweredAt(powered, pos), pos.toString());
        }
    }
}
