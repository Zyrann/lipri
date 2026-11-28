package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.MapWorldView;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.Target;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 4: the executor re-plans in the MIDDLE of a build (something did not go as planned), with the player wherever the plan had left
 * him - on a scaffold pillar, on the half-built build - and this build's scaffold still standing. Every such re-plan must be complete
 * and pass the independent check. This replays the owner's farm plan step by step and plans again from many of those moments.
 */
class MidBuildReplanTest {
    private static final int TEMP_STATE = 1_000_000;
    /** The most blocks a re-plan may leave for the player (all justified by the independent check). */
    private static final int MAX_MANUAL = 3;

    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    /** What the world and the player look like after the first {@code n} steps of a plan. */
    private record Moment(int steps, String last, MapWorldView world, List<Target> remaining, Pos feet, List<Pos> temps) {
    }

    /** Replays the plan and calls {@code each} at every {@code stride}-th step, while the world is exactly as it is at that moment. */
    private static void replay(PlanInputFile.Data d, PlannerConfig cfg, int stride, java.util.function.Consumer<Moment> each) {
        PlanInput in0 = d.toPlanInput(cfg);
        Plan plan = new Planner(in0).plan();
        MapWorldView view = new MapWorldView();
        for (int i = 0; i < d.world().length; i += 5) {
            view.put(new Pos(d.world()[i], d.world()[i + 1], d.world()[i + 2]), d.world()[i + 3], d.rules().get(d.world()[i + 4]));
        }
        Map<Pos, Target> targetAt = new HashMap<>();
        for (Target t : in0.targets()) targetAt.put(t.pos(), t);
        Set<Pos> placed = new HashSet<>();
        List<Pos> temps = new ArrayList<>();
        Pos feet = in0.playerFeet();
        int n = 0;
        for (Plan.PlanStep s : plan.steps()) {
            if (s.type() == Plan.StepType.MANUAL) continue;
            n++;
            switch (s.type()) {
                case PLACE -> {
                    Target t = targetAt.get(s.pos());
                    view.put(s.pos(), t.stateId(), t.rules());
                    placed.add(s.pos());
                }
                case PLACE_TEMP -> {
                    view.put(s.pos(), TEMP_STATE, BlockRules.solid());
                    temps.add(s.pos());
                }
                case BREAK_TEMP -> {
                    view.put(s.pos(), 0, BlockRules.AIR);
                    temps.remove(s.pos());
                }
                default -> throw new IllegalStateException();
            }
            if (s.jump()) feet = new Pos(s.pos().x(), s.pos().y() + 1, s.pos().z());
            else if (s.type() == Plan.StepType.BREAK_TEMP && s.stand() != null && s.stand().equals(s.pos())) feet = new Pos(s.pos().x(), s.pos().y(), s.pos().z());
            else feet = new Pos(s.stand().x(), s.stand().y() + 1, s.stand().z());
            if (n % stride != 0) continue;
            List<Target> remaining = new ArrayList<>();
            for (Target t : in0.targets()) if (!placed.contains(t.pos())) remaining.add(t);
            each.accept(new Moment(n, s.type() + (s.jump() ? " jump" : "") + " " + s.pos() + " from " + s.stand(), view, remaining, feet, new ArrayList<>(temps)));
        }
    }

    @Test
    void farmReplansFromMidBuildMoments() throws IOException {
        PlannerConfig cfg = PlannerConfig.defaults().withMaxMillis(60_000);
        PlanInputFile.Data d = RealFarmTest.load(0);
        int[] bad = {0};
        StringBuilder report = new StringBuilder(), info = new StringBuilder();
        replay(d, cfg, Integer.getInteger("midbuild.stride", 9), m -> {
            if (m.remaining().isEmpty()) return;
            PlanInput in = new PlanInput(m.remaining(), m.world(), m.feet(), cfg, m.temps());
            Plan plan;
            try {
                plan = new Planner(in).plan();
            } catch (IllegalArgumentException e) {
                bad[0]++;
                report.append(String.format("after %d steps (%s): %s%n", m.steps(), m.last(), e.getMessage()));
                return;
            }
            PlanValidator.Result v = PlanValidator.validate(in, plan);
            // A re-plan may honestly leave a block or two for the player (the moves already made were the earlier plan's, and a block like
            // an observer that has to be placed looking up can have lost its chance); what it may never do is fail the independent check
            // (scaffold left, player stranded, an unjustified MANUAL) or give up on much of the build.
            if (v.ok() && !plan.manualSteps().isEmpty()) info.append(String.format("after %d steps: %d MANUAL (justified): %s%n", m.steps(), plan.manualSteps().size(),
                plan.manualSteps().stream().map(x -> x.pos() + " " + x.reason()).toList()));
            boolean ok = v.ok() && plan.manualSteps().size() <= MAX_MANUAL;
            if (!ok && java.util.Arrays.asList(System.getProperty("midbuild.detail", "").split(",")).contains(String.valueOf(m.steps()))) {
                Pos below = new Pos(m.feet().x(), m.feet().y() - 1, m.feet().z());
                System.out.println("DETAIL after " + m.steps() + " steps: feet " + m.feet() + ", floor cell " + below + " is "
                    + (m.temps().contains(below) ? "a TEMP block" : "not a temp (state " + m.world().stateAt(below.x(), below.y(), below.z()) + ")")
                    + ", temps " + m.temps());
                StringBuilder col = new StringBuilder();
                for (int y = below.y(); y >= below.y() - 10; y--) {
                    var r = m.world().rulesAt(below.x(), y, below.z());
                    col.append(y).append(':').append(m.world().stateAt(below.x(), y, below.z())).append(r.fullSolid() ? "S" : r.passable() ? "a" : "o").append(' ');
                }
                System.out.println("DETAIL column below the player: " + col);
                for (String l : plan.log()) System.out.println("DETAIL log: " + l);
                for (Plan.PlanStep ms : plan.manualSteps()) System.out.println("DETAIL manual: " + ms.pos() + " " + ms.reason() + " state " + ms.stateId() + " " + ms.note());
                System.out.println("DETAIL validator: " + v.errors());
                long temps = plan.steps().stream().filter(x -> x.type() == Plan.StepType.BREAK_TEMP).count();
                System.out.println("DETAIL plan: " + plan.steps().size() + " steps, " + temps + " BREAK_TEMP, " + plan.count(Plan.StepType.PLACE) + " PLACE, " + plan.count(Plan.StepType.PLACE_TEMP) + " PLACE_TEMP");
            }
            if (!ok) {
                bad[0]++;
                report.append(String.format("after %d steps (%s): player feet %s, %d temp block(s), %d block(s) left -> %d MANUAL, validator %s %s%n",
                    m.steps(), m.last(), m.feet(), m.temps().size(), m.remaining().size(), plan.manualSteps().size(), v.ok() ? "ok" : "FAILED",
                    v.ok() ? "" : v.errors().subList(0, Math.min(2, v.errors().size()))));
            }
        });
        System.out.println(info);
        System.out.println(report);
        assertTrue(bad[0] == 0, () -> bad[0] + " re-plan moment(s) failed:\n" + report);
    }
}
