package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.Redstone.Kind;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The power-model audit (PLANNER.md "Power-sensitive blocks"). Every block of 1.21.1 whose own state follows power - hopper ({@code enabled}), powered and
 * activator rails, doors, trapdoors, fence gates, note blocks, bells, redstone lamps, copper bulbs, skulls - is a CHANGE an observer can see, and the observer's
 * pulse powers whatever stands behind it. The model used to know that only for pistons, droppers, dispensers, crafters and TNT: the brewer's repeater
 * disabled two hoppers, the observer watching them pulsed and its dispenser fired (LESSONS.md S6-17), and {@code NoEarlyFiringTest} said "no firing".
 *
 * <p>Two kinds of test, for every block of the list. The MODEL test: switch a source on next to the block, an observer faces it, a dropper sits behind the
 * observer - the dropper is powered. The ORDER test: the same row with the source already standing in the world and the dust that completes the line a
 * target; the dust is in an early phase and the block the dropper still needs (a stone beside it) in the last one, so only the new rule keeps the plan from
 * powering the dropper while it is unfinished. The mutation check of each: the same row with the receiver unknown to the model gives the old answer, and the
 * independent validator (which knows the block) rejects the plan the old model made.
 */
class PowerSensitiveBlocksTest {
    /** The receivers whose state follows power on a side of the block itself (rails and doors have their own tests as well). */
    private static final String[] RECEIVERS = {"HOPPER", "POWERED_RAIL", "ACTIVATOR_RAIL", "DOOR", "TRAPDOOR", "FENCE_GATE", "NOTE_BLOCK", "BELL", "LAMP", "COPPER_BULB", "SKULL"};

    private static Pos p(int x, int y, int z) {
        return new Pos(x, y, z);
    }

    private static boolean machinePowered(Scene s, List<Pos> sources, Pos machine) {
        RedstoneGuard g = new Planner(s.input()).initForTest().redstone();
        return g.poweredAt(g.finishedPower(sources, false), machine);
    }

    private static int at(Plan plan, Pos pos) {
        for (int i = 0; i < plan.steps().size(); i++) {
            PlanStep st = plan.steps().get(i);
            if (st.type() == StepType.PLACE && st.pos().equals(pos)) return i;
        }
        return -1;
    }

    // ------------------------------------------------------------------------------------------------ the model

    /** source - block - (observer facing it, dropper behind the observer): south of the block. */
    private static Scene row(BlockRules block) {
        Scene s = new Scene();
        s.def('S', Rs.redstoneBlock());
        s.def('H', block);
        s.def('O', Rs.observer(Face.NORTH));
        s.def('M', Rs.dropper(Face.UP));
        s.layers("SH\n.O\n.M");
        return s;
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = {"HOPPER", "POWERED_RAIL", "ACTIVATOR_RAIL", "DOOR", "TRAPDOOR", "FENCE_GATE", "NOTE_BLOCK", "BELL", "LAMP", "COPPER_BULB", "SKULL"})
    void anObserverWatchingABlockThatFollowsPowerPulsesWhenThePowerArrives(Kind kind) {
        assertTrue(machinePowered(row(Rs.receiver(kind)), List.of(p(0, 0, 0)), p(1, 0, 2)), kind + ": the hopper / door / lamp changed, so the observer pulsed and the dropper fired");
        // the mutation: a block the model does not know changes nothing - the old answer
        assertFalse(machinePowered(row(Rs.unmodelled(kind)), List.of(p(0, 0, 0)), p(1, 0, 2)), kind + ": the old model");
        // no power, no change
        assertFalse(machinePowered(row(Rs.receiver(kind)), List.of(), p(1, 0, 2)), kind + ": nothing on, nothing changes");
    }

    @Test
    void everyBlockOnTheAuditListIsAReceiverAndNothingElseIs() {
        for (String name : RECEIVERS) assertTrue(Redstone.of(Kind.valueOf(name), null).isReceiver(), name);
        long receivers = java.util.Arrays.stream(Kind.values()).filter(k -> Redstone.of(k, null).isReceiver()).count();
        assertEquals(RECEIVERS.length, receivers, "a new receiver kind must be on the audit list (and in PLANNER.md)");
        // machines, relays and TNT change with power too, through their own rules
        for (Kind k : new Kind[]{Kind.PISTON, Kind.DISPENSER, Kind.CRAFTER, Kind.TNT, Kind.DUST, Kind.REPEATER, Kind.COMPARATOR}) assertTrue(Redstone.of(k, null).reactsToPower(), k.name());
        for (Kind k : new Kind[]{Kind.NONE, Kind.BLOCK, Kind.TORCH, Kind.SWITCH, Kind.PLATE, Kind.SOURCE, Kind.OBSERVER}) assertFalse(Redstone.of(k, null).reactsToPower(), k.name());
        assertTrue(Redstone.of(Kind.COPPER_BULB, null).isMachine(), "the bulb's light flips on every rising edge");
        assertFalse(Redstone.of(Kind.LAMP, null).isMachine(), "a lamp only follows the power");
    }

    @Test
    void aDoorChangesWhenEitherHalfGetsPower() {
        // DoorBlock.neighborUpdate: isReceivingRedstonePower(pos) || isReceivingRedstonePower(the other half): the source touches the LOWER half, the observer watches the UPPER one
        Scene s = new Scene();
        s.def('S', Rs.redstoneBlock());
        s.def('H', Rs.receiver(Kind.DOOR));
        s.def('O', Rs.observer(Face.NORTH));
        s.def('M', Rs.dropper(Face.UP));
        s.layers("SH\n..\n..", ".H\n.O\n.M");
        assertTrue(machinePowered(s, List.of(p(0, 0, 0)), p(1, 1, 2)));
        // two cells above is not the other half
        Scene far = new Scene();
        far.def('S', Rs.redstoneBlock());
        far.def('H', Rs.receiver(Kind.DOOR));
        far.def('O', Rs.observer(Face.NORTH));
        far.def('M', Rs.dropper(Face.UP));
        far.layers("SH\n..\n..", "..\n..\n..", ".H\n.O\n.M");
        assertFalse(machinePowered(far, List.of(p(0, 0, 0)), p(1, 2, 2)));
    }

    private static Scene railRow(int length, boolean alternate) {
        Scene s = new Scene();
        s.def('S', Rs.redstoneBlock());
        s.def('A', Rs.receiver(Kind.POWERED_RAIL));
        s.def('B', Rs.receiver(Kind.ACTIVATOR_RAIL));
        s.def('O', Rs.observer(Face.NORTH));
        s.def('M', Rs.dropper(Face.UP));
        StringBuilder rails = new StringBuilder("S");
        for (int i = 0; i < length; i++) rails.append(alternate && i == 3 ? 'B' : 'A');
        // the observer stands south of the LAST rail, the dropper behind it
        StringBuilder obs = new StringBuilder(".".repeat(length)).append('O');
        StringBuilder mach = new StringBuilder(".".repeat(length)).append('M');
        s.layers(rails + "\n" + obs + "\n" + mach);
        return s;
    }

    @Test
    void aPoweredRailPowersTheNextEightOfItsOwnKindAndNoMore() {
        // PoweredRailBlock.isPoweredByOtherRails: the rail it asks about is at most 8 rails away, and that one must receive power itself
        assertTrue(machinePowered(railRow(1, false), List.of(p(0, 0, 0)), p(1, 0, 2)), "the rail next to the source");
        assertTrue(machinePowered(railRow(9, false), List.of(p(0, 0, 0)), p(9, 0, 2)), "the ninth rail is the eighth beyond the first");
        assertFalse(machinePowered(railRow(10, false), List.of(p(0, 0, 0)), p(10, 0, 2)), "the tenth rail is out of reach");
        assertFalse(machinePowered(railRow(6, true), List.of(p(0, 0, 0)), p(6, 0, 2)), "an activator rail in the line breaks the chain: rails chain with their own kind only");
    }

    @Test
    void anObserverAlsoSeesDustCarryASignalAndAMachineMove() {
        // dust: its power level changes the moment the source goes on (RedstoneWireBlock)
        Scene dust = new Scene();
        dust.def('S', Rs.redstoneBlock());
        dust.def('D', Rs.dust());
        dust.def('O', Rs.observer(Face.NORTH));
        dust.def('M', Rs.dropper(Face.UP));
        dust.layers("SD\n.O\n.M");
        assertTrue(machinePowered(dust, List.of(p(0, 0, 0)), p(1, 0, 2)), "the observer sees the dust change");
        // a piston: its head comes out (extended)
        Scene piston = new Scene();
        piston.def('S', Rs.redstoneBlock());
        piston.def('P', Rs.piston(Face.EAST));
        piston.def('O', Rs.observer(Face.NORTH));
        piston.def('M', Rs.dropper(Face.UP));
        piston.layers("SP\n.O\n.M");
        assertTrue(machinePowered(piston, List.of(p(0, 0, 0)), p(1, 0, 2)), "the observer sees the piston change");
    }

    // ------------------------------------------------------------------------------------------------ the order

    /**
     * World: a redstone block (0,0,0), the receiver (2,0,0), an observer (2,0,1) facing it, a dropper (2,0,2) behind the observer. Targets: dust (1,0,0), which
     * completes the line from the redstone block to the receiver, in the FIRST phase; and a stone beside the dropper (3,0,2) in the LAST phase.
     */
    private static Scene orderScene(BlockRules receiver) {
        Scene s = new Scene();
        s.legend.put('W', new Scene.Def(Rs.redstoneBlock(), true));
        s.legend.put('h', new Scene.Def(receiver, true));
        s.legend.put('o', new Scene.Def(Rs.observer(Face.NORTH), true));
        s.legend.put('m', new Scene.Def(Rs.dropper(Face.UP), true));
        s.def('D', Rs.dust().withPhase(Phase.STRUCTURE));
        s.def('#', Rs.stone().withPhase(Phase.FLUIDS));
        s.layers("WDh\n..o\n..m#");
        return s;
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = {"HOPPER", "POWERED_RAIL", "ACTIVATOR_RAIL", "DOOR", "TRAPDOOR", "FENCE_GATE", "NOTE_BLOCK", "BELL", "LAMP", "COPPER_BULB", "SKULL"})
    void powerThatReachesABlockTheObserverWatchesWaitsUntilTheMachineBehindItIsFinished(Kind kind) {
        Scene s = orderScene(Rs.receiver(kind));
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), kind + ": " + o.validation().errors());
        assertTrue(o.plan().manualSteps().isEmpty(), kind + ": " + o.plan().manualSteps());
        int dust = at(o.plan(), p(1, 0, 0)), stone = at(o.plan(), p(3, 0, 2));
        assertTrue(dust >= 0 && stone >= 0 && stone < dust, kind + ": the stone beside the dropper (step " + stone + ") comes before the dust that powers the receiver (step " + dust + ")");
        List<String> early = PlanValidator.earlyFirings(o.in(), o.plan());
        assertTrue(early.isEmpty(), kind + ": " + early);
    }

    @ParameterizedTest
    @EnumSource(value = Kind.class, names = {"HOPPER", "POWERED_RAIL", "ACTIVATOR_RAIL", "DOOR", "TRAPDOOR", "FENCE_GATE", "NOTE_BLOCK", "BELL", "LAMP", "COPPER_BULB", "SKULL"})
    void theModelWithoutTheBlockLetsTheEarlyPowerThroughAndTheCheckerCatchesIt(Kind kind) {
        // the old model: the receiver is just a block. The soft order puts the dust first, the dropper fires while the stone beside it is missing...
        Scene old = orderScene(Rs.unmodelled(kind));
        Scene.Outcome o = old.run();
        int dust = at(o.plan(), p(1, 0, 0)), stone = at(o.plan(), p(3, 0, 2));
        assertTrue(dust >= 0 && dust < stone, kind + ": the old model places the dust first (dust " + dust + ", stone " + stone + ")");
        // ... and the independent check, which knows the block, rejects that plan
        PlanValidator.Result judged = PlanValidator.validate(orderScene(Rs.receiver(kind)).input(), o.plan());
        assertFalse(judged.ok(), kind + ": the checker must reject the plan the old model made");
        assertTrue(String.join(" ", judged.errors()).contains("dispenser"), kind + ": " + judged.errors());
    }

    @Test
    void anObserverNextToABlockThatHasAlreadyChangedIsStillTreatedAsPulsing() {
        // the dust, the hopper and the dropper stand already (a re-plan of a running build): the hopper changed long ago, so an observer put there now would
        // really see nothing. The model is a SUPERSET on purpose (a pulse that has happened is kept on, like a source that is switched on): the observer
        // waits for the stone beside the dropper, and the planner and the independent check agree on that - neither can blame a later placement for it
        Scene s = new Scene();
        s.legend.put('W', new Scene.Def(Rs.redstoneBlock(), true));
        s.legend.put('d', new Scene.Def(Rs.dust(), true));
        s.legend.put('h', new Scene.Def(Rs.receiver(Kind.HOPPER), true));
        s.legend.put('m', new Scene.Def(Rs.dropper(Face.UP), true));
        s.def('O', Rs.observer(Face.NORTH));
        s.def('#', Rs.stone().withPhase(Phase.OBSERVERS));
        s.layers("Wdh\n..O\n..m#");
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), o.validation().errors().toString());
        assertTrue(o.plan().manualSteps().isEmpty(), o.plan().manualSteps().toString());
        assertTrue(at(o.plan(), p(3, 0, 2)) < at(o.plan(), p(2, 0, 1)), "the stone first, then the observer");
    }

    @Test
    void aCopperBulbIsAMachineBecauseItsLightFlipsOnEveryRisingEdge() {
        // BulbBlock.update toggles lit on each rising edge: power that reaches the bulb while the stone beside it is still missing is an early edge
        assertTrue(Redstone.of(Kind.COPPER_BULB, null).isMachine());
        Scene s = new Scene();
        s.legend.put('W', new Scene.Def(Rs.redstoneBlock(), true));
        s.def('D', Rs.dust().withPhase(Phase.STRUCTURE));
        s.def('B', Rs.receiver(Kind.COPPER_BULB).withPhase(Phase.STRUCTURE));
        s.def('#', Rs.stone().withPhase(Phase.FLUIDS));
        s.layers("WDB#");
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), o.validation().errors().toString());
        assertTrue(at(o.plan(), p(3, 0, 0)) < at(o.plan(), p(2, 0, 0)), "the stone beside the bulb comes before the bulb (the dust is not the last link: the bulb itself completes the line)");
        // the mutation: the bulb unknown to the model lets the dust come first, and the checker rejects that plan
        Scene old = new Scene();
        old.legend.put('W', new Scene.Def(Rs.redstoneBlock(), true));
        old.def('D', Rs.dust().withPhase(Phase.STRUCTURE));
        old.def('B', Rs.unmodelled(Kind.COPPER_BULB).withPhase(Phase.STRUCTURE));
        old.def('#', Rs.stone().withPhase(Phase.FLUIDS));
        old.layers("WDB#");
        Scene.Outcome oldPlan = old.run();
        assertTrue(at(oldPlan.plan(), p(2, 0, 0)) < at(oldPlan.plan(), p(3, 0, 0)), "the old model puts the bulb first");
        assertFalse(PlanValidator.validate(s.input(), oldPlan.plan()).ok());
    }
}
