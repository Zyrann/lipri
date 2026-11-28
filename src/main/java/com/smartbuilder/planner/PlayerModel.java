package com.smartbuilder.planner;

/**
 * Fixed numbers of the vanilla survival player (1.21.1). Shared by planner and validator as plain constants only (each side
 * implements the physics with its own code).
 */
public final class PlayerModel {
    private PlayerModel() {
    }

    public static final double WIDTH = 0.6;
    public static final double HEIGHT = 1.8;
    /** Hitbox height while sneaking (EntityPose.CROUCHING). */
    public static final double HEIGHT_SNEAK = 1.5;
    public static final double EYE_STAND = 1.62;
    public static final double EYE_SNEAK = 1.27;
    /** Vanilla block interaction range (attribute block_interaction_range = 4.5 in 1.21.1). */
    public static final double REACH = 4.5;
    /** Automatic step-up without jumping. */
    public static final double STEP = 0.6;
    /** A jump clears at most one block (the real maximum is 1.25). */
    public static final double JUMP = 1.0;
    /**
     * Height of a jump (feet above the floor top at the top of the jump, vanilla ~1.2522). To place a block under your own feet the
     * feet must be above that block's top (1.0) when you click, so the click happens between 1.0 and the apex.
     */
    public static final double JUMP_APEX = 1.25;
    /** Feet height above the floor top at the moment of the click when placing a block under yourself while jumping (pillaring): between 1.0 and {@link #JUMP_APEX}. */
    public static final double PILLAR_FEET_ABOVE_FLOOR = 1.1;
    public static final double EPS = 1e-6;

    /**
     * Where the player's centre may be inside his stand cell (x and z, measured from the cell's corner). The hitbox is 0.6 wide, so
     * the centre can be anywhere from 0.3 to 0.7; 0.31 / 0.69 keep a hair of room so the body never touches the next column.
     * Pressing against one side of the cell brings the eye up to 0.19 closer to a block: that is what makes steep looks possible.
     */
    public static final double[] POSES = {0.5, 0.31, 0.69};
    public static final double POSE_MIN = 0.3, POSE_MAX = 0.7;

    /**
     * Safety margin for "which way is the player looking". The game picks the axis with the largest share of the view vector
     * (Direction.getEntityFacingOrder) or the nearest horizontal direction (Direction.fromRotation); a look within a hair of the
     * 45-degree boundary could flip with rounding of yaw/pitch. So the wanted axis must win by at least this fraction of the
     * vector length (about 1 degree).
     */
    public static final double LOOK_MARGIN = 0.02;

    /**
     * How far the real eye may be from the eye the plan was made for, and the click must still work. The walker stops on a planned
     * point within about 0.04 blocks (the executor's exact-stop tolerance) and the executor's own
     * aim check needs the line to clear an edge by 0.02 (its look may shake by 0.25 degrees); a click whose line of sight passes 0.005 above a block's edge is right at the planned point and
     * wrong 0.02 away from it (Stage 4 farm test: the observer at -68,-48,214). So a planned click has to hold from every corner of a
     * box of this half-size around the planned eye.
     */
    public static final double EYE_SLACK = 0.03;
    /**
     * The click must still hit the same face when the look is off by this many degrees (yaw or pitch): the executor's click solver
     * ({@code ClickSolver.RAY_SHAKE}) refuses every click that does not, because the look the server gets is rounded and a hand is never
     * exactly on a point. A plan that clicks near the edge of a face from far away at a grazing angle (NEW AUTO BREWER: 4.2 blocks away,
     * 0.1 from the block's edge, 10 degrees down) fails this test everywhere and the executor could never repeat it.
     */
    public static final double RAY_SHAKE_DEG = 0.25;
}
