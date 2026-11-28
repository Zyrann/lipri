package com.smartbuilder.execute;

import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.report.PlanReport;
import net.minecraft.block.BlockState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One plan step being carried out, a tick at a time. Every action re-checks the live world itself, never trusts the plan's
 * geometry for the click, and fills a {@link Record} for the build log (one line per step).
 */
abstract class Action {
    final int index;
    final PlanStep step;
    final BlockPos pos;
    final BlockState target;
    /** Where to stand (the plan's spot; a finish-only step finds one itself). Null = anywhere a click works. */
    StandHint hint;
    final Record rec = new Record();
    /** Set before a REPLAN caused by "no legal click": the neighbour the plan clicked. The next plan is told it cannot be clicked. */
    BlockPos failedNeighbour;
    /** Set before a REPLAN caused by "cannot see the block from the planned spot" (breaking scaffold): the stand (floor block) the plan broke it from. */
    BlockPos failedBreakStand;
    /** Set when the action stops for a MISSING_ITEM: the item that is not in the inventory (Stage 6: the session counts what is missing and waits for it). */
    net.minecraft.item.Item neededItem;
    /** Ticks the walker spent taking the player where this action wants him (counted by the session; the cleanup timing table's WALK). */
    int walkTicks;

    Action(int index, PlanStep step, BlockPos pos, BlockState target) {
        this.index = index;
        this.step = step;
        this.pos = pos;
        this.target = target;
        if (step.stand() == null) {
            this.hint = null;
        } else {
            BlockPos floor = new BlockPos(step.stand().x(), step.stand().y(), step.stand().z());
            this.hint = new StandHint(step.px(), StandHint.feetOn(floor), step.pz(), floor, step.sneak(),
                step.edge() ? .025 : Double.NaN, step.edge());
        }
    }

    /** One tick of work. */
    abstract Status tick(ExecContext c);

    /** What the player sees on the HUD as the current action. */
    abstract String describe();

    /** The action's own phase (CHECK, SOLVE, AIM, AIR...), for the movement trace and the correction log. */
    String phaseName() {
        return "";
    }

    /** Is the action itself moving the player right now (jumping, falling after breaking the block under him)? */
    boolean movingPlayer() {
        return false;
    }

    /**
     * The walker could not take the player where this action wanted him (no way, the spot cannot be stood on). True = handled here
     * (the build goes on); false = the session decides (re-plan, then MOVE_STUCK).
     */
    boolean walkFailed(ExecContext c, String kind, String message) {
        return false;
    }

    /** Called when the build pauses or stops in the middle of this action (let go of keys, stop mining). */
    void cancel(ExecContext c) {
    }

    /** The log line of a step: what was done, from where, looking where, clicking what, with which result. */
    static final class Record {
        Vec3d eye;
        float yaw, pitch;
        String click = "-";
        boolean sneak;
        int ticks, waitingTicks, retries;
        final List<String> extra = new ArrayList<>();

        void clickedFrom(ClientPlayerEntity p, String click) {
            eye = p.getEyePos();
            yaw = p.getYaw();
            pitch = p.getPitch();
            sneak = p.isSneaking();
            this.click = click;
        }

        String line(int index, PlanStep step, BlockPos pos, BlockState target, String result) {
            String eyeText = eye == null ? "-" : String.format(Locale.ROOT, "%.2f,%.2f,%.2f", eye.x, eye.y, eye.z);
            String look = eye == null ? "-" : String.format(Locale.ROOT, "yaw %.1f pitch %.1f", yaw, pitch);
            return String.format(Locale.ROOT, "#%s %s %s at %s | eye %s %s | %s | sneak %s | %s | %d ticks (%d waiting) | retries %d%s",
                index < 0 ? "finish" : String.valueOf(index + 1), step.action() + (step.type() == com.smartbuilder.planner.Plan.StepType.PLACE_TEMP ? "(temp)" : ""),
                target == null ? "?" : PlanReport.stateText(target), pos.toShortString(), eyeText, look, click, sneak ? "yes" : "no",
                result, ticks, waitingTicks, retries, extra.isEmpty() ? "" : " | " + String.join("; ", extra));
        }
    }
}
