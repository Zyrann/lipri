package com.smartbuilder.export;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.ClickFaces;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.Fluid;
import com.smartbuilder.planner.HitHalf;
import com.smartbuilder.planner.Outline;
import com.smartbuilder.planner.Phase;
import com.smartbuilder.planner.Redstone;
import com.smartbuilder.planner.Traits;
import com.smartbuilder.planner.WaterNeed;
import net.minecraft.block.AbstractCauldronBlock;
import net.minecraft.block.AbstractChestBlock;
import net.minecraft.block.AbstractFurnaceBlock;
import net.minecraft.block.AbstractPressurePlateBlock;
import net.minecraft.block.AbstractRailBlock;
import net.minecraft.block.AbstractRedstoneGateBlock;
import net.minecraft.block.AbstractSignBlock;
import net.minecraft.block.BannerBlock;
import net.minecraft.block.SignBlock;
import net.minecraft.block.WallBannerBlock;
import net.minecraft.block.AbstractTorchBlock;
import net.minecraft.block.AnvilBlock;
import net.minecraft.block.BarrelBlock;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BeaconBlock;
import net.minecraft.block.BellBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.BrewingStandBlock;
import net.minecraft.block.ButtonBlock;
import net.minecraft.block.CakeBlock;
import net.minecraft.block.CarpetBlock;
import net.minecraft.block.CarvedPumpkinBlock;
import net.minecraft.block.CommandBlock;
import net.minecraft.block.ComposterBlock;
import net.minecraft.block.CrafterBlock;
import net.minecraft.block.CraftingTableBlock;
import net.minecraft.block.DaylightDetectorBlock;
import net.minecraft.block.DecoratedPotBlock;
import net.minecraft.block.DispenserBlock;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.EnchantingTableBlock;
import net.minecraft.block.FallingBlock;
import net.minecraft.block.FenceGateBlock;
import net.minecraft.block.FlowerPotBlock;
import net.minecraft.block.FluidBlock;
import net.minecraft.block.KelpBlock;
import net.minecraft.block.KelpPlantBlock;
import net.minecraft.block.SeagrassBlock;
import net.minecraft.block.TallSeagrassBlock;
import net.minecraft.block.SeaPickleBlock;
import net.minecraft.block.CoralParentBlock;
import net.minecraft.block.CoralBlockBlock;
import net.minecraft.fluid.FluidState;
import net.minecraft.block.GlazedTerracottaBlock;
import net.minecraft.block.GrindstoneBlock;
import net.minecraft.block.HopperBlock;
import net.minecraft.block.JukeboxBlock;
import net.minecraft.block.LadderBlock;
import net.minecraft.block.LanternBlock;
import net.minecraft.block.LecternBlock;
import net.minecraft.block.LeverBlock;
import net.minecraft.block.LoomBlock;
import net.minecraft.block.NoteBlock;
import net.minecraft.block.ObserverBlock;
import net.minecraft.block.PillarBlock;
import net.minecraft.block.PistonBlock;
import net.minecraft.block.PlantBlock;
import net.minecraft.block.RedstoneTorchBlock;
import net.minecraft.block.RedstoneWireBlock;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.SmithingTableBlock;
import net.minecraft.block.StairsBlock;
import net.minecraft.block.StonecutterBlock;
import net.minecraft.block.TripwireHookBlock;
import net.minecraft.block.TrapdoorBlock;
import net.minecraft.block.WallMountedBlock;
import net.minecraft.block.WallRedstoneTorchBlock;
import net.minecraft.block.WallSignBlock;
import net.minecraft.block.WallTorchBlock;
import net.minecraft.block.enums.BedPart;
import net.minecraft.block.enums.BlockFace;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.block.enums.Orientation;
import net.minecraft.block.enums.SlabType;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.BlockView;
import net.minecraft.world.EmptyBlockView;

import java.util.EnumSet;
import java.util.Set;

/**
 * Turns a real Minecraft 1.21.1 {@link BlockState} into the planner's {@link BlockRules}, using the game's own data:
 * collision shapes (for solid / standable / passable) and block classes + state properties (for attachment, click faces, facing,
 * hit half, phases). Every rule below cites the game class that decides the behaviour, because guessing these is how a planner
 * ends up "placing" blocks the game would put somewhere else.
 *
 * What is NOT modelled (reported by {@link Mapped#facingUnmodeled}, never silently ignored): blocks whose facing / shape is
 * chosen by some rule this mapper has no entry for. The Stage 3 PlacementSolver handles the exact click for those.
 */
public final class BlockRulesMapper {
    private BlockRulesMapper() {
    }

    /** The rules plus whether a facing property of the state is covered by them. */
    public record Mapped(BlockRules rules, boolean facingUnmodeled) {
    }

    /**
     * Water / lava: nothing to click, nothing to stand on, and (Stage 4) nothing to walk through - the walker never swims or wades,
     * so the movement graph treats a fluid cell like a wall (see {@link #hazard}).
     */
    // (kept for skipReason/hazard callers that do not need the exact fluid kind; map() below builds the real per-state rules)
    private static final BlockRules FLUID = new BlockRules(false, 0, false, false, false, null, null, null, Phase.FLUIDS, HitHalf.ANY, null, null, false)
        .withTraits(Traits.NONE.withOutline(Outline.EMPTY).withFluid(Fluid.WATER, 0)); // the crosshair ray goes through water and lava (FluidBlock.getOutlineShape is empty)

    /** The height of a water source's surface in its cell (vanilla {@code FluidState.getHeight} of a source: 8/9). */
    private static final double WATER_SURFACE = 8.0 / 9.0;

    /**
     * Blocks the player must never walk into or stand on (Stage 4 walker): they hurt (lava, fire, campfire, magma, cactus, sweet berry
     * bush, wither rose, pointed dripstone), trap (cobweb, powder snow) or would trigger the build (pressure plates, tripwire), and
     * water cells (a plant or bubble column in water: the walker never wades or swims). The movement graph ({@code planner.Walk})
     * then never uses them: not passable for the body, not standable. Line of sight through them counts as blocked, which is only
     * more careful. Waterlogged solid blocks (a waterlogged slab) keep their normal rules: the water is inside the block.
     */
    public static boolean hazard(BlockState s) {
        Block b = s.getBlock();
        if (b instanceof FluidBlock) return true;
        if (b instanceof net.minecraft.block.AbstractFireBlock || b instanceof net.minecraft.block.CampfireBlock || b == Blocks.MAGMA_BLOCK
            || b instanceof net.minecraft.block.CactusBlock || b instanceof net.minecraft.block.SweetBerryBushBlock || b == Blocks.WITHER_ROSE
            || b instanceof net.minecraft.block.PointedDripstoneBlock || b instanceof net.minecraft.block.CobwebBlock
            || b instanceof net.minecraft.block.PowderSnowBlock || b == Blocks.LAVA_CAULDRON
            || b instanceof AbstractPressurePlateBlock || b instanceof net.minecraft.block.TripwireBlock) return true;
        // a plant / bubble column standing in water: the cell is water for the body
        return !s.getFluidState().isEmpty() && s.getCollisionShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN).isEmpty();
    }

    /**
     * Why a state is not a separate placement (the game creates it together with another block), or null if it is a real target:
     * upper halves of doors and tall plants, bed heads, piston heads, flowing water/lava.
     */
    public static String skipReason(BlockState s) {
        Block b = s.getBlock();
        if (s.contains(Properties.DOUBLE_BLOCK_HALF) && s.get(Properties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER) return "upper half (placed with the lower half)";
        if (s.contains(Properties.BED_PART) && s.get(Properties.BED_PART) == BedPart.HEAD) return "bed head (placed with the foot)";
        if (b == Blocks.PISTON_HEAD || b == Blocks.MOVING_PISTON) return "piston head (created by the piston)";
        if (b instanceof FluidBlock && s.get(FluidBlock.LEVEL) != 0) return "flowing fluid (created by the source block)";
        return null;
    }

    /** A neighbour can be clicked against only if it covers at least this share of the cell's face when seen from some side. */
    static final double MIN_FACE_COVERAGE = 0.4;

    /**
     * The largest share of the unit square that the shape covers when seen along one of the three axes (1.0 for a full block, 0.5 for a
     * slab's side, 0.77 for a chest, 0.19 for bamboo, 0.25 for a fence post). Sampled on a 16 x 16 grid.
     */
    static double faceCoverage(VoxelShape shape) {
        // Yarn VoxelShape.getBoundingBoxes builds a new list and enumerates the
        // voxel set. The shape is unchanged throughout these 768 sample points.
        var boxes = shape.getBoundingBoxes();
        double best = 0;
        for (int axis = 0; axis < 3; axis++) {
            int a = axis == 0 ? 1 : 0, b = axis == 2 ? 1 : 2; // the two other axes
            int covered = 0;
            for (int i = 0; i < 16; i++) {
                for (int j = 0; j < 16; j++) {
                    double u = (i + 0.5) / 16, v = (j + 0.5) / 16;
                    for (net.minecraft.util.math.Box box : boxes) {
                        if (u >= min(box, a) && u <= max(box, a) && v >= min(box, b) && v <= max(box, b)) {
                            covered++;
                            break;
                        }
                    }
                }
            }
            best = Math.max(best, covered / 256.0);
        }
        return best;
    }

    private static double min(net.minecraft.util.math.Box b, int axis) {
        return axis == 0 ? b.minX : axis == 1 ? b.minY : b.minZ;
    }

    private static double max(net.minecraft.util.math.Box b, int axis) {
        return axis == 0 ? b.maxX : axis == 1 ? b.maxY : b.maxZ;
    }

    private static final java.util.concurrent.ConcurrentMap<BlockState, Mapped> CONTEXT_FREE = new java.util.concurrent.ConcurrentHashMap<>();

    public static Mapped map(BlockState s) {
        // Block states are immutable. Only this EmptyBlockView/origin variant is
        // cached; position-dependent live outlines still use the overload below.
        return CONTEXT_FREE.computeIfAbsent(s, state -> map(state, null, null));
    }

    /** Construction rules are distinct from the geometry observed in the world. */
    public static Mapped mapTarget(BlockState desired, BlockView world, BlockPos pos) {
        // Exact Yarn PistonBlock.getPlacementState always sets EXTENDED=false.
        // getOutlineShape trims the front quarter only after extension. Using
        // the schematic's extended body before final power invents a ray/stand
        // corridor that survival placement cannot provide (Slime comparator).
        BlockState construction = desired.getBlock() instanceof PistonBlock && desired.get(PistonBlock.EXTENDED)
            ? desired.with(PistonBlock.EXTENDED, false) : desired;
        return map(construction, world, pos);
    }

    /**
     * The rules of a block state at a place. The place only matters for the outline of blocks that the game shifts by a random offset per
     * position (bamboo, grass, flowers, ferns, pointed dripstone: {@link BlockState#hasModelOffset()}): their ray-blocking box sits somewhere else in every
     * cell. Without a place ({@code pos == null}) such a block gets the outline it has at the origin, which is only a guess.
     */
    public static Mapped map(BlockState s, BlockView world, BlockPos pos) {
        if (s.isAir()) return new Mapped(BlockRules.AIR, false);
        Block b = s.getBlock();
        if (b instanceof FluidBlock || b == Blocks.BUBBLE_COLUMN) return new Mapped(fluidRules(s), false);

        // ---- body: solid / standable / passable / clickable from the collision shape (a decision of the game, not ours)
        VoxelShape cs = s.getCollisionShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
        boolean fullSolid = false, passable, clickable;
        double standable = 0;
        boolean hollow = false;
        if (cs.isEmpty()) {
            passable = true; // torches, dust, buttons, plants, pressure plates: the player walks through them
            clickable = false;
        } else {
            fullSolid = Block.isShapeFullCube(cs);
            double maxY = cs.getMax(Direction.Axis.Y);
            double top = topAtCenter(cs);
            standable = maxY > 1.0 + 1e-6 ? 0 : top; // fences / walls are 1.5 high: nobody stands on them
            hollow = standable > 0 && top < maxY - 1e-6 && !Block.isShapeFullCube(cs); // a bowl: a rim stands higher than the surface (hopper, cauldron)
            passable = maxY <= 0.1; // carpets, a single snow layer: the body can be in the cell
            clickable = true;
        }
        if (fullSolid) standable = 1.0;
        if (s.isReplaceable()) clickable = false; // placing "against" grass replaces it instead
        // A neighbour whose faces are a thin slice of the cell (bamboo 3/16 wide, a fence post 4/16, a lone pane) is not something the plan
        // can promise to click: its hit points lie on the cell's face, beside the shape, and the game's ray misses it (Stage 4 farm test:
        // a grown bamboo segment was used as the neighbour to click, 4 re-plans, REPLAN_LOOP).
        if (clickable && !fullSolid && faceCoverage(cs) < MIN_FACE_COVERAGE) clickable = false;

        // ---- class and property driven rules
        Face attach = null;
        Set<Face> allowed = EnumSet.noneOf(Face.class);
        Set<Face> dependsOn = EnumSet.noneOf(Face.class);
        Phase phase = Phase.STRUCTURE;
        HitHalf half = HitHalf.ANY;
        Face look = null, yaw = null;
        boolean facingModeled = false;

        if (b instanceof WallTorchBlock || b instanceof WallRedstoneTorchBlock) {
            attach = face(s.get(Properties.HORIZONTAL_FACING)).opposite(); // WallTorchBlock.FACING points away from the wall
            facingModeled = true;
        } else if (b instanceof AbstractTorchBlock) {
            attach = Face.DOWN; // TorchBlock / RedstoneTorchBlock standing on the floor
        } else if (b instanceof WallMountedBlock) { // ButtonBlock, LeverBlock, GrindstoneBlock
            // WallMountedBlock.getPlacementState: clicked the top / bottom of a block -> FACE floor / ceiling and
            // FACING = ctx.getHorizontalPlayerFacing(); clicked a side -> FACE wall and FACING = the clicked side (away from the wall)
            BlockFace f = s.get(Properties.BLOCK_FACE);
            attach = f == BlockFace.FLOOR ? Face.DOWN : f == BlockFace.CEILING ? Face.UP : face(s.get(Properties.HORIZONTAL_FACING)).opposite();
            if (f != BlockFace.WALL) yaw = face(s.get(Properties.HORIZONTAL_FACING));
            facingModeled = true;
        } else if (b instanceof LadderBlock || b instanceof WallSignBlock || b instanceof TripwireHookBlock || b instanceof WallBannerBlock) {
            attach = face(s.get(Properties.HORIZONTAL_FACING)).opposite();
            facingModeled = true;
        } else if (b instanceof LanternBlock) {
            attach = s.get(Properties.HANGING) ? Face.UP : Face.DOWN;
        } else if (b instanceof RedstoneWireBlock || b instanceof AbstractRailBlock || b instanceof AbstractPressurePlateBlock
            || b instanceof CarpetBlock || b instanceof PlantBlock || b instanceof AbstractRedstoneGateBlock
            || b instanceof SignBlock || b instanceof BannerBlock || b instanceof DoorBlock || b instanceof KelpBlock || b instanceof KelpPlantBlock) {
            attach = Face.DOWN; // needs a block to rest on
        }
        if (attach != null) allowed.add(attach);

        if (b instanceof FallingBlock) { /* handled below via needsSupport */ }

        if (b instanceof PillarBlock) { // logs, stripped logs, hay bales, bone blocks, quartz / purpur pillars, chains: axis = axis of the clicked face
            switch (s.get(Properties.AXIS)) {
                case X -> { allowed.add(Face.EAST); allowed.add(Face.WEST); }
                case Y -> { allowed.add(Face.UP); allowed.add(Face.DOWN); }
                case Z -> { allowed.add(Face.SOUTH); allowed.add(Face.NORTH); }
            }
        }
        if (b instanceof HopperBlock) {
            // HopperBlock.getPlacementState: FACING = ctx.getSide().getOpposite(), and DOWN for either vertical side. So a hopper
            // pointing sideways is clicked against the block it points into; one pointing down against the block below OR above it.
            Face hf = face(s.get(Properties.HOPPER_FACING));
            allowed.add(hf);
            if (hf == Face.DOWN) allowed.add(Face.UP);
            facingModeled = true;
        }
        if (b instanceof ShulkerBoxBlock) { // FACING = the clicked side, so the clicked block is on the opposite side
            allowed.add(face(s.get(Properties.FACING)).opposite());
            facingModeled = true;
        }
        if (b instanceof TrapdoorBlock) { // FACING = clicked side (wall mode); the half comes from where on that side the click lands
            allowed.add(face(s.get(Properties.HORIZONTAL_FACING)).opposite());
            half = s.get(Properties.BLOCK_HALF) == BlockHalf.TOP ? HitHalf.TOP : HitHalf.BOTTOM;
            facingModeled = true;
        }
        if (b instanceof StairsBlock) { // StairsBlock.getPlacementState: FACING = player's horizontal facing, HALF from the click height
            yaw = face(s.get(Properties.HORIZONTAL_FACING));
            half = s.get(Properties.BLOCK_HALF) == BlockHalf.TOP ? HitHalf.TOP : HitHalf.BOTTOM;
            dependsOn.addAll(EnumSet.of(Face.NORTH, Face.SOUTH, Face.WEST, Face.EAST)); // the corner shape depends on neighbouring stairs
            facingModeled = true;
        }
        if (b instanceof SlabBlock) {
            SlabType t = s.get(Properties.SLAB_TYPE);
            half = t == SlabType.TOP ? HitHalf.TOP : t == SlabType.BOTTOM ? HitHalf.BOTTOM : HitHalf.ANY; // DOUBLE = two slabs (Stage 3)
        }
        if (b instanceof AbstractChestBlock<?>) { // ChestBlock.getPlacementState: FACING = player's horizontal facing, opposite
            yaw = face(s.get(Properties.HORIZONTAL_FACING)).opposite();
            dependsOn.addAll(EnumSet.of(Face.NORTH, Face.SOUTH, Face.WEST, Face.EAST)); // double chests merge with a neighbouring chest
            phase = Phase.COMPONENTS;
            facingModeled = true;
        }
        if (b instanceof AbstractFurnaceBlock || b instanceof GlazedTerracottaBlock || b instanceof CarvedPumpkinBlock
            || b instanceof LecternBlock || b instanceof AbstractRedstoneGateBlock) { // FACING = player's horizontal facing, opposite
            yaw = face(s.get(Properties.HORIZONTAL_FACING)).opposite();
            facingModeled = true;
            if (b instanceof AbstractFurnaceBlock || b instanceof LecternBlock) phase = Phase.COMPONENTS;
        }
        if (b instanceof DoorBlock || b instanceof FenceGateBlock || b instanceof BedBlock || b instanceof net.minecraft.block.CampfireBlock) { // CampfireBlock.getPlacementState also uses ctx.getHorizontalPlayerFacing.
            yaw = face(s.get(Properties.HORIZONTAL_FACING));
            facingModeled = true;
        }
        if (b instanceof ObserverBlock) {
            // ObserverBlock.getPlacementState: FACING = ctx.getPlayerLookDirection().getOpposite().getOpposite(), i.e. the observer's
            // face points the way the player LOOKS (look down -> facing=down). Proven by placing it for real in runSelftest.
            look = face(s.get(Properties.FACING));
            facingModeled = true;
            phase = Phase.OBSERVERS;
            // "observers AFTER the blocks they observe": it pulses when the watched cell changes, so that cell comes first (found by
            // the Stage 3 farm build: an observer placed below its watched block fired the chain and the piston when that block came)
            dependsOn.add(face(s.get(Properties.FACING)));
        }
        if (b instanceof PistonBlock || b instanceof DispenserBlock || b instanceof BarrelBlock || b instanceof CommandBlock) {
            // PistonBlock / DispenserBlock (and DropperBlock) / BarrelBlock / CommandBlock.getPlacementState:
            // FACING = ctx.getPlayerLookDirection().getOpposite(): the front points back at the player (look down -> facing=up)
            look = face(s.get(Properties.FACING)).opposite();
            facingModeled = true;
            phase = Phase.COMPONENTS;
        }
        if (b instanceof CrafterBlock) {
            // CrafterBlock.getPlacementState: facing = look.getOpposite(); rotation = UP for a sideways facing, the player's horizontal
            // facing for facing=up, and its opposite for facing=down. ORIENTATION = Orientation.byDirections(facing, rotation).
            Orientation o = s.get(Properties.ORIENTATION);
            Face facing = face(o.getFacing());
            look = facing.opposite();
            if (facing == Face.UP) yaw = face(o.getRotation());
            else if (facing == Face.DOWN) yaw = face(o.getRotation()).opposite();
            facingModeled = true;
            phase = Phase.COMPONENTS;
        }
        if (b instanceof HopperBlock || b instanceof ShulkerBoxBlock || b instanceof NoteBlock || b instanceof AbstractSignBlock) {
            phase = phase == Phase.STRUCTURE ? Phase.COMPONENTS : phase;
        }
        // A note block's instrument follows the block below it (and a mob head above it): vanilla NoteBlock.getStateForNeighborUpdate changes the state when a
        // neighbour on the Y axis is placed. An observer watching it pulses at that moment (Bone Bottem, found in the game 2026-10-03: the observer under a note
        // block was placed after the observer above it, the instrument changed, the pulse fired two dispensers and a piston before the build was complete).
        // dependsOnNeighbors makes the guard place the observer after those two neighbours (RedstoneGuard.watchedCells).
        if (b instanceof NoteBlock) dependsOn.addAll(EnumSet.of(Face.UP, Face.DOWN));
        if (b instanceof RedstoneWireBlock) {
            dependsOn.addAll(EnumSet.allOf(Face.class)); // connections to every neighbour
            phase = Phase.POWER;
        }
        if (b instanceof AbstractRailBlock) {
            dependsOn.addAll(EnumSet.allOf(Face.class)); // the rail shape follows the neighbouring rails
            phase = Phase.COMPONENTS;
        }
        if (b instanceof RedstoneTorchBlock || b instanceof WallRedstoneTorchBlock || b instanceof AbstractRedstoneGateBlock
            || b instanceof ButtonBlock || b instanceof LeverBlock || b instanceof AbstractPressurePlateBlock
            || b == Blocks.REDSTONE_BLOCK || b instanceof DaylightDetectorBlock) {
            phase = Phase.POWER; // power sources and repeaters: as late as possible so nothing fires while half built
        } else if (b instanceof AbstractTorchBlock || b instanceof LanternBlock) {
            phase = Phase.COMPONENTS;
        }
        if (b instanceof net.minecraft.block.TntBlock) phase = Phase.TNT; // TNT goes last of all (and only with confirm-tnt)

        boolean interactive = isInteractive(b);
        boolean gravity = b instanceof FallingBlock;
        // blocks whose facing property is not covered by any rule above
        boolean unmodeled = !facingModeled && look == null && yaw == null && !(b instanceof PillarBlock)
            && (s.contains(Properties.FACING) || s.contains(Properties.HORIZONTAL_FACING) || s.contains(Properties.HOPPER_FACING));
        if (hazard(s)) { // never walked into, never stood on (see hazard)
            standable = 0;
            passable = false;
        }
        // A waterlogged block whose surface lies below the water's own surface (a source fills 8/9 of its cell: a bottom trapdoor 3/16, a bottom slab or
        // stair 1/2) is no floor: the feet would stand IN the water, where a jump cannot climb a step (Bone Bottem, found in the game 2026-10-03: the
        // walk crossed a filled trapdoor and failed three jumps onto the block beside it) and "never in water" is broken. Surfaces at or above 8/9
        // (a top slab, a full block, leaves) keep the body dry.
        if (s.contains(Properties.WATERLOGGED) && s.get(Properties.WATERLOGGED) && standable < WATER_SURFACE - 1e-6) standable = 0;
        // A waterlogged block is placed dry and then FILLED (the executor's FILL_WATER follow-up), and the water it holds is released the moment it is
        // filled: it belongs to the last phase with the fluids, after every block that seals it (LESSONS.md S5-15: it used to keep its structure
        // phase, and the inside-out order put a waterlogged slab FIRST - before its four walls - so its water ran over the whole site)
        if (s.contains(Properties.WATERLOGGED) && s.get(Properties.WATERLOGGED)) phase = Phase.FLUIDS;
        WaterNeed waterNeed = waterNeed(s);
        if (waterNeed != WaterNeed.NONE) phase = Phase.FLUIDS;
        if (waterNeed == WaterNeed.FULL_CELL || waterNeed == WaterNeed.SOURCE) {
            passable = false; // empty plant collision does not make its water a dry route
            standable = 0;
        }
        // the surfaces a click can really hit (a brewing stand's base plate, a chest's side 1 px inside the cell...): null for a cube
        ClickFaces faces = !fullSolid && (clickable || b instanceof KelpBlock || b instanceof KelpPlantBlock) ? clickFacesOf(s) : null;
        BlockRules rules = new BlockRules(fullSolid, standable, passable, clickable, gravity, attach, allowed, dependsOn, phase, half, look, yaw, interactive, faces);
        // the shape the crosshair ray hits (Stage 5): stored only where it differs from the old two-way guess (a cube if not passable, else nothing)
        Outline outline = outlineOf(s, world, pos);
        Outline guess = passable ? Outline.EMPTY : Outline.FULL;
        Traits traits = outline.equals(guess) ? Traits.NONE : Traits.NONE.withOutline(outline);
        // Yarn LivingEntity.travel reads Block.getSlipperiness from the supporting block.
        if (b.getSlipperiness() != Blocks.DIRT.getSlipperiness()) traits = traits.withUnusualSlipperiness();
        // Yarn FlowableFluid.receivesFlow uses collision shapes. Aquatic plants can
        // have a large crosshair outline but no collision, so their water still flows.
        Outline fluidCollision = toOutline(world != null && pos != null ? s.getCollisionShape(world, pos) : cs);
        if (!fluidCollision.equals(outline)) traits = traits.withFluidCollision(fluidCollision);
        if (waterNeed != WaterNeed.NONE) traits = traits.withWaterNeed(waterNeed);
        // Yarn AbstractPlantPartBlock.canPlaceAt / SeagrassBlock.canPlaceAt use
        // the native full UP support square, not collision height or clickability.
        boolean kelp = b instanceof KelpBlock || b instanceof KelpPlantBlock;
        var soil = kelp ? com.smartbuilder.planner.AquaticPlacement.Soil.KELP
            : b instanceof SeagrassBlock || b instanceof TallSeagrassBlock
                ? com.smartbuilder.planner.AquaticPlacement.Soil.FULL_TOP : com.smartbuilder.planner.AquaticPlacement.Soil.NONE;
        boolean fullTop = s.isSideSolidFullSquare(world == null ? EmptyBlockView.INSTANCE : world,
            pos == null ? BlockPos.ORIGIN : pos, Direction.UP);
        if (kelp || soil != com.smartbuilder.planner.AquaticPlacement.Soil.NONE || fullTop && !fullSolid || b == Blocks.MAGMA_BLOCK || b == Blocks.SOUL_SAND)
            traits = traits.withAquatic(new com.smartbuilder.planner.AquaticRules(soil, kelp, fullTop, b == Blocks.MAGMA_BLOCK,
                b == Blocks.SOUL_SAND, com.smartbuilder.planner.BubbleFeed.NONE));
        if (b instanceof KelpBlock || b instanceof KelpPlantBlock || b instanceof SeagrassBlock || b instanceof TallSeagrassBlock) {
            traits = traits.withFluid(Fluid.WATER, 0);
        }
        // Stage 5: is the block breakable at all (the game's own fact: hardness -1 = no tool, ever - bedrock, barrier...), is it a container
        // that may hold items (chests, barrels, hoppers, furnaces, dispensers, brewing stands, shulker boxes: the executor inspects the real
        // inventory before mining one, never the planner), is placing INTO it free (grass, flowers, snow: no break step needed)
        boolean breakable = s.getHardness(EmptyBlockView.INSTANCE, BlockPos.ORIGIN) != -1.0F;
        boolean container = isContainer(b);
        boolean replaceableInto = s.isReplaceable();
        if (!breakable || container || replaceableInto) traits = traits.withBreakable(breakable).withContainer(container).withReplaceable(replaceableInto);
        if (b instanceof net.minecraft.block.ChestBlock) {
            // Yarn ChestBlock.getPlacementState: sneaking suppresses automatic
            // merging except when clicking the intended single chest's side.
            boolean paired = s.get(Properties.CHEST_TYPE) != net.minecraft.block.enums.ChestType.SINGLE;
            traits = traits.withChest(new com.smartbuilder.planner.ChestPlacement(face(s.get(Properties.HORIZONTAL_FACING)),
                paired ? face(net.minecraft.block.ChestBlock.getFacing(s)) : null, b == Blocks.TRAPPED_CHEST));
        }
        // waterlogged / waterloggable: the block holds a water source inside it, or could
        if (s.contains(Properties.WATERLOGGED)) traits = traits.withWater(s.get(Properties.WATERLOGGED), true);
        // Stage 6: what the block is to redstone (a source, a relay, a machine, an observer, TNT, or just a conductor)
        Redstone redstone = redstoneOf(s);
        if (!redstone.equals(Redstone.NONE)) traits = traits.withRedstone(redstone);
        if (isDynamic(s)) traits = traits.withDynamic(true);
        if (hollow) traits = traits.withHollow(true);
        if (fullSolid && !gravity && breakable && !container && GROUND.contains(b)) traits = traits.withDiggable(true); // Stage 6: a pit may dig it
        // Yarn Waterloggable/BucketItem: install the dry block, then use water on
        // that block. Export both native collision/placement states, so the pure
        // planner never has to guess the dry ladder's or trapdoor's physics.
        if (s.contains(Properties.WATERLOGGED) && s.get(Properties.WATERLOGGED))
            traits = traits.withDryPlacement(map(s.with(Properties.WATERLOGGED, false), world, pos).rules());
        if (!traits.isDefault()) rules = rules.withTraits(traits);
        return new Mapped(rules, unmodeled);
    }

    /**
     * Plain ground a temporary pit ({@code Pits}) may dig and put back: every one of these gives an item back when mined by hand or with a pickaxe that
     * can be placed again as the same block or a stand-in (grass block and podzol give dirt, stone gives cobblestone, deepslate gives cobbled deepslate).
     * Ore, glass, ice, leaves, containers and anything with a special drop are deliberately NOT here: their drop cannot restore the terrain.
     */
    private static final java.util.Set<Block> GROUND = java.util.Set.of(Blocks.DIRT, Blocks.GRASS_BLOCK, Blocks.COARSE_DIRT, Blocks.PODZOL, Blocks.MYCELIUM,
        Blocks.ROOTED_DIRT, Blocks.STONE, Blocks.COBBLESTONE, Blocks.GRANITE, Blocks.DIORITE, Blocks.ANDESITE, Blocks.TUFF, Blocks.DEEPSLATE,
        Blocks.COBBLED_DEEPSLATE, Blocks.NETHERRACK, Blocks.END_STONE, Blocks.BLACKSTONE);

    /**
     * Does the block change BY ITSELF (growth: bamboo, sugar cane, cactus, kelp, crops, saplings, vines...)? An observer that watches it fires whenever
     * it grows - in the middle of the build too - so such an observer counts as a power source in the redstone rules. Grass and mycelium spread onto
     * other blocks; they themselves stay as they are.
     */
    static boolean isDynamic(BlockState s) {
        Block b = s.getBlock();
        if (b instanceof net.minecraft.block.SpreadableBlock) return false;
        return b instanceof net.minecraft.block.Fertilizable || b instanceof net.minecraft.block.SugarCaneBlock || b instanceof net.minecraft.block.CactusBlock
            || b instanceof net.minecraft.block.SweetBerryBushBlock || b instanceof net.minecraft.block.CocoaBlock || b instanceof net.minecraft.block.NetherWartBlock
            || b instanceof net.minecraft.block.VineBlock || b instanceof net.minecraft.block.ChorusFlowerBlock || b instanceof net.minecraft.block.AbstractFireBlock;
    }

    /**
     * What a block state is to redstone (Stage 6 hard rules): its role, the side that matters, and whether it is a conductor. The conductor flag is
     * the game's own {@code BlockState.isSolidBlock} (default: an opaque full cube; glass, pistons, observers, redstone blocks and TNT say "never").
     * Every kind and side follows the vanilla block class named in {@link Redstone}.
     */
    public static Redstone redstoneOf(BlockState s) {
        Block b = s.getBlock();
        boolean conductor = s.isSolidBlock(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
        Redstone.Kind kind;
        Face face = null;
        if (b == Blocks.REDSTONE_BLOCK) {
            kind = Redstone.Kind.BLOCK;
        } else if (b instanceof WallRedstoneTorchBlock) {
            kind = Redstone.Kind.TORCH;
            face = face(s.get(Properties.HORIZONTAL_FACING)).opposite(); // WallTorchBlock.FACING points away from the wall
        } else if (b instanceof RedstoneTorchBlock) {
            kind = Redstone.Kind.TORCH;
            face = Face.DOWN;
        } else if (b instanceof LeverBlock || b instanceof ButtonBlock) {
            kind = Redstone.Kind.SWITCH;
            BlockFace f = s.get(Properties.BLOCK_FACE);
            face = f == BlockFace.FLOOR ? Face.DOWN : f == BlockFace.CEILING ? Face.UP : face(s.get(Properties.HORIZONTAL_FACING)).opposite();
        } else if (b instanceof AbstractPressurePlateBlock) {
            kind = Redstone.Kind.PLATE;
            face = Face.DOWN;
        } else if (b instanceof DaylightDetectorBlock || b instanceof net.minecraft.block.TargetBlock || b instanceof TripwireHookBlock
            || b instanceof net.minecraft.block.LightningRodBlock || b instanceof net.minecraft.block.DetectorRailBlock
            || b instanceof net.minecraft.block.SculkSensorBlock) {
            kind = Redstone.Kind.SOURCE;
        } else if (b instanceof RedstoneWireBlock) {
            kind = Redstone.Kind.DUST;
        } else if (b instanceof net.minecraft.block.RepeaterBlock) {
            kind = Redstone.Kind.REPEATER;
            face = face(s.get(Properties.HORIZONTAL_FACING)); // FACING = the input side
        } else if (b instanceof net.minecraft.block.ComparatorBlock) {
            kind = Redstone.Kind.COMPARATOR;
            face = face(s.get(Properties.HORIZONTAL_FACING));
        } else if (b instanceof ObserverBlock) {
            kind = Redstone.Kind.OBSERVER;
            face = face(s.get(Properties.FACING));
        } else if (b instanceof PistonBlock) { // the sticky piston is a PistonBlock too; the head and the moving piston are not targets
            kind = Redstone.Kind.PISTON;
            face = face(s.get(Properties.FACING));
        } else if (b instanceof DispenserBlock) { // DropperBlock extends DispenserBlock
            kind = Redstone.Kind.DISPENSER;
            face = face(s.get(Properties.FACING));
        } else if (b instanceof CrafterBlock) {
            kind = Redstone.Kind.CRAFTER;
            face = face(s.get(Properties.ORIENTATION).getFacing());
        } else if (b instanceof net.minecraft.block.TntBlock) {
            kind = Redstone.Kind.TNT;
        } else if (b instanceof HopperBlock) {
            kind = Redstone.Kind.HOPPER; // (power-model audit: the blocks below only follow power; PLANNER.md "Power-sensitive blocks")
        } else if (b instanceof net.minecraft.block.PoweredRailBlock) { // POWERED_RAIL and ACTIVATOR_RAIL are two blocks of one class; they chain only with their own kind
            kind = b == Blocks.ACTIVATOR_RAIL ? Redstone.Kind.ACTIVATOR_RAIL : Redstone.Kind.POWERED_RAIL;
        } else if (b instanceof DoorBlock) {
            kind = Redstone.Kind.DOOR;
        } else if (b instanceof TrapdoorBlock) {
            kind = Redstone.Kind.TRAPDOOR;
        } else if (b instanceof FenceGateBlock) {
            kind = Redstone.Kind.FENCE_GATE;
        } else if (b instanceof NoteBlock) {
            kind = Redstone.Kind.NOTE_BLOCK;
        } else if (b instanceof BellBlock) {
            kind = Redstone.Kind.BELL;
        } else if (b instanceof net.minecraft.block.RedstoneLampBlock) {
            kind = Redstone.Kind.LAMP;
        } else if (b instanceof net.minecraft.block.BulbBlock) {
            kind = Redstone.Kind.COPPER_BULB;
        } else if (b instanceof net.minecraft.block.AbstractSkullBlock) {
            kind = Redstone.Kind.SKULL;
        } else {
            kind = Redstone.Kind.NONE;
        }
        return new Redstone(kind, face, conductor);
    }

    /** Has an inventory (Stage 5): breaking it can lose real items, so the EXECUTOR looks inside first (never the offline planner, which does not
     * know the contents). {@code AbstractFurnaceBlock} covers furnace/smoker/blast furnace; shulker boxes and barrels are chests in every way that
     * matters here. Lecterns/jukeboxes/decorated pots hold at most one item and are left out on purpose (CLAUDE.md names "chests, barrels, shulkers,
     * hoppers, furnaces, brewing stands, etc." - the multi-item, Inventory-backed containers). */
    private static boolean isContainer(Block b) {
        return b instanceof AbstractChestBlock<?> || b instanceof BarrelBlock || b instanceof ShulkerBoxBlock || b instanceof HopperBlock
            || b instanceof DispenserBlock || b instanceof AbstractFurnaceBlock || b instanceof BrewingStandBlock;
    }

    /** The outline of a state without a place (cached; blocks with a random model offset are computed at the origin). */
    private static final java.util.Map<BlockState, Outline> OUTLINES = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The OUTLINE shape of a state: the boxes {@code RaycastContext.ShapeType.OUTLINE} (the crosshair) meets, from the game's own
     * {@code BlockState.getOutlineShape}. Blocks with a per-position model offset are asked at their real position.
     */
    static Outline outlineOf(BlockState s, BlockView world, BlockPos pos) {
        if (s.hasModelOffset()) {
            if (world != null && pos != null) return toOutline(s.getOutlineShape(world, pos));
            return toOutline(s.getOutlineShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN));
        }
        return OUTLINES.computeIfAbsent(s, st -> toOutline(st.getOutlineShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN)));
    }

    /** A voxel shape as boxes in cell coordinates. */
    static Outline toOutline(VoxelShape shape) {
        if (shape.isEmpty()) return Outline.EMPTY;
        java.util.List<Box> boxes = shape.getBoundingBoxes();
        double[] a = new double[boxes.size() * 6];
        int i = 0;
        for (Box b : boxes) {
            a[i++] = b.minX;
            a[i++] = b.minY;
            a[i++] = b.minZ;
            a[i++] = b.maxX;
            a[i++] = b.maxY;
            a[i++] = b.maxZ;
        }
        return Outline.of(a);
    }

    /** {@link ClickSurfaces} per state, computed once (a state's outline never changes). */
    private static final java.util.Map<BlockState, java.util.Optional<ClickFaces>> FACES = new java.util.concurrent.ConcurrentHashMap<>();

    private static ClickFaces clickFacesOf(BlockState s) {
        return FACES.computeIfAbsent(s, st -> {
            // A chest half is a SINGLE chest (1 px inside the cell on every side) until its partner is placed next to it: the plan clicks
            // the first half before the second exists, so its shape at that moment is the single one, whatever the final type says (NEW AUTO
            // BREWER: the left half was planned against the flush side of the right half, the real half's side was 1 px inside, and the ray
            // from below hit the hopper under it instead).
            BlockState shape = st.getBlock() instanceof net.minecraft.block.ChestBlock && st.contains(Properties.CHEST_TYPE)
                ? st.with(Properties.CHEST_TYPE, net.minecraft.block.enums.ChestType.SINGLE) : st;
            return java.util.Optional.ofNullable(ClickSurfaces.of(shape.getOutlineShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN)));
        }).orElse(null);
    }

    public static BlockRules rulesFor(BlockState s) {
        return map(s).rules();
    }

    /**
     * Water / lava as their own rules (Stage 5): source (level 0, {@code FluidState.isStill()}) or flowing (level 1-8; {@code FluidBlock.LEVEL},
     * a falling column reads 8 - {@code FluidBlock.getLevel} is the render level, the raw property value is what the planner needs, see
     * {@code FluidBlock.getStateForNeighborUpdate}). Never clickable, never standable, no outline (the crosshair ray goes through fluids);
     * the walker still never wades ({@link #hazard}).
     */
    private static BlockRules fluidRules(BlockState s) {
        FluidState fs = s.getFluidState();
        Fluid kind = s.isOf(Blocks.LAVA) ? Fluid.LAVA : Fluid.WATER; // (the block, not the fluid TAG: tags are not loaded in a unit test, where every lava block would read as water)
        int level = s.contains(FluidBlock.LEVEL) ? s.get(FluidBlock.LEVEL) : 0; // bubble columns contain still water
        Traits t = Traits.NONE.withOutline(Outline.EMPTY).withFluid(kind, level);
        if (s.isOf(Blocks.BUBBLE_COLUMN)) t = t.withAquatic(new com.smartbuilder.planner.AquaticRules(
            com.smartbuilder.planner.AquaticPlacement.Soil.NONE, false, false, false, false,
            s.get(Properties.DRAG) ? com.smartbuilder.planner.BubbleFeed.DOWN : com.smartbuilder.planner.BubbleFeed.UP));
        return new BlockRules(false, 0, false, false, false, null, null, null, Phase.FLUIDS, HitHalf.ANY, null, null, false).withTraits(t);
    }

    private static WaterNeed waterNeed(BlockState s) {
        Block b = s.getBlock();
        // Exact Yarn sources: KelpBlock.getPlacementState, SeagrassBlock.getPlacementState,
        // TallSeagrassBlock.canPlaceAt and SeaPickleBlock.getPlacementState.
        if (b instanceof KelpBlock || b instanceof KelpPlantBlock || b instanceof SeagrassBlock || b instanceof TallSeagrassBlock) return WaterNeed.FULL_CELL;
        if (b instanceof SeaPickleBlock && s.get(Properties.WATERLOGGED)) return WaterNeed.SOURCE;
        // CoralParentBlock.getPlacementState: wet fans need full water before the click.
        if (b instanceof CoralParentBlock && s.get(Properties.WATERLOGGED)) return WaterNeed.FULL_CELL;
        // CoralBlockBlock.isInWater checks every adjacent fluid, including thin flows.
        // The solid coral cell itself is dry; it must not be marked as a water source.
        if (b instanceof CoralBlockBlock) return WaterNeed.TOUCHING;
        return WaterNeed.NONE;
    }

    /** The rules of a state at a place (see {@link #map(BlockState, BlockView, BlockPos)}). */
    public static BlockRules rulesFor(BlockState s, BlockView world, BlockPos pos) {
        return map(s, world, pos).rules();
    }

    /** Clicking these does something (opens a screen, toggles, tunes): the player has to sneak to place a block against them. */
    public static boolean isInteractive(Block b) {
        // Yarn 1.21.1 RedstoneWireBlock.onUse toggles dot/cross and can consume
        // the click before BlockItem.place. Sneak for any placement against dust.
        return b instanceof AbstractChestBlock<?> || b instanceof BarrelBlock || b instanceof ShulkerBoxBlock || b instanceof HopperBlock
            || b instanceof DispenserBlock || b instanceof AbstractFurnaceBlock || b instanceof CraftingTableBlock || b instanceof DoorBlock
            || b instanceof TrapdoorBlock || b instanceof FenceGateBlock || b instanceof ButtonBlock || b instanceof LeverBlock
            || b instanceof BedBlock || b instanceof AnvilBlock || b instanceof EnchantingTableBlock || b instanceof GrindstoneBlock
            || b instanceof LoomBlock || b instanceof StonecutterBlock || b instanceof SmithingTableBlock || b instanceof BrewingStandBlock
            || b instanceof BeaconBlock || b instanceof NoteBlock || b instanceof RedstoneWireBlock || b instanceof AbstractRedstoneGateBlock || b instanceof DaylightDetectorBlock
            || b instanceof CommandBlock || b instanceof LecternBlock || b instanceof JukeboxBlock || b instanceof BellBlock
            || b instanceof ComposterBlock || b instanceof FlowerPotBlock || b instanceof AbstractSignBlock || b instanceof CrafterBlock
            || b instanceof DecoratedPotBlock || b instanceof AbstractCauldronBlock || b instanceof CakeBlock
            || b == Blocks.CARTOGRAPHY_TABLE || b == Blocks.RESPAWN_ANCHOR || b == Blocks.CHISELED_BOOKSHELF;
    }

    /**
     * Height of the surface under the middle of the cell: the lowest of four samples just around the centre (a stair's low step,
     * not its high back). Sampling instead of testing the exact centre matters because the game splits an L-shaped stair into
     * boxes that meet exactly at x = 0.5.
     */
    private static double topAtCenter(VoxelShape cs) {
        double best = Double.MAX_VALUE;
        for (double dx : new double[]{-0.05, 0.05}) {
            for (double dz : new double[]{-0.05, 0.05}) {
                double px = 0.5 + dx, pz = 0.5 + dz, top = 0;
                for (Box box : cs.getBoundingBoxes()) {
                    if (box.minX <= px && px <= box.maxX && box.minZ <= pz && pz <= box.maxZ) top = Math.max(top, box.maxY);
                }
                best = Math.min(best, top);
            }
        }
        return best;
    }

    private static Face face(Direction d) {
        return Face.valueOf(d.name());
    }
}
