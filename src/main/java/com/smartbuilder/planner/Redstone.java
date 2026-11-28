package com.smartbuilder.planner;

/**
 * What a block means to redstone, as far as the BUILD ORDER cares (the hard redstone rules of the planner, {@link RedstoneGuard}, and the independent
 * checker's own copy, {@code validate.RedstoneCheck}). Every rule below is what vanilla 1.21.1 does, read from the decompiled game code
 * ({@code RedstoneView.getEmittedRedstonePower / getReceivedStrongRedstonePower}, {@code RedstoneWireBlock}, {@code RedstoneTorchBlock},
 * {@code ObserverBlock}, {@code AbstractRedstoneGateBlock}, {@code PistonBlock.shouldExtend}, {@code DispenserBlock}, {@code CrafterBlock}, {@code TntBlock}).
 *
 * <p>The model is deliberately a SUPERSET of what can happen: every source counts as switched on, a torch counts as lit, a repeater or
 * comparator passes power at once, dust passes it at any distance. A build that is safe under those assumptions is safe in the game.
 *
 * <p>Direction convention: "toward s" means the side {@code s} of the emitting block, i.e. the receiver is the neighbour at {@code emitter + s}.
 * (Vanilla passes the opposite: the direction from the receiver to the emitter.)
 *
 * @param kind      what the block is
 * @param face      TORCH and SWITCH: the side of the block it is attached to (torch on the floor: DOWN); PLATE: DOWN; REPEATER, COMPARATOR: the
 *                  block's FACING (the INPUT side; the output is on the opposite side); OBSERVER: FACING (the side it watches; its output is behind
 *                  it); PISTON, DISPENSER: FACING; CRAFTER: the facing of its orientation; null for the rest
 * @param conductor the block is a redstone conductor (vanilla {@code BlockState.isSolidBlock}: an opaque full cube - stone, dirt, a dropper, a
 *                  dispenser, a crafter; NOT glass, a piston, an observer, a redstone block, TNT): a strongly powered conductor powers every
 *                  neighbour
 */
public record Redstone(Kind kind, Face face, boolean conductor) {

    public enum Kind {
        NONE,
        /** the redstone block: weak power to all six sides */
        BLOCK,
        /** a redstone torch (standing or on a wall), lit when placed */
        TORCH,
        /** a lever or a button: weak power to all sides, strong power to the block it is attached to */
        SWITCH,
        /** a pressure plate: weak power to all sides, strong power to the block below */
        PLATE,
        /** every other steady source: daylight detector, target block, tripwire hook, lightning rod, detector rail, sculk sensor: weak power to all sides */
        SOURCE,
        DUST, REPEATER, COMPARATOR,
        /** fires when the block it watches changes (never a source of power in the order rules: it is kept from ever firing) */
        OBSERVER,
        /** piston and sticky piston: extends when powered (also by quasi-connectivity: power to the block above) */
        PISTON,
        /** dispenser and dropper: fires when powered (also by quasi-connectivity) */
        DISPENSER,
        CRAFTER,
        /** primes when powered while it is placed or when it later gets power */
        TNT,
        // ---- Stage 6 power-model audit (PLANNER.md "Power-sensitive blocks"): blocks whose OWN STATE follows power. They fire nothing, but an observer
        // that watches one sees the change the moment power reaches it, and its pulse powers whatever stands behind it (the brewer's hoppers: a repeater
        // went in, two hoppers became disabled, the observer watching them pulsed and the dispenser fired - the model did not know).
        /** {@code enabled} = not powered ({@code HopperBlock.updateEnabled}: {@code isReceivingRedstonePower(pos)}) */
        HOPPER,
        /** powered rail: {@code powered}, also from another powered rail of the same kind up to 8 rails away in line ({@code PoweredRailBlock.isPoweredByOtherRails}) */
        POWERED_RAIL,
        /** activator rail: the same rules as the powered rail, but it only chains with its own kind */
        ACTIVATOR_RAIL,
        /** a door: {@code powered} and {@code open}; either half receiving power moves both ({@code DoorBlock.neighborUpdate}) */
        DOOR,
        /** a trapdoor: {@code powered} and {@code open} ({@code TrapdoorBlock.neighborUpdate}) */
        TRAPDOOR,
        /** a fence gate: {@code powered} and {@code open} ({@code FenceGateBlock.neighborUpdate}) */
        FENCE_GATE,
        /** a note block: {@code powered}, and a note plays on every rising edge ({@code NoteBlock.neighborUpdate}) */
        NOTE_BLOCK,
        /** a bell: {@code powered}, rings on a rising edge ({@code BellBlock.neighborUpdate}) */
        BELL,
        /** a redstone lamp: {@code lit} ({@code RedstoneLampBlock.neighborUpdate}) */
        LAMP,
        /** a copper bulb: {@code powered}, and {@code lit} TOGGLES on every rising edge ({@code BulbBlock.update}): early power changes the end state, so it is also a machine */
        COPPER_BULB,
        /** a mob head / skull: {@code powered} ({@code AbstractSkullBlock.neighborUpdate}: the dragon and piglin heads animate) */
        SKULL
    }

    public static final Redstone NONE = new Redstone(Kind.NONE, null, false);
    /** An ordinary conductor block (stone, dirt...). */
    public static final Redstone CONDUCTOR = new Redstone(Kind.NONE, null, true);

    public Redstone {
        if (kind == null) kind = Kind.NONE;
    }

    public static Redstone of(Kind kind, Face face) {
        return new Redstone(kind, face, false);
    }

    public Redstone withConductor(boolean v) {
        return new Redstone(kind, face, v);
    }

    /** True for anything the redstone rules have to look at (a block that is neither NONE nor just a conductor). */
    public boolean relevant() {
        return kind != Kind.NONE;
    }

    /** A block that gives power by itself (a redstone block, a torch, a lever, a button, a plate, a daylight detector...). */
    public boolean isSource() {
        return switch (kind) {
            case BLOCK, TORCH, SWITCH, PLATE, SOURCE -> true;
            default -> false;
        };
    }

    /** Dust, repeaters, comparators: they carry power from a source to a machine. */
    public boolean isRelay() {
        return kind == Kind.DUST || kind == Kind.REPEATER || kind == Kind.COMPARATOR;
    }

    /** Wiring: what may still be missing around a machine without leaving its neighbourhood "unfinished" (the sources and the relays). */
    public boolean isWiring() {
        return isSource() || isRelay();
    }

    /**
     * Pistons, sticky pistons, dispensers, droppers and crafters: they must never fire while their surroundings are unfinished. The copper bulb counts: it
     * flips {@code lit} on EVERY rising edge ({@code BulbBlock.update}), so power that arrives before the build is complete can leave it the wrong way round.
     */
    public boolean isMachine() {
        return kind == Kind.PISTON || kind == Kind.DISPENSER || kind == Kind.CRAFTER || kind == Kind.COPPER_BULB;
    }

    /**
     * Blocks whose own state follows power but that do nothing else to the world (hoppers, powered / activator rails, doors, trapdoors, fence gates, note
     * blocks, bells, lamps, copper bulbs, skulls). Power reaching one is a CHANGE an observer can see.
     */
    public boolean isReceiver() {
        return switch (kind) {
            case HOPPER, POWERED_RAIL, ACTIVATOR_RAIL, DOOR, TRAPDOOR, FENCE_GATE, NOTE_BLOCK, BELL, LAMP, COPPER_BULB, SKULL -> true;
            default -> false;
        };
    }

    /**
     * Does this block's state change when it gets (or loses) power, so that an observer watching it fires? Receivers, machines (extended / triggered),
     * TNT (it vanishes) and the relays (dust power, a repeater's or comparator's powered flag).
     */
    public boolean reactsToPower() {
        return isReceiver() || isMachine() || kind == Kind.TNT || isRelay();
    }

    /** Kinds that chain power to their own kind along a line (powered rails with powered rails, activator rails with activator rails). */
    public boolean isRail() {
        return kind == Kind.POWERED_RAIL || kind == Kind.ACTIVATOR_RAIL;
    }

    /**
     * A block update next to this part could start something (a source, a relay, a machine, an observer, TNT): the temporary pit and the helper blocks keep
     * away. A receiver only re-reads its power, which a dug or filled cell cannot change by itself - it does not count.
     */
    public boolean updatesMatter() {
        return kind != Kind.NONE && !isReceiver();
    }

    /**
     * Does this block, while it holds power, give power to the neighbour on its side {@code s}? Sources are taken as switched on, relays as
     * powered. Dust also needs its connection to that side ({@link RedstoneGuard}); an observer is only asked when it is taken as firing.
     */
    public boolean weakToward(Face s) {
        return switch (kind) {
            case BLOCK, SWITCH, PLATE, SOURCE -> true;
            // RedstoneTorchBlock.getWeakRedstonePower: LIT && UP != direction (direction = receiver -> torch), and the wall torch: FACING != direction:
            // every side except the block it hangs on
            case TORCH -> s != face;
            // RedstoneWireBlock.getWeakRedstonePower: nothing upwards (direction == DOWN); the block below always; a side only when the dust connects to it
            case DUST -> s != Face.UP;
            // AbstractRedstoneGateBlock.getWeakRedstonePower: FACING == direction, so the output side is the opposite of FACING
            case REPEATER, COMPARATOR -> face != null && s == face.opposite();
            // ObserverBlock.getWeakRedstonePower: POWERED && FACING == direction: the block behind it
            case OBSERVER -> face != null && s == face.opposite();
            default -> false;
        };
    }

    /**
     * Does this block give STRONG power to the neighbour on its side {@code s}? Only strong power turns a conductor into a source itself
     * ({@code RedstoneView.getEmittedRedstonePower}: a solid block passes on what it receives strongly).
     */
    public boolean strongToward(Face s) {
        return switch (kind) {
            // RedstoneTorchBlock.getStrongRedstonePower: direction == DOWN, i.e. the block above the torch
            case TORCH -> s == Face.UP;
            // LeverBlock / ButtonBlock: getDirection(state) == direction, the block it is attached to; AbstractPressurePlateBlock: the block below
            case SWITCH, PLATE -> s == face;
            // RedstoneWireBlock.getStrongRedstonePower == the weak power (with the connection rule for a side)
            case DUST -> s != Face.UP;
            case REPEATER, COMPARATOR, OBSERVER -> face != null && s == face.opposite();
            default -> false;
        };
    }

    @Override
    public String toString() {
        return kind + (face == null ? "" : ":" + face) + (conductor ? ":conductor" : "");
    }
}
