package com.smartbuilder.planner.io;

import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.validate.PlanValidator;

import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

/** Human-readable text for a finished plan: what the owner reads and pastes to the planner ("plan-<name>.txt"). */
public final class PlanText {
    private PlanText() {
    }

    /** Summary: numbers, validator verdict, override/backtrack notes and the list of MANUAL blocks with reasons. */
    public static String summary(String name, String inputInfo, Plan plan, PlanValidator.Result validation, IntFunction<String> stateName) {
        return summary(name, inputInfo, plan, validation, stateName, null);
    }

    public static String summary(String name, String inputInfo, Plan plan, PlanValidator.Result validation,
                                 IntFunction<String> stateName, Integer carriedScaffold) {
        StringBuilder b = new StringBuilder();
        Plan.Stats st = plan.stats();
        b.append("SmartBuilder plan for \"").append(name).append("\"\n");
        b.append(inputInfo).append('\n');
        b.append("start stand (floor cell): ").append(plan.startStand()).append("\n\n");
        b.append("blocks placed           : ").append(st.placed()).append('\n');
        b.append("blocks MANUAL           : ").append(st.manual()).append('\n');
        b.append("temporary steps         : ").append(st.temps()).append("  (")
            .append(plan.count(Plan.StepType.PLACE_TEMP)).append(" scaffold placements, ")
            .append(plan.count(Plan.StepType.BREAK_TEMP)).append(" removals)\n");
        b.append("phase overrides         : ").append(st.overrides()).append("  (a later-phase block placed early so nothing got cut off)\n");
        b.append("backtracks              : ").append(st.backtracks()).append('\n');
        b.append("total steps             : ").append(st.steps()).append('\n');
        b.append("planning time           : ").append(st.planningMillis()).append(" ms\n\n");

        b.append("how much work for the player:\n");
        if (carriedScaffold != null) {
            b.append("  scaffold blocks needed: ").append(carriedScaffold)
                .append(" (carried stock for the largest climb, including reserve)\n");
        }
        for (String line : workLines(com.smartbuilder.planner.PlanMetrics.of(plan))) b.append("  ").append(line).append('\n');
        b.append('\n');

        b.append("independent validator   : ").append(validation.ok() ? "OK" : "FAILED (" + validation.errors().size() + " problems)")
            .append("  [").append(validation.millis()).append(" ms; replayed ").append(validation.steps()).append(" steps, ")
            .append(validation.manualJustified()).append(" MANUAL blocks confirmed impossible]\n");
        if (!validation.ok()) {
            int n = 0;
            for (String e : validation.errors()) {
                b.append("  - ").append(e).append('\n');
                if (++n >= 25) {
                    b.append("  ... ").append(validation.errors().size() - n).append(" more\n");
                    break;
                }
            }
        }
        b.append('\n');

        List<PlanStep> manual = plan.manualSteps();
        if (manual.isEmpty()) {
            b.append("MANUAL blocks: none - every block has a place in the plan.\n");
        } else {
            appendManual(b, manual, stateName);
        }
        List<String> log = plan.log();
        if (!log.isEmpty()) {
            b.append("\nPlanner notes (").append(log.size()).append("):\n");
            int n = 0;
            for (String l : log) {
                b.append("  ").append(l).append('\n');
                if (++n >= 60) {
                    b.append("  ... ").append(log.size() - n).append(" more\n");
                    break;
                }
            }
        }
        return b.toString();
    }

    /** How much work the plan is for the player, one line each (the summary file and {@code /sb plan} in chat show the same lines). */
    public static List<String> workLines(com.smartbuilder.planner.PlanMetrics m) {
        return List.of(
            String.format(Locale.ROOT, "temporary steps       : %d  (scaffold placements and removals)", m.tempSteps()),
            String.format(Locale.ROOT, "peak scaffold in world : %d  (most in place at once)", m.peakScaffold()),
            String.format(Locale.ROOT, "pillar up / down      : %d jump-placements, %d breaks under the feet", m.jumpPlacements(), m.breakBelow()),
            String.format(Locale.ROOT, "standing-spot changes : %d", m.standChanges()),
            String.format(Locale.ROOT, "walking distance      : about %.0f blocks", m.walkDistance()),
            String.format(Locale.ROOT, "highest spot climbed  : %d blocks above the start", m.maxClimb()),
            String.format(Locale.ROOT, "scaffold built twice  : %d blocks", m.rebuiltScaffold()),
            String.format(Locale.ROOT, "estimated build time  : %s (default speed)", m.timeText()));
    }

    /**
     * MANUAL blocks grouped so a person sees the real problem first: ROOT problems (the block's own reason) numbered #1, #2...,
     * then for each root the blocks that are only BLOCKED_BY it (directly or through other blocked blocks).
     */
    private static void appendManual(StringBuilder b, List<PlanStep> manual, IntFunction<String> stateName) {
        Map<Pos, PlanStep> byPos = new java.util.HashMap<>();
        for (PlanStep s : manual) byPos.put(s.pos(), s);
        List<PlanStep> roots = new java.util.ArrayList<>();
        for (PlanStep s : manual) if (s.reason() != Plan.ManualReason.BLOCKED_BY) roots.add(s);
        Map<Pos, Integer> number = new java.util.HashMap<>();
        for (int i = 0; i < roots.size(); i++) number.put(roots.get(i).pos(), i + 1);
        Map<Integer, List<PlanStep>> blockedBy = new java.util.TreeMap<>();
        List<PlanStep> unresolved = new java.util.ArrayList<>();
        for (PlanStep s : manual) {
            if (s.reason() != Plan.ManualReason.BLOCKED_BY) continue;
            Integer root = rootOf(s, byPos, number, new java.util.HashSet<>());
            if (root == null) unresolved.add(s);
            else blockedBy.computeIfAbsent(root, k -> new java.util.ArrayList<>()).add(s);
        }
        b.append("MANUAL blocks: ").append(manual.size()).append("  (").append(roots.size()).append(" root problem").append(roots.size() == 1 ? "" : "s")
            .append(", ").append(manual.size() - roots.size()).append(" only blocked by them)\n\n");
        b.append("ROOT problems - fix these first, the rest follows from them:\n");
        for (int i = 0; i < roots.size(); i++) {
            PlanStep s = roots.get(i);
            b.append(String.format(Locale.ROOT, "  #%d  %s  %s  %s%n", i + 1, s.pos(), stateName.apply(s.stateId()), s.reason()));
            b.append("        ").append(s.note()).append('\n');
        }
        for (Map.Entry<Integer, List<PlanStep>> e : blockedBy.entrySet()) {
            PlanStep root = roots.get(e.getKey() - 1);
            b.append("\nBlocked by root #").append(e.getKey()).append(" (").append(root.pos()).append(") - these work once it is placed by hand:\n");
            for (PlanStep s : e.getValue()) {
                b.append("    ").append(s.pos()).append("  ").append(stateName.apply(s.stateId())).append("  - needs ").append(s.blockedBy()).append(" first\n");
            }
        }
        if (!unresolved.isEmpty()) {
            b.append("\nBlocked by each other (no root found):\n");
            for (PlanStep s : unresolved) b.append("    ").append(s.pos()).append("  ").append(stateName.apply(s.stateId())).append("  - needs ").append(s.blockedBy()).append('\n');
        }
    }

    /** Number of the root a BLOCKED_BY step finally depends on (following chains of blocked blocks), or null. */
    private static Integer rootOf(PlanStep s, Map<Pos, PlanStep> byPos, Map<Pos, Integer> number, java.util.Set<Pos> seen) {
        if (!seen.add(s.pos())) return null;
        for (Pos p : s.blockedBy()) {
            Integer n = number.get(p);
            if (n != null) return n;
            PlanStep next = byPos.get(p);
            if (next != null) {
                Integer r = rootOf(next, byPos, number, seen);
                if (r != null) return r;
            }
        }
        return null;
    }

    /** One line per step, in order. */
    public static String steps(Plan plan, IntFunction<String> stateName) {
        StringBuilder b = new StringBuilder(plan.steps().size() * 90);
        int i = 0;
        for (PlanStep s : plan.steps()) {
            b.append(++i).append(' ').append(s.type()).append(' ').append(s.pos());
            if (s.type().consumesMaterials()) b.append(' ').append(stateName.apply(s.stateId()));
            if (s.type() == Plan.StepType.BREAK_WORLD || s.type() == Plan.StepType.RESTORE) b.append(' ').append(stateName.apply(s.stateId())).append(s.breakKind() == null ? "" : " (" + s.breakKind() + ")");
            if (s.type() == Plan.StepType.MANUAL) {
                b.append(' ').append(s.reason()).append(" - ").append(s.note());
            } else {
                b.append(" from stand ").append(s.stand()).append(String.format(Locale.ROOT, " (player at %.2f, %.2f)", s.px(), s.pz()));
                if (s.jump()) b.append(" (jumping)");
                if (s.sneak()) b.append(" (sneaking)");
                if (s.neighbor() != null) {
                    b.append(String.format(Locale.ROOT, " clicking %s face %s at %.2f,%.2f,%.2f", s.neighbor(), s.face(), s.hx(), s.hy(), s.hz()));
                }
                b.append(" [").append(s.phase()).append(']');
            }
            b.append('\n');
        }
        return b.toString();
    }
}
