package com.smartbuilder.watch;

import com.smartbuilder.planner.Plan.ManualReason;

import java.util.Locale;

/**
 * WHY a block is not done (Stage 6, CLAUDE.md "THE #1 RULE", point 6). One of eight reasons, whether it comes from the planner (a MANUAL step), from the
 * executor (a click the server did not accept, a walk with no way) or from the watchdog (nothing placed for N seconds). Every stuck line in the build log
 * and every line of the "left for you" report carries one of these names, so the owner can send the log and a planner reads the cause off the first word.
 *
 * <p>Pure Java (no Minecraft imports): the rules that turn the executor's failure kinds and messages into these names are unit-tested.
 */
public enum StuckKind {
    /** There is no standing spot within reach of the cell, or nothing leads to one. */
    UNREACHABLE("no spot to stand on within reach, or no way to it"),
    /** No neighbour face can be clicked: nothing to rest on, nothing in sight, no look gives the state. */
    NO_FACE("nothing it can be placed against from where the player can stand"),
    /** The item the step needs is not in the inventory (any more). */
    MISSING_ITEM("the item is not in the inventory"),
    /** The way to the standing spot is blocked (walls, a drop, a pillar that cannot be climbed). */
    PATH_BLOCKED("the way to the standing spot is blocked"),
    /** Another block sits in the cell (or in the way) and cannot be taken out, or came back wrong. */
    WRONG_BLOCK("another block is in the way or came out wrong"),
    /** The click was made and the server (or the anti-cheat) did not accept it. */
    SERVER_REJECTED("the server did not accept the click"),
    /** A redstone safety rule keeps the block out: placing it would make something fire while the build is unfinished. */
    UNSAFE_REDSTONE("a redstone safety rule keeps it out"),
    /** Placing its water or lava would let the fluid escape into cells the schematic keeps dry. */
    FLUID_ESCAPE("its water or lava would escape");

    private final String words;

    StuckKind(String words) {
        this.words = words;
    }

    /** The reason in plain words (what the owner reads). */
    public String words() {
        return words;
    }

    /** The planner's reason a block was left MANUAL, as one of the eight. */
    public static StuckKind of(ManualReason r) {
        return switch (r) {
            case UNREACHABLE, ENCLOSED, BUDGET_EXCEEDED, CLEAR_UNREACHABLE -> UNREACHABLE;
            case NO_FACE, NO_LOS, SUPPORT_MISSING, ATTACH_MISSING, ORIENTATION_IMPOSSIBLE, BLOCKED_BY -> NO_FACE;
            case OCCUPIED, UNBREAKABLE, HOLDS_UP -> WRONG_BLOCK;
            case UNSAFE_REDSTONE -> UNSAFE_REDSTONE;
            case FLUID_ESCAPE, WOULD_FLOOD -> FLUID_ESCAPE;
        };
    }

    /**
     * An executor failure or re-plan reason as one of the eight. {@code kind} is the {@code Status.fail} kind ("MISSING_ITEM", "ANTICHEAT_REJECTED",
     * "PLACEMENT_FAILED", "WRONG_STATE", "JUMP_FAILED", "BREAK_FAILED", "UNSUPPORTED", "MOVE_STUCK") or null for a re-plan; {@code message} is the executor's own
     * sentence. The message decides where the kind alone is not enough (a click that could not be made says NO_FACE, one the server reverted says
     * SERVER_REJECTED).
     */
    public static StuckKind classify(String kind, String message) {
        String k = kind == null ? "" : kind;
        String m = message == null ? "" : message.toLowerCase(Locale.ROOT);
        switch (k) {
            case "MISSING_ITEM":
                return MISSING_ITEM;
            case "ANTICHEAT_REJECTED":
                return SERVER_REJECTED;
            case "WRONG_STATE":
                return WRONG_BLOCK;
            case "MOVE_STUCK":
            case "JUMP_FAILED":
                return PATH_BLOCKED;
            case "UNSUPPORTED":
                return m.contains("not a block item") ? MISSING_ITEM : WRONG_BLOCK; // (no tool can mine it, refusing to break it)
            case "PLACEMENT_FAILED":
            case "BREAK_FAILED":
                if (m.contains("clean click") || m.contains("crosshair") || m.contains("no legal click")) return NO_FACE;
                return SERVER_REJECTED; // (no answer within N ticks, reverted, changed nothing)
            default:
                break;
        }
        // a re-plan or a watchdog line: the executor's own words
        if (m.contains("missing") || m.contains("no ") && m.contains(" left")) return MISSING_ITEM;
        if (m.contains("walker cannot go") || m.contains("no way") || m.contains("no_path") || m.contains("head room") || m.contains("did not land")
            || m.contains("not on ") || m.contains("would drop you") || m.contains("walk")) return PATH_BLOCKED;
        if (m.contains("already at") || m.contains("something is already") || m.contains("wrong block") || m.contains("appeared at") || m.contains("changed to")) return WRONG_BLOCK;
        if (m.contains("rejected") || m.contains("reverted") || m.contains("server")) return SERVER_REJECTED;
        if (m.contains("no legal click") || m.contains("nothing to click") || m.contains("cannot see") || m.contains("clean click") || m.contains("trying to click")) return NO_FACE;
        return UNREACHABLE;
    }
}
