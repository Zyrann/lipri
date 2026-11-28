package com.smartbuilder.planner;

import com.smartbuilder.planner.Redstone.Kind;

import java.util.EnumSet;

/**
 * Block rules for the redstone tests, built the way {@code BlockRulesMapper} builds the real ones (kind, side, conductor, phase, the soft dependency
 * of an observer on the cell it watches) but by hand, so a test can also give a block the WRONG phase on purpose: the hard rules of
 * {@link RedstoneGuard} must keep a build from firing whatever the soft order says.
 */
final class Rs {
    private Rs() {
    }

    private static BlockRules withKind(BlockRules base, Kind kind, Face face, boolean conductor) {
        return base.withTraits(base.traits().withRedstone(new Redstone(kind, face, conductor)));
    }

    /** A cube that is no conductor (glass, a redstone block, an observer, a piston). */
    private static BlockRules cube(Phase phase, Kind kind, Face face, boolean conductor) {
        return withKind(new BlockRules(true, 1.0, false, true, false, null, null, null, phase, HitHalf.ANY, null, null, false), kind, face, conductor);
    }

    public static BlockRules stone() {
        return BlockRules.solid();
    }

    /** Glass: a full cube that does not conduct redstone. */
    public static BlockRules glass() {
        return cube(Phase.STRUCTURE, Kind.NONE, null, false);
    }

    public static BlockRules piston(Face facing) {
        return cube(Phase.COMPONENTS, Kind.PISTON, facing, false);
    }

    /** A dropper / dispenser: a machine that is also a conductor (vanilla: an opaque full cube). */
    public static BlockRules dropper(Face facing) {
        return cube(Phase.COMPONENTS, Kind.DISPENSER, facing, true);
    }

    /** ObserverBlock: the observer does not conduct; it depends softly on the cell it watches, like the mapper says. */
    public static BlockRules observer(Face facing) {
        return cube(Phase.OBSERVERS, Kind.OBSERVER, facing, false).withDependsOn(EnumSet.of(facing));
    }

    public static BlockRules redstoneBlock() {
        return cube(Phase.POWER, Kind.BLOCK, null, false);
    }

    public static BlockRules tnt() {
        return cube(Phase.TNT, Kind.TNT, null, false);
    }

    public static BlockRules dust() {
        return withKind(BlockRules.floorAttached(Phase.POWER).withDependsOn(EnumSet.allOf(Face.class)), Kind.DUST, null, false);
    }

    /** A redstone torch standing on the floor. */
    public static BlockRules torch() {
        return withKind(BlockRules.floorAttached(Phase.POWER), Kind.TORCH, Face.DOWN, false);
    }

    /** A lever (or button) on the wall block in direction {@code attach}. */
    public static BlockRules lever(Face attach) {
        return withKind(BlockRules.wallAttached(attach, Phase.POWER), Kind.SWITCH, attach, false);
    }

    /** A repeater on the floor; {@code input} is the side its input is on. */
    public static BlockRules repeater(Face input) {
        return withKind(BlockRules.floorAttached(Phase.POWER), Kind.REPEATER, input, false);
    }

    public static BlockRules comparator(Face input) {
        return withKind(BlockRules.floorAttached(Phase.POWER), Kind.COMPARATOR, input, false);
    }

    /**
     * A block whose own state follows power (the power-model audit: hopper, rail, door, trapdoor, fence gate, note block, bell, lamp, copper bulb, skull).
     * Conductors as in vanilla (an opaque full cube): the lamp and the note block; the rest, the copper bulb included, do not conduct.
     */
    public static BlockRules receiver(Kind kind) {
        boolean conductor = kind == Kind.LAMP || kind == Kind.NOTE_BLOCK;
        return cube(Phase.COMPONENTS, kind, null, conductor);
    }

    /** The same block as {@link #receiver} but unknown to the power model: what the model said before the audit (the mutation check). */
    public static BlockRules unmodelled(Kind kind) {
        boolean conductor = kind == Kind.LAMP || kind == Kind.NOTE_BLOCK;
        return cube(Phase.COMPONENTS, Kind.NONE, null, conductor);
    }
}
