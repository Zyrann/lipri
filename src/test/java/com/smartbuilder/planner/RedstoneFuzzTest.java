package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Random redstone structures (stone, glass, dust, torches, redstone blocks, levers, pistons, droppers, observers, repeaters, comparators, TNT) planned
 * with the hard rules on. The planner's power model (a push) and the validator's (a pull, written separately) must agree: whatever the planner builds,
 * the independent check accepts - no machine fires early, no observer sees a change, no source comes before what it powers. A third of the blocks get a
 * RANDOM phase, so the soft order is wrong about as often as it is right. {@code -Dfuzz.cases=N} sets the number of structures.
 */
class RedstoneFuzzTest {
    private static final int CASES = Integer.getInteger("fuzz.cases", 220);

    private record Block(char id, BlockRules rules) {
    }

    /** The blocks whose state follows power (the power-model audit): a random structure may contain them as well. */
    private static final Redstone.Kind[] RECEIVERS = {Redstone.Kind.HOPPER, Redstone.Kind.POWERED_RAIL, Redstone.Kind.ACTIVATOR_RAIL, Redstone.Kind.DOOR,
        Redstone.Kind.TRAPDOOR, Redstone.Kind.FENCE_GATE, Redstone.Kind.NOTE_BLOCK, Redstone.Kind.BELL, Redstone.Kind.LAMP, Redstone.Kind.COPPER_BULB, Redstone.Kind.SKULL};

    private static BlockRules randomBlock(Random r) {
        return randomBlock(r, false);
    }

    private static BlockRules randomBlock(Random r, boolean receivers) {
        if (receivers && r.nextDouble() < 0.16) return Rs.receiver(RECEIVERS[r.nextInt(RECEIVERS.length)]);
        Face[] horizontal = Face.HORIZONTAL;
        Face any = Face.ALL[r.nextInt(6)];
        Face h = horizontal[r.nextInt(4)];
        double d = r.nextDouble();
        BlockRules b;
        if (d < 0.36) b = Rs.stone();
        else if (d < 0.40) b = Rs.glass();
        else if (d < 0.50) b = Rs.dust();
        else if (d < 0.56) b = Rs.torch();
        else if (d < 0.60) b = Rs.redstoneBlock();
        else if (d < 0.63) b = Rs.lever(h);
        else if (d < 0.71) b = Rs.piston(any);
        else if (d < 0.77) b = Rs.dropper(any);
        else if (d < 0.88) b = Rs.observer(any);
        else if (d < 0.92) b = Rs.repeater(h);
        else if (d < 0.95) b = Rs.comparator(h);
        else b = Rs.tnt();
        if (r.nextInt(3) == 0 && b.redstone().kind() != Redstone.Kind.TNT) b = b.withPhase(Phase.values()[r.nextInt(5)]);
        return b;
    }

    static Scene structure(long seed, boolean confirmTnt) {
        return structure(seed, confirmTnt, false);
    }

    static Scene structure(long seed, boolean confirmTnt, boolean receivers) {
        Random r = new Random(seed);
        Scene s = new Scene();
        Map<String, Integer> ids = new HashMap<>();
        for (int y = 0; y < 3; y++) {
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 4; x++) {
                    if (r.nextDouble() > (y == 0 ? 0.62 : 0.34)) continue;
                    BlockRules rules = randomBlock(r, receivers);
                    int id = ids.computeIfAbsent(rules.toString(), k -> ids.size() + 1);
                    s.targets.add(new Target(new Pos(x, y, z), id, rules));
                }
            }
        }
        s.playerFeet = new Pos(-2, 0, -2);
        s.config = s.config.withConfirmTnt(confirmTnt).withMaxMillis(20_000);
        return s;
    }

    static String draw(Scene s) {
        StringBuilder b = new StringBuilder();
        for (Target t : s.targets) b.append(t.pos()).append(' ').append(t.rules().redstone()).append(" phase=").append(t.rules().phase()).append('\n');
        return b.toString();
    }

    @Test
    void whateverThePlannerBuildsTheIndependentCheckAccepts() {
        int withSources = 0, unsafe = 0, placed = 0;
        List<String> failures = new ArrayList<>();
        for (int i = 0; i < CASES; i++) {
            Scene s = structure(1000L + i, i % 2 == 0);
            if (s.targets.isEmpty()) continue;
            Scene.Outcome o = s.run();
            boolean anySource = s.targets.stream().anyMatch(t -> t.rules().redstone().isSource());
            if (anySource) withSources++;
            for (Plan.PlanStep m : o.plan().manualSteps()) if (m.reason() == Plan.ManualReason.UNSAFE_REDSTONE) unsafe++;
            placed += o.placed();
            if (!o.validation().ok()) {
                StringBuilder man = new StringBuilder();
                for (Plan.PlanStep m : o.plan().manualSteps()) man.append("  MANUAL ").append(m.pos()).append(' ').append(m.reason()).append(": ").append(m.note()).append('\n');
                failures.add("case " + i + " (seed " + (1000L + i) + ")\n" + draw(s) + "errors: " + o.validation().errors() + "\n" + man);
            }
            if (failures.size() >= 3) break;
        }
        System.out.println("REDSTONE FUZZ: " + CASES + " structures, " + withSources + " with a source, " + unsafe + " refusals (UNSAFE_REDSTONE), " + placed + " blocks placed");
        assertTrue(failures.isEmpty(), () -> String.join("\n----\n", failures));
    }

    @Test
    void whateverThePlannerBuildsWithReceiversInTheStructureTheIndependentCheckAccepts() {
        // the same comparison with hoppers, rails, doors, trapdoors, gates, note blocks, bells, lamps, copper bulbs and skulls mixed in: the planner's push
        // model and the checker's pull model are written apart, so a disagreement about "the observer saw that block change" shows here
        int withReceivers = 0, unsafe = 0, placed = 0;
        List<String> failures = new ArrayList<>();
        for (int i = 0; i < CASES; i++) {
            Scene s = structure(20_000L + i, i % 2 == 0, true);
            if (s.targets.isEmpty()) continue;
            Scene.Outcome o = s.run();
            if (s.targets.stream().anyMatch(t -> t.rules().redstone().isReceiver())) withReceivers++;
            for (Plan.PlanStep m : o.plan().manualSteps()) if (m.reason() == Plan.ManualReason.UNSAFE_REDSTONE) unsafe++;
            placed += o.placed();
            if (!o.validation().ok()) {
                StringBuilder man = new StringBuilder();
                for (Plan.PlanStep m : o.plan().manualSteps()) man.append("  MANUAL ").append(m.pos()).append(' ').append(m.reason()).append(": ").append(m.note()).append('\n');
                failures.add("case " + i + " (seed " + (20_000L + i) + ")\n" + draw(s) + "errors: " + o.validation().errors() + "\n" + man);
            }
            if (failures.size() >= 3) break;
        }
        System.out.println("REDSTONE FUZZ (receivers): " + CASES + " structures, " + withReceivers + " with a receiver, " + unsafe + " refusals (UNSAFE_REDSTONE), " + placed + " blocks placed");
        assertTrue(failures.isEmpty(), () -> String.join("\n----\n", failures));
        assertTrue(withReceivers > CASES / 2, "the structures hardly contain a receiver");
    }

    @Test
    void theSameStructuresPlannedWithTheRulesOffAreCaughtOftenEnough() {
        // the mutation check for the whole suite: with the rules switched off the plans are still valid in every OTHER way, and the independent check
        // (rules on) must reject a good part of them - otherwise the fuzz test above would prove nothing
        int caught = 0, ran = 0;
        for (int i = 0; i < 120; i++) {
            Scene s = structure(5000L + i, true);
            if (s.targets.isEmpty()) continue;
            s.config = s.config.withRedstoneGuard(false);
            Scene.Outcome o = s.run();
            PlanInput in = s.input();
            PlanInput on = new PlanInput(in.targets(), in.world(), in.playerFeet(), in.config().withRedstoneGuard(true), in.temps(), in.breakVetoes(), in.clear(),
                in.clearable(), in.keep());
            ran++;
            if (!PlanValidator.validate(on, o.plan()).ok()) caught++;
        }
        System.out.println("REDSTONE MUTATION: " + caught + " of " + ran + " plans made without the rules are rejected by the checker");
        assertTrue(caught >= ran / 10, "the rules-off plans are almost never rejected (" + caught + " of " + ran + "): the fuzz structures do not exercise the rules");
    }
}
