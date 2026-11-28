package com.smartbuilder.planner;

import java.util.EnumSet;
import java.util.Set;

/**
 * Physics and placement flags of a block state, as the planner sees it. Everything the planner needs to know about a
 * block is here, so the planner never touches a Minecraft class (the exporter computes these from real game data).
 *
 * @param fullSolid          blocks walking and line of sight and can be stood on (a full cube)
 * @param standableTop       height of the surface a player can stand on, measured from the cell floor: 0 = not standable,
 *                           1.0 = full block / top slab, 0.5 = bottom slab, 0.0625 = carpet
 * @param passable           the player can occupy the cell (air, torch, dust, carpet, button...); LOS passes through it
 * @param clickable          can be clicked to place another block against it
 * @param needsSupport       gravity block: needs a solid block directly below at all times
 * @param attachTo           the neighbour direction this block must be attached to (torch on floor: DOWN); null = none.
 *                           That neighbour must exist (be solid) before this block is placed.
 * @param allowedClickFaces  sides of THIS cell whose neighbour may be clicked to get the wanted state
 *                           (torch standing on the floor: {DOWN} = click the top of the block below); empty = any
 * @param dependsOnNeighbors sides whose neighbour should exist first when it is itself a target (rails, dust, stairs
 *                           shape, chests): a soft ordering rule, never a deadlock
 * @param hitHalf            which half of this cell the click must hit (top slab: TOP)
 * @param requiredLook       null, or the direction the player must be LOOKING (the game's "nearest looking direction")
 *                           at the click: an observer facing up needs DOWN. This is what makes facing-dependent blocks
 *                           need a reserved viewing position (LESSONS.md, RC6)
 * @param requiredYaw        null, or the HORIZONTAL direction the player must be facing (yaw only, pitch does not matter) at the
 *                           click: stairs, chests, furnaces, repeaters, doors use the player's horizontal facing for their own facing
 * @param interactive        clicking this block opens/toggles something (chest, door, hopper...): the player must sneak
 * @param faces              null for a cube (full, flush faces); otherwise the parts of the outline a click can really hit, side by
 *                           side ({@link ClickFaces}): a brewing stand's 2 px base plate, a chest's side 1 px inside the cell...
 * @param traits             the rarely used properties: the real outline shape (line of sight), fluids, breakability, containers, replaceable
 *                           blocks ({@link Traits}); {@link Traits#NONE} for everything ordinary
 */
public record BlockRules(boolean fullSolid, double standableTop, boolean passable, boolean clickable, boolean needsSupport,
                         Face attachTo, Set<Face> allowedClickFaces, Set<Face> dependsOnNeighbors, Phase phase,
                         HitHalf hitHalf, Face requiredLook, Face requiredYaw, boolean interactive, ClickFaces faces, Traits traits) {

    /** A block whose faces are full and flush (a cube, or a block nobody clicks): no {@link ClickFaces}. */
    public BlockRules(boolean fullSolid, double standableTop, boolean passable, boolean clickable, boolean needsSupport,
                      Face attachTo, Set<Face> allowedClickFaces, Set<Face> dependsOnNeighbors, Phase phase,
                      HitHalf hitHalf, Face requiredLook, Face requiredYaw, boolean interactive) {
        this(fullSolid, standableTop, passable, clickable, needsSupport, attachTo, allowedClickFaces, dependsOnNeighbors, phase,
            hitHalf, requiredLook, requiredYaw, interactive, null, Traits.NONE);
    }

    /** A block with click surfaces but no special traits. */
    public BlockRules(boolean fullSolid, double standableTop, boolean passable, boolean clickable, boolean needsSupport,
                      Face attachTo, Set<Face> allowedClickFaces, Set<Face> dependsOnNeighbors, Phase phase,
                      HitHalf hitHalf, Face requiredLook, Face requiredYaw, boolean interactive, ClickFaces faces) {
        this(fullSolid, standableTop, passable, clickable, needsSupport, attachTo, allowedClickFaces, dependsOnNeighbors, phase,
            hitHalf, requiredLook, requiredYaw, interactive, faces, Traits.NONE);
    }

    public BlockRules {
        allowedClickFaces = copy(allowedClickFaces);
        dependsOnNeighbors = copy(dependsOnNeighbors);
        if (traits == null) traits = Traits.NONE;
        if (requiredYaw != null && !requiredYaw.horizontal()) throw new IllegalArgumentException("requiredYaw must be a horizontal direction: " + requiredYaw);
        if (phase == null) phase = Phase.STRUCTURE;
        if (hitHalf == null) hitHalf = HitHalf.ANY;
    }

    private static Set<Face> copy(Set<Face> in) {
        EnumSet<Face> out = EnumSet.noneOf(Face.class);
        if (in != null) out.addAll(in);
        return out; // an EnumSet that nobody mutates: much faster than an unmodifiable wrapper in the hot loops
    }

    public static final BlockRules AIR = new BlockRules(false, 0, true, false, false, null, null, null, Phase.STRUCTURE, HitHalf.ANY, null, null, false);

    /** A full cube: solid, standable, clickable - and, like stone or dirt, a redstone conductor and plain ground a temporary pit may dig ({@link Traits#GROUND}). */
    public static BlockRules solid() {
        return new BlockRules(true, 1.0, false, true, false, null, null, null, Phase.STRUCTURE, HitHalf.ANY, null, null, false, null, Traits.GROUND);
    }

    /** Sand/gravel/concrete powder (never dug for a pit: it would fall into it). */
    public static BlockRules gravity() {
        return solid().withNeedsSupport(true).withTraits(Traits.CONDUCTOR);
    }

    /** Standing torch / dust-like block: passable, needs the block below, click the top of that block. */
    public static BlockRules floorAttached(Phase phase) {
        return new BlockRules(false, 0, true, false, false, Face.DOWN, EnumSet.of(Face.DOWN), null, phase, HitHalf.ANY, null, null, false);
    }

    /** Wall torch / button / lever: passable, attached to the neighbour in direction {@code attach}. */
    public static BlockRules wallAttached(Face attach, Phase phase) {
        return new BlockRules(false, 0, true, false, false, attach, EnumSet.of(attach), null, phase, HitHalf.ANY, null, null, false);
    }

    public static BlockRules bottomSlab() {
        return new BlockRules(false, 0.5, false, true, false, null, null, null, Phase.STRUCTURE, HitHalf.BOTTOM, null, null, false);
    }

    public static BlockRules topSlab() {
        return new BlockRules(false, 1.0, false, true, false, null, null, null, Phase.STRUCTURE, HitHalf.TOP, null, null, false);
    }

    public static BlockRules carpet() {
        return new BlockRules(false, 0.0625, true, true, false, null, null, null, Phase.STRUCTURE, HitHalf.ANY, null, null, false);
    }

    public BlockRules withPhase(Phase p) {
        return new BlockRules(fullSolid, standableTop, passable, clickable, needsSupport, attachTo, allowedClickFaces, dependsOnNeighbors, p, hitHalf, requiredLook, requiredYaw, interactive, faces, traits);
    }

    public BlockRules withNeedsSupport(boolean v) {
        return new BlockRules(fullSolid, standableTop, passable, clickable, v, attachTo, allowedClickFaces, dependsOnNeighbors, phase, hitHalf, requiredLook, requiredYaw, interactive, faces, traits);
    }

    public BlockRules withRequiredLook(Face look) {
        return new BlockRules(fullSolid, standableTop, passable, clickable, needsSupport, attachTo, allowedClickFaces, dependsOnNeighbors, phase, hitHalf, look, requiredYaw, interactive, faces, traits);
    }

    public BlockRules withRequiredYaw(Face yaw) {
        return new BlockRules(fullSolid, standableTop, passable, clickable, needsSupport, attachTo, allowedClickFaces, dependsOnNeighbors, phase, hitHalf, requiredLook, yaw, interactive, faces, traits);
    }

    public BlockRules withClickable(boolean v) {
        return new BlockRules(fullSolid, standableTop, passable, v, needsSupport, attachTo, allowedClickFaces, dependsOnNeighbors, phase, hitHalf, requiredLook, requiredYaw, interactive, faces, traits);
    }

    public BlockRules withInteractive(boolean v) {
        return new BlockRules(fullSolid, standableTop, passable, clickable, needsSupport, attachTo, allowedClickFaces, dependsOnNeighbors, phase, hitHalf, requiredLook, requiredYaw, v, faces, traits);
    }

    public BlockRules withDependsOn(Set<Face> sides) {
        return new BlockRules(fullSolid, standableTop, passable, clickable, needsSupport, attachTo, allowedClickFaces, sides, phase, hitHalf, requiredLook, requiredYaw, interactive, faces, traits);
    }

    public BlockRules withAllowedClickFaces(Set<Face> sides) {
        return new BlockRules(fullSolid, standableTop, passable, clickable, needsSupport, attachTo, sides, dependsOnNeighbors, phase, hitHalf, requiredLook, requiredYaw, interactive, faces, traits);
    }

    public BlockRules withFaces(ClickFaces f) {
        return new BlockRules(fullSolid, standableTop, passable, clickable, needsSupport, attachTo, allowedClickFaces, dependsOnNeighbors, phase, hitHalf, requiredLook, requiredYaw, interactive, f, traits);
    }

    public BlockRules withTraits(Traits t) {
        return new BlockRules(fullSolid, standableTop, passable, clickable, needsSupport, attachTo, allowedClickFaces, dependsOnNeighbors, phase, hitHalf, requiredLook, requiredYaw, interactive, faces, t);
    }

    /** Shortcut for {@code traits().outline()}: the real outline, or null for the default (a cube when the block is not passable, else nothing). */
    public Outline outline() {
        return traits.outline();
    }

    /**
     * What the crosshair ray meets in this cell: the real outline when the exporter gave one, else the old two-way guess (a cube if the
     * block is not passable, nothing if it is). Never null.
     */
    public Outline lineOfSightShape() {
        Outline o = traits.outline();
        if (o != null) return o;
        return passable ? Outline.EMPTY : Outline.FULL;
    }

    /** FlowableFluid.receivesFlow uses collision shapes; crosshair outlines can differ (especially aquatic plants). */
    public Outline fluidShape() {
        return traits.fluidCollision() != null ? traits.fluidCollision() : lineOfSightShape();
    }

    public Fluid fluid() {
        return traits.fluid();
    }

    /** A cell that holds water or lava (a source, flowing, or an in-block source of a waterlogged block does not count: see {@link Traits#waterlogged()}). */
    public boolean isFluid() {
        return traits.fluid() != Fluid.NONE && !traits.waterlogged();
    }

    public boolean breakable() {
        return traits.breakable();
    }

    public boolean container() {
        return traits.container();
    }

    public boolean replaceable() {
        return traits.replaceable();
    }

    /** The player's surface lies below a rim (hopper, cauldron): he can only stand in the middle of the cell ({@link Traits#hollow()}). */
    public boolean hollow() {
        return traits.hollow();
    }

    /** Plain ground that a temporary pit may dig and restore ({@link Traits#diggable()}). */
    public boolean diggable() {
        return traits.diggable();
    }

    /** What the block is to redstone (never null; {@link Redstone#NONE} for a block that plays no part). */
    public Redstone redstone() {
        return traits.redstone();
    }

    /** The block changes by itself (growth): an observer watching it is a power source. */
    public boolean dynamic() {
        return traits.dynamic();
    }

    /**
     * Blocks walking through the cell (the body cannot occupy it). Line of sight has its own, exact test: {@link #lineOfSightShape()}.
     * (Before Stage 5 this also decided line of sight, treating every partial block as a full cube and every plant as air.)
     */
    public boolean blocks() {
        return !passable;
    }

    /** Yarn TrapdoorBlock.getPlacementState: vertical clicks use the player's opposite horizontal facing. */
    public boolean acceptsClickNeighbor(Face neighbor) {
        if (redstone().kind() == Redstone.Kind.TRAPDOOR && !neighbor.horizontal()) {
            return hitHalf == HitHalf.BOTTOM ? neighbor == Face.DOWN : neighbor == Face.UP;
        }
        return allowedClickFaces.isEmpty() || allowedClickFaces.contains(neighbor);
    }

    /** Side is the outward normal of the clicked block, not the target-to-neighbor direction. */
    public Face yawForClick(Face side) {
        if (side != null && !side.horizontal() && redstone().kind() == Redstone.Kind.TRAPDOOR) {
            for (Face direction : allowedClickFaces) if (direction.horizontal()) return direction;
        }
        return requiredYaw;
    }
}
