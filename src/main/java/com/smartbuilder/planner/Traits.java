package com.smartbuilder.planner;

/**
 * The rarely used properties of a block, kept apart from {@link BlockRules}' main fields so those keep their shape. Everything here has a
 * neutral default ({@link #NONE}); the exporter fills in what the real game says.
 *
 * @param outline       the shape the crosshair ray hits ({@link Outline}); null = the default: a full cube if the block is not passable, nothing
 *                      if it is (what every test rule and every block without a special shape means)
 * @param fluid         the fluid in this cell (a water or lava source, flowing water, or the water inside a waterlogged block), else NONE
 * @param fluidLevel    0 = a source, 1..7 = flowing (7 the thinnest), 8 = a falling column; only meaningful when {@code fluid} is not NONE
 * @param waterlogged   the block holds a water source inside (waterlogged slab, stairs, trapdoor...): the water flows out of its open sides
 * @param waterloggable the block has the waterlogged property: a bucket of water used on it fills it
 * @param breakable     the planner may break this block. False: unbreakable (bedrock), no tool the player carries can break it, or it is a
 *                      container the rules protect. A wrong block that cannot be broken is reported (MANUAL) instead of tried.
 * @param container     the block has an inventory (chest, barrel, shulker box, hopper, furnace, brewing stand, dispenser...): breaking it can lose
 *                      the items in it, so the executor looks inside first and stops when there are items
 * @param replaceable   placing a block "straight into" it works (grass, flowers, snow layers, dead bushes...): no break step is needed
 * @param redstone      what the block is to redstone (Stage 6 hard rules, {@link Redstone}); {@link Redstone#NONE} for everything that plays no part
 * @param dynamic       the block changes BY ITSELF (a growing plant: bamboo, sugar cane, cactus, kelp, crops, saplings, vines...): an observer watching it
 *                      fires whenever it grows, so such an observer is a power source in the redstone rules
 * @param unusualSlipperiness the native ground slipperiness differs from ordinary scaffold material
 * @param hollow        the surface the player stands on lies BELOW a rim around it (a hopper's bowl, a cauldron): the body only fits in the middle of the cell,
 *                      so a plan must put the player exactly there (found by the brewer in runSelftest: a stand on a hopper 0.19 off the middle was walled in by the rim)
 * @param diggable      ordinary GROUND (dirt, grass, stone, netherrack...): a temporary pit may dig it and put a block back in its place ({@link Pits}). False for
 *                      everything whose drop cannot be put back as the same kind of block (ore, glass, ice, leaves, a chest...): those are never dug for a pit
 */
public record Traits(Outline outline, Fluid fluid, int fluidLevel, boolean waterlogged, boolean waterloggable, boolean breakable,
                     boolean container, boolean replaceable, Redstone redstone, boolean dynamic, boolean diggable, boolean hollow,
                     Outline fluidCollision, WaterNeed waterNeed, AquaticRules aquatic, ChestPlacement chest, BlockRules dryPlacement, boolean unusualSlipperiness) {

    /** Nothing special: an ordinary breakable block with no fluid and the default outline. */
    public static final Traits NONE = new Traits(null, Fluid.NONE, 0, false, false, true, false, false, Redstone.NONE, false, false, false);

    /** An ordinary conductor block (the traits of a plain cube such as glass-less stone or dirt that a pit must not dig). */
    public static final Traits CONDUCTOR = NONE.withRedstone(Redstone.CONDUCTOR);

    /** Plain ground: a conductor cube that a temporary pit may dig and restore (dirt, grass, stone; also what the tests' terrain is made of). */
    public static final Traits GROUND = CONDUCTOR.withDiggable(true);

    public Traits {
        if (fluid == null) fluid = Fluid.NONE;
        if (redstone == null) redstone = Redstone.NONE;
        if (waterNeed == null) waterNeed = WaterNeed.NONE;
        if (aquatic == null) aquatic = AquaticRules.NONE;
    }

    /** Older inputs contain only the final wet state. */
    public Traits(Outline outline, Fluid fluid, int fluidLevel, boolean waterlogged, boolean waterloggable, boolean breakable,
                  boolean container, boolean replaceable, Redstone redstone, boolean dynamic, boolean diggable, boolean hollow,
                  Outline fluidCollision, WaterNeed waterNeed, AquaticRules aquatic, ChestPlacement chest) {
        this(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable, redstone,
            dynamic, diggable, hollow, fluidCollision, waterNeed, aquatic, chest, null, false);
    }

    /** Older inputs have no chest placement metadata. */
    public Traits(Outline outline, Fluid fluid, int fluidLevel, boolean waterlogged, boolean waterloggable, boolean breakable,
                  boolean container, boolean replaceable, Redstone redstone, boolean dynamic, boolean diggable, boolean hollow,
                  Outline fluidCollision, WaterNeed waterNeed, AquaticRules aquatic) {
        this(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable, redstone,
            dynamic, diggable, hollow, fluidCollision, waterNeed, aquatic, null);
    }

    public Traits(Outline outline, Fluid fluid, int fluidLevel, boolean waterlogged, boolean waterloggable, boolean breakable,
                  boolean container, boolean replaceable, Redstone redstone, boolean dynamic, boolean diggable, boolean hollow,
                  Outline fluidCollision, WaterNeed waterNeed) {
        this(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable, redstone,
            dynamic, diggable, hollow, fluidCollision, waterNeed, AquaticRules.NONE);
    }

    /** Existing exports/tests have neither an explicit collision shape nor an aquatic placement requirement. */
    public Traits(Outline outline, Fluid fluid, int fluidLevel, boolean waterlogged, boolean waterloggable, boolean breakable,
                  boolean container, boolean replaceable, Redstone redstone, boolean dynamic, boolean diggable, boolean hollow) {
        this(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable, redstone, dynamic, diggable, hollow, null, WaterNeed.NONE);
    }

    /** Without the redstone part (every caller before the Stage 6 redstone rules). */
    public Traits(Outline outline, Fluid fluid, int fluidLevel, boolean waterlogged, boolean waterloggable, boolean breakable, boolean container,
                  boolean replaceable) {
        this(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable, Redstone.NONE, false, false, false);
    }

    public Traits withOutline(Outline o) {
        return new Traits(o, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable, redstone, dynamic, diggable, hollow, fluidCollision, waterNeed, aquatic, chest, dryPlacement, unusualSlipperiness);
    }

    public Traits withFluid(Fluid f, int level) {
        return new Traits(outline, f, level, waterlogged, waterloggable, breakable, container, replaceable, redstone, dynamic, diggable, hollow, fluidCollision, waterNeed, aquatic, chest, dryPlacement, unusualSlipperiness);
    }

    public Traits withWater(boolean logged, boolean loggable) {
        return new Traits(outline, fluid, fluidLevel, logged, loggable, breakable, container, replaceable, redstone, dynamic, diggable, hollow, fluidCollision, waterNeed, aquatic, chest, dryPlacement, unusualSlipperiness);
    }

    public Traits withBreakable(boolean v) {
        return new Traits(outline, fluid, fluidLevel, waterlogged, waterloggable, v, container, replaceable, redstone, dynamic, diggable, hollow, fluidCollision, waterNeed, aquatic, chest, dryPlacement, unusualSlipperiness);
    }

    public Traits withContainer(boolean v) {
        return new Traits(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, v, replaceable, redstone, dynamic, diggable, hollow, fluidCollision, waterNeed, aquatic, chest, dryPlacement, unusualSlipperiness);
    }

    public Traits withReplaceable(boolean v) {
        return new Traits(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, v, redstone, dynamic, diggable, hollow, fluidCollision, waterNeed, aquatic, chest, dryPlacement, unusualSlipperiness);
    }

    public Traits withRedstone(Redstone r) {
        return new Traits(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable, r, dynamic, diggable, hollow, fluidCollision, waterNeed, aquatic, chest, dryPlacement, unusualSlipperiness);
    }

    public Traits withDynamic(boolean v) {
        return new Traits(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable, redstone, v, diggable, hollow, fluidCollision, waterNeed, aquatic, chest, dryPlacement, unusualSlipperiness);
    }

    public Traits withDiggable(boolean v) {
        return new Traits(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable, redstone, dynamic, v, hollow, fluidCollision, waterNeed, aquatic, chest, dryPlacement, unusualSlipperiness);
    }

    public Traits withHollow(boolean v) {
        return new Traits(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable, redstone, dynamic, diggable, v, fluidCollision, waterNeed, aquatic, chest, dryPlacement, unusualSlipperiness);
    }

    public Traits withFluidCollision(Outline shape) {
        return new Traits(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable, redstone, dynamic, diggable, hollow, shape, waterNeed, aquatic, chest, dryPlacement, unusualSlipperiness);
    }

    public Traits withWaterNeed(WaterNeed need) {
        return new Traits(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable, redstone, dynamic, diggable, hollow, fluidCollision, need, aquatic, chest, dryPlacement, unusualSlipperiness);
    }

    /** True when this equals {@link #NONE} (nothing to write in a file). */
    public Traits withAquatic(AquaticRules support) {
        return new Traits(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable,
            redstone, dynamic, diggable, hollow, fluidCollision, waterNeed, support, chest, dryPlacement, unusualSlipperiness);
    }

    public Traits withChest(ChestPlacement placement) {
        return new Traits(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable,
            redstone, dynamic, diggable, hollow, fluidCollision, waterNeed, aquatic, placement, dryPlacement, unusualSlipperiness);
    }

    /** Native rules for placing the same block without its water. */
    public Traits withDryPlacement(BlockRules dry) {
        return new Traits(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable,
            redstone, dynamic, diggable, hollow, fluidCollision, waterNeed, aquatic, chest, dry, unusualSlipperiness);
    }

    public Traits withUnusualSlipperiness() {
        return new Traits(outline, fluid, fluidLevel, waterlogged, waterloggable, breakable, container, replaceable,
            redstone, dynamic, diggable, hollow, fluidCollision, waterNeed, aquatic, chest, dryPlacement, true);
    }

    public boolean isDefault() {
        return this.equals(NONE);
    }
}
