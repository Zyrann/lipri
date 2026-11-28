package com.smartbuilder.planner.io;

import com.smartbuilder.planner.InTheWay;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.validate.PlanValidator;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A plan that the independent check accepts, or the nearest thing to one: when the check refuses a plan because a power source gets switched on while the
 * blocks around a machine are still to be built (a hard redstone rule), the planner's own power model missed a chain the check found - Bone Bottem, found in
 * the game 2026-10-03: a torch fed a piston through a repeater, an observer, a note block and a second observer, and the build stopped with "nothing was built".
 * The source the check names is then taken out of THIS plan and planned again; the verification sweep at the end of the build finds the empty cell and puts
 * the source in when nothing else is left to build - exactly "power sources last". At most {@link #MAX_DEFERRED} sources; a refusal of any other kind
 * is returned as it is.
 *
 * <p>The other way round is not a danger: when the check finds a block the planner LEFT to the owner "not justified" (the planner was more careful than
 * needed: Bone Bottem's water source next to an observer, found in the game 2026-10-03, stopped the sweep with "nothing was built"), the plan is used as it is
 * and the block stays the owner's - a refusal can cost completeness, never safety. Those lines are returned in {@link Result#overCareful}.
 */
public final class SafePlan {
    private SafePlan() {
    }

    static final int MAX_DEFERRED = 6;

    /** "... is powered (power comes from torch at 106,-58,4005 -> comparator at ..." : the cell of the source the check names. */
    private static final Pattern SOURCE = Pattern.compile("power comes from [a-z_ ]+ at (-?\\d+),(-?\\d+),(-?\\d+)");

    /**
     * @param planned  the last plan made (valid, unless something else than a power chain was wrong)
     * @param data     the plan input it was made from (without the deferred sources)
     * @param deferred the sources taken out of the plan, in the order the check named them
     * @param validation the check's verdict, with the "left to the owner without need" lines taken out (ok when nothing else is wrong)
     * @param overCareful what the check said about blocks left to the owner that it would have built
     */
    public record Result(InTheWay.Result planned, PlanInputFile.Data data, List<Pos> deferred, PlanValidator.Result validation, List<String> overCareful) {
    }

    public static Result plan(PlanInputFile.Data data, PlannerConfig config, List<Pos> temps) {
        PlanInputFile.Data work = data;
        List<Pos> deferred = new ArrayList<>();
        InTheWay.Result planned = InTheWay.plan(work.toPlanInput(config, temps));
        while (!planned.validation().ok() && deferred.size() < MAX_DEFERRED) {
            Pos source = sourceNamedBy(planned.validation().errors());
            if (source == null || deferred.contains(source) || !work.hasTarget(source)) break;
            deferred.add(source);
            work = work.withoutTargets(List.of(source));
            planned = InTheWay.plan(work.toPlanInput(config, temps));
        }
        PlanValidator.Result v = planned.validation();
        List<String> overCareful = new ArrayList<>();
        if (!v.ok() && !v.errors().isEmpty() && v.errors().stream().allMatch(SafePlan::isOverCareful)) {
            overCareful.addAll(v.errors());
            v = new PlanValidator.Result(true, List.of(), v.steps(), v.manualJustified(), v.millis());
        }
        return new Result(planned, work, List.copyOf(deferred), v, List.copyOf(overCareful));
    }

    /** "end: MANUAL(UNSAFE_REDSTONE) at 111,-57,4007 is not justified: ...": the planner left a block to the owner that the check would have built. */
    static boolean isOverCareful(String error) {
        return error.startsWith("end: MANUAL(") && error.contains(") at ") && error.contains(" is not justified");
    }

    /** The cell of the power source the first error talks about, or null if it is not a power-chain error. */
    static Pos sourceNamedBy(List<String> errors) {
        if (errors.isEmpty()) return null;
        Matcher m = SOURCE.matcher(errors.get(0));
        if (!m.find()) return null;
        return new Pos(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
    }
}
