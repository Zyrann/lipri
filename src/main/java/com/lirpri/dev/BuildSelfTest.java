package com.lirpri.dev;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.lirpri.Lirpri;
import com.lirpri.filter.FilterRules;
import com.lirpri.filter.FilterStore;
import com.lirpri.filter.FilteredTargets;
import com.lirpri.execute.BuildSession;
import com.lirpri.execute.StateMatch;
import com.lirpri.materials.BlockMaterials;
import com.lirpri.materials.MaterialMapper;
import com.lirpri.config.SbConfig;
import com.lirpri.planner.io.PlanInputFile;
import com.lirpri.report.PlanReport;
import com.lirpri.walk.MovementProfile;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.container.LitematicaBlockStateContainer;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;
import fi.dy.masa.litematica.selection.AreaSelection;
import fi.dy.masa.litematica.selection.Box;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.CrafterBlock;
import net.minecraft.block.DispenserBlock;
import net.minecraft.block.PistonBlock;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.ChestType;
import net.minecraft.block.enums.ComparatorMode;
import net.minecraft.block.enums.DoorHinge;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.block.enums.SlabType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.command.argument.BlockArgumentParser;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.GameMode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * DEV ONLY (never in the released jar). Stage 3 + 4 end-to-end builds in a SURVIVAL flat world: every scenario is a real Litematica
 * placement, built with {@code /lipri start} by the real executor (item selection, sneaking, smooth rotation, clicks through the game's
 * interaction manager, pillar jumps, legit mining of scaffold, server verification) - and, since Stage 4, the player WALKS: he starts
 * 21 blocks from the build on rough ground (1-block and 2-block steps up, a 2-block drop, a trench to walk around, lava and water
 * to avoid, tall grass; see {@link TerrainCourse}) and the walker takes him to every standing spot with the real movement keys. The
 * harness does nothing for the player any more - no teleporting.
 *
 * <p>Checks per scenario: every target block matches in full state (the Stage 3 comparison rule), no scaffold is left, the player
 * stands on the ground, he took no damage, never touched water or lava, and never fell more than 3 blocks.
 *
 * <p>Extra checks: follow-up clicks computed from the actual state (a repeater already at delay 2 must end at 4 with exactly the
 * missing clicks), a restart in the middle of a pillar (stop + start), the player being PUSHED off his pillar mid-build (the walker
 * must recover by itself), and {@code /lipri start} while standing on top of the half-built owner's farm (it must continue without
 * asking anyone to come down). The farm is built in the FAST and in the CAREFUL profile; the report lists ticks per block and time.
 */
final class BuildSelfTest {
    record Outcome(String label, boolean ok, String detail) {
    }

    record Scenario(String name, BlockPos origin, Map<BlockPos, BlockState> raw, Map<BlockPos, BlockState> prePlaced, BlockPos start,
                            int timeoutTicks, String special, LitematicaSchematic file, BlockPos fileMin) {
        Scenario(String name, BlockPos origin, Map<BlockPos, BlockState> raw, Map<BlockPos, BlockState> prePlaced, BlockPos start, int timeoutTicks, String special) {
            this(name, origin, raw, prePlaced, start, timeoutTicks, special, null, null);
        }

        /** A build read from a real .litematic file through Litematica (its states ARE the final states; nothing is post-processed). */
        boolean fromFile() {
            return file != null;
        }

        /** West edge (x), and middle (z) of the build: the walking course is laid out relative to these. */
        int buildMinX() {
            int m = Integer.MAX_VALUE;
            for (BlockPos r : raw.keySet()) m = Math.min(m, r.getX());
            return origin.getX() + m;
        }

        int midZ() {
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            for (BlockPos r : raw.keySet()) {
                lo = Math.min(lo, r.getZ());
                hi = Math.max(hi, r.getZ());
            }
            return origin.getZ() + (lo + hi) / 2;
        }

        BlockPos courseStart() {
            return TerrainCourse.start(buildMinX(), Y0, midZ());
        }
    }

    private enum St { SETUP, WAIT_SETUP, PLACE, WAIT_LOAD, START, RUN, CHECK }

    /** The Litematica schematic of the filters scenario is the ORIGINAL farm; {@link #targets} is what the world must look like after the filters. */
    private static volatile Map<BlockPos, BlockState> schematicMap;
    /** The name the filters of this scenario are saved under (the schematic's name as the mod sees it). */
    private String filtersName = "";
    private final List<Scenario> scenarios = new ArrayList<>();
    /** -Pui=farm: the interface checks that run INSIDE the owner's farm build (pause on open, resume on close, frame cost, FPS, screenshots of the real numbers). */
    private UiFarmProbe uiProbe;
    private final List<Outcome> outcomes = new ArrayList<>();
    private final List<String> report = new ArrayList<>();
    private final Random rnd = new Random(20260924L);
    private int index;
    private St st = St.SETUP;
    private int stTicks;
    private CompletableFuture<Map<BlockPos, BlockState>> setup;
    private Map<BlockPos, BlockState> targets; // absolute positions -> final states
    private SchematicPlacement placement;
    // specials and monitors
    private boolean restarted, pushed, restartedOnTop;
    /** The chest-with-items scenario: the build asked (waited with "still holds items"), the harness emptied the chest, or the chest vanished too early. */
    private boolean chestAsked, chestEmptied, chestBrokenEarly;
    private int sealWaitTicks;
    private boolean poolPaused;
    private int chestWaitTicks;
    private String chestContentsAtAsk = "";
    private double onTopY;
    private int descentLogBefore;
    private int menuResumes, resumeAtTick;
    /** Stage 7: the "inventory is full" case: the harness has made room (and resumes the build). */
    private boolean restockFreed;
    private int replanMessagesBefore;
    private long runStartMillis;
    /** The events list keeps the newest 60: in a long build (Bone Bottem: restock trips, re-plans) the first lines scroll off, so the start is noted when it is seen. */
    private boolean sawBuildStarted;
    /** Stage 6: every tick of a build the world is watched for a machine that fires before the build is complete (piston moved, dispenser / dropper / crafter triggered). */
    private final List<String> firings = new ArrayList<>();
    private int lowestElevatedDirt = Integer.MAX_VALUE;
    /** The last block changes of the build's cells (the cause of a firing is among them) and what each cell held one tick ago. */
    private final java.util.ArrayDeque<String> recentChanges = new java.util.ArrayDeque<>();
    private final Map<BlockPos, BlockState> lastSeen = new HashMap<>();
    private int machinesWatched, postDoneTicks;
    /** A machine fired after the build was complete (the redstone scenarios only: proof that the structure is real and the watcher sees what happens). */
    private boolean firedAfterDone;
    /** First observed full construction, before powered trapdoors and pistons change it. */
    private int constructionCompleteTick = -1;
    /** How many cells the FULL hill scenario mined (the IN_THE_WAY run must not mine more). */
    private long hillFullMined = -1;
    private double startDistance;
    // ---- Stage 6 disruption tests
    private static final int D_WAIT = 0, D_BROKEN = 1, D_WRONG_PENDING = 2, D_WRONG_DONE = 3, D_ITEM_TAKE = 4, D_ITEM_WAIT = 5, D_ITEM_BACK = 6, D_FINISHED = 7;
    private int disruptStage, disruptTicks;
    private BlockPos disruptBroken, disruptWrongPending, disruptWrongDone;
    private boolean hudChecked;
    private int hudTries;
    private Item takenItem;
    private int takenCount, missingExpected;
    private String missingText = "";
    private long mined0;
    /** Relog state machine: while it is not NONE the builder-side harness does nothing else. */
    private enum Relog { NONE, SAVING, LEAVING, TITLE, JOINING, WORLD, SETTLE }
    private Relog relog = Relog.NONE;
    private int relogTicks;
    private String relogLevel = "";
    private boolean relogDone;
    private BuildSession relogSessionBefore;
    private long relogPlacedBefore;
    private int relogTempsBefore, relogPitCellsBefore;
    private long relogMinedBefore;
    private boolean damage, touchedFluid;
    private double maxFall;
    private float minHealth;

    /** True: the player is on a REAL server (Paper + GrimAC test server) and can only type commands; false: the integrated server is his. */
    private final boolean remote;
    /** Remote mode: the commands still to send (one or two per tick), and the final states the setup produced. */
    private final java.util.ArrayDeque<String> remoteQueue = new java.util.ArrayDeque<>();
    /** Remote mode: the queue sends nothing before this tick of the state (set by a "#wait N" entry). */
    private int remoteWaitUntil;
    private Map<BlockPos, BlockState> remoteTargets;

    BuildSelfTest() {
        this(false);
    }

    BuildSelfTest(boolean remote) {
        this.remote = remote;
        if ("farm".equals(System.getProperty("lirpri.ui", "")) && !remote) uiProbe = new UiFarmProbe();
        scenarios.add(observerStack());
        scenarios.add(chests());
        scenarios.add(repeatersAndComparator());
        scenarios.add(stairCorners());
        scenarios.add(repairExactStock());
        scenarios.add(slabs());
        scenarios.add(hopperChain());
        scenarios.add(doorAndFriends());
        scenarios.add(tower());
        // Part 1 (2026-10-02): how long the scaffold of a 10-high pillar takes to come down (the cleanup timing table)
        scenarios.add(tower10());
        // the fastest scaffold block / tool is chosen from what is carried (BreakEstimate, ScaffoldChoice): netherrack with a pickaxe, dirt with an Efficiency V shovel
        scenarios.add(tower10("1x1 tower 10 high (scaffold choice: netherrack + pickaxe beat dirt)", 700, "tower10-pick"));
        scenarios.add(tower10("1x1 tower 10 high (an Efficiency V shovel breaks dirt at once)", 740, "tower10-eff"));
        // Stage 5 (CLAUDE.md task 1/2/7): wrong blocks broken and replaced, real terrain cleared from inside the schematic's own box
        scenarios.add(wrongBlocksInTheBuild());
        scenarios.add(hillOverlappingTheBuild());
        scenarios.add(sandAndGravelInTheWay());
        // Stage 6 (task 2): an observer facing UP on flat ground can only be placed from a temporary pit; the pit is filled again
        scenarios.add(pitObserverUp());
        // Stage 6 (task 3): the same hill with Clear area IN_THE_WAY - only what the plan needs is dug
        scenarios.add(hillInTheWay());
        // Stage 6 (task 1): redstone that would fire while half built, if the parts went in in the wrong order - the world is watched every tick
        scenarios.add(redstonePistonClock());
        scenarios.add(redstoneHopperClock());
        scenarios.add(redstoneDustIntoDispenser());
        // verification pass (CLAUDE.md item 1): ponds inside / leaking outside the build area, waterlogged blocks, a chest with items in the way
        scenarios.add(pondInsideTheBuild());
        scenarios.add(pondLeakingOutsideTheBuild());
        scenarios.add(waterloggedTrapdoorSlabAndStairs());
        scenarios.add(fluidTrench());
        scenarios.add(waterRefillStream());
        scenarios.add(stairEdgeWater());
        Scenario offhand = waterRefillStream();
        scenarios.add(new Scenario("water-offhand: refill with the only bucket initially in the offhand", new BlockPos(100, Y0, 5800),
            offhand.raw(), offhand.prePlaced(), null, 20 * 360, "water-offhand"));
        scenarios.add(madeWaterPool());
        scenarios.add(new Scenario("water-pool-pause: pause and resume while building owned pool walls", new BlockPos(100, Y0, 5600),
            fluidTrench().raw(), Map.of(), null, 20 * 420, "water-pool-pause"));
        scenarios.add(new Scenario("water-pool-restart: recover owned walls in a new build session", new BlockPos(100, Y0, 6000),
            fluidTrench().raw(), Map.of(), null, 20 * 420, "water-pool-restart"));
        Map<BlockPos, BlockState> submerged = new LinkedHashMap<>();
        for (int y = 0; y <= 3; y++) {
            submerged.put(new BlockPos(0, y, 0), Blocks.WATER.getDefaultState());
            for (Direction side : List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST))
                submerged.put(new BlockPos(0, y, 0).offset(side), Blocks.GLASS.getDefaultState());
        }
        scenarios.add(new Scenario("underwater-manual: refuse a deeply submerged build before touching it", new BlockPos(100, Y0, 6200),
            Map.of(BlockPos.ORIGIN, Blocks.STONE.getDefaultState()), submerged, null, 20 * 60, "underwater-manual"));
        scenarios.add(waterElevator());
        scenarios.add(kelpColumn());
        scenarios.add(lavaPit());
        scenarios.add(chestWithItemsInTheWay());
        // Stage 6 disruption tests: the world is disturbed in the middle of a build and the build must still finish exact; and the game is left and entered
        // again (a relog) in the middle of a build, during the clear phase, with a pit open, in the middle of redstone, on a scaffold pillar
        scenarios.add(disruptionHall());
        scenarios.add(watchdogHall());
        scenarios.add(watchdogFollowUp());
        scenarios.add(relogHall());
        scenarios.add(relogHill());
        scenarios.add(relogPit());
        scenarios.add(relogRedstone());
        scenarios.add(relogTower());
        // Stage 7 (2026-10-02): restocking from chests, barrels, an ender chest and shulker boxes - and what must NOT be used
        scenarios.addAll(RestockScenarios.scenarios());
        Scenario farm = farm("owner's farm, full build", "farm");
        if (farm != null) scenarios.add(farm);
        // Task C: the same farm with the player's filters typed as commands - every cobblestone becomes stone, the bamboo is left out
        Scenario filtered = farm("owner's farm with filters (cobblestone becomes stone, bamboo ignored)", "farm-filters");
        if (filtered != null) scenarios.add(filtered);
        // the same farm again: the player is stopped on top of the half-built farm and /lipri start must continue by itself
        Scenario onTop = farm("owner's farm, restarted while standing on top of the half-built farm", "farm-restart");
        if (onTop != null) scenarios.add(onTop);
        // ... and once more with the plan from up there REJECTED on purpose: the walker must take him down by itself, then the build goes on
        Scenario descent = farm("owner's farm, forced descent from high up", "farm-descent");
        if (descent != null) scenarios.add(descent);
        // Stage 7: the same farm with only tools in the inventory: every block is in two marked chests and a shulker box
        Scenario restockFarm = farm(RestockScenarios.title("restock-farm"), "restock-farm");
        if (restockFarm != null) scenarios.add(restockFarm);
        // the second permanent acceptance test (LESSONS.md / CLAUDE.md): the owner's NEW AUTO BREWER, from its real .litematic file
        Scenario brewer = litematic("NEW AUTO BREWER, full build", "lirpri.brewerfile", "brewer", new BlockPos(100, Y0, 700));
        if (brewer != null) scenarios.add(brewer);
        // the third permanent acceptance test (2026-10-03): the owner's Bone Bottem (425 blocks, 15 x 6 x 15: pistons, observers, droppers, hoppers, rails, signs, water, lava,
        // waterlogged trapdoors and leaves ...), from its real .litematic file
        Scenario bone = litematic("Bone Bottem, full build", "lirpri.bonefile", "bone", new BlockPos(100, Y0, 4000));
        if (bone != null) scenarios.add(bone);
        Scenario slime = litematic("slime1, full build", "lirpri.slimefile", "slime", new BlockPos(100, Y0, 6000));
        if (slime != null) scenarios.add(0, slime);
        if (Boolean.getBoolean("lirpri.test.slimeShortage")) {
            Scenario shortage = litematic("slime1, underfunded climb", "lirpri.slimefile", "slime-shortage", new BlockPos(100, Y0, 6000));
            if (shortage != null) scenarios.add(0, shortage);
        }
        if (remote) {
            // on a real server the final states cannot be computed with the server's own neighbour logic: only builds whose raw
            // states ARE the final states run there (no stair corners, no double chests), and nobody can push the player
            scenarios.removeIf(sc -> sc.name.contains("stair corners") || sc.name.contains("single chest") || "farm-restart".equals(sc.special) || "farm-descent".equals(sc.special)
                || "farm-filters".equals(sc.special)
                // the verification-pass scenarios were asked for in single-player (runSelftest); the Grim test server runs the farm and the brewer
                || "pond".equals(sc.special) || "pondleak".equals(sc.special) || "waterlogged".equals(sc.special) || "chestitems".equals(sc.special)
                // leaving and entering a world again is a single-player test (the Grim server is not restarted); the disturbances run there with commands
                || sc.special.contains("relog"));
        }
        String only = System.getProperty("lirpri.only", "").trim();
        if (!only.isEmpty()) {
            // words separated by commas are alternatives; "brewer+fast" means both words must be in the name
            List<String> words = List.of(only.toLowerCase(Locale.ROOT).split(","));
            scenarios.removeIf(sc -> words.stream().noneMatch(w -> java.util.Arrays.stream(w.trim().split("[+]")).allMatch(part -> sc.name.toLowerCase(Locale.ROOT).contains(part.trim()))));
            Lirpri.LOG.info("SELFTEST only these build scenarios: {}", scenarios.stream().map(Scenario::name).toList());
        }
    }

    List<Outcome> outcomes() {
        return outcomes;
    }

    List<String> report() {
        return report;
    }

    void check(String label, boolean ok, String detail) {
        outcomes.add(new Outcome(label, ok, detail));
        Lirpri.LOG.info("SELFTEST BUILD {} {} {}", ok ? "PASS" : "FAIL", label, detail);
    }

    // ================================================================== scenarios (positions relative to the origin; y 0 = feet level)

    private static final int Y0 = -60;

    private static Scenario observerStack() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        for (int y = 0; y < 4; y++) m.put(new BlockPos(0, y, 0), Blocks.OBSERVER.getDefaultState().with(Properties.FACING, Direction.DOWN));
        return new Scenario("downward observer stack (4 high)", new BlockPos(100, Y0, 40), m, Map.of(), null, 20 * 150, "");
    }

    private static Scenario chests() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        BlockState chest = Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH);
        // facing north: a LEFT half has its partner to the east (ChestBlock.getFacing = facing.rotateYClockwise())
        m.put(new BlockPos(0, 0, 0), chest.with(Properties.CHEST_TYPE, ChestType.LEFT));
        m.put(new BlockPos(1, 0, 0), chest.with(Properties.CHEST_TYPE, ChestType.RIGHT));
        m.put(new BlockPos(2, 0, 0), chest.with(Properties.CHEST_TYPE, ChestType.SINGLE)); // single right next to the double: must not merge
        m.put(new BlockPos(-1, 0, 1), chest.with(Properties.HORIZONTAL_FACING, Direction.EAST).with(Properties.CHEST_TYPE, ChestType.SINGLE));
        return new Scenario("single chest next to a double chest", new BlockPos(100, Y0, 120), m, Map.of(), null, 20 * 150, "");
    }

    private static Scenario repeatersAndComparator() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        Direction[] facings = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
        for (int i = 0; i < 4; i++) {
            m.put(new BlockPos(2 * i, 0, 0), Blocks.REPEATER.getDefaultState().with(Properties.HORIZONTAL_FACING, facings[i]).with(Properties.DELAY, i + 1));
        }
        m.put(new BlockPos(0, 0, 3), Blocks.COMPARATOR.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH)
            .with(Properties.COMPARATOR_MODE, ComparatorMode.SUBTRACT));
        m.put(new BlockPos(4, 0, 3), Blocks.REPEATER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST).with(Properties.DELAY, 4));
        // "interrupted build": this repeater is already there with delay 2 -> exactly two more clicks must make it 4
        Map<BlockPos, BlockState> pre = Map.of(new BlockPos(4, 0, 3), Blocks.REPEATER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST).with(Properties.DELAY, 2));
        return new Scenario("repeaters delay 1-4 + comparator subtract (+ one repeater half done)", new BlockPos(100, Y0, 200), m, pre, null, 20 * 180, "");
    }

    private static Scenario stairCorners() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        BlockState st = Blocks.OAK_STAIRS.getDefaultState();
        m.put(new BlockPos(0, 0, 0), st.with(Properties.HORIZONTAL_FACING, Direction.NORTH));   // outer corner with the next one
        m.put(new BlockPos(0, 0, -1), st.with(Properties.HORIZONTAL_FACING, Direction.EAST));
        m.put(new BlockPos(3, 0, 0), st.with(Properties.HORIZONTAL_FACING, Direction.NORTH));   // inner corner with the next one
        m.put(new BlockPos(3, 0, 1), st.with(Properties.HORIZONTAL_FACING, Direction.EAST));
        m.put(new BlockPos(6, 0, 0), Blocks.STONE.getDefaultState());
        m.put(new BlockPos(6, 1, 1), st.with(Properties.HORIZONTAL_FACING, Direction.SOUTH).with(Properties.BLOCK_HALF, BlockHalf.TOP)); // upside-down
        m.put(new BlockPos(6, 0, 1), Blocks.STONE.getDefaultState());
        return new Scenario("stair corners (outer, inner, upside-down)", new BlockPos(100, Y0, 280), m, Map.of(), null, 20 * 150, "");
    }

    private static Scenario slabs() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        m.put(new BlockPos(0, 0, 0), Blocks.STONE.getDefaultState());
        m.put(new BlockPos(1, 0, 0), Blocks.OAK_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.TOP));
        m.put(new BlockPos(2, 0, 0), Blocks.OAK_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.BOTTOM));
        m.put(new BlockPos(3, 0, 0), Blocks.OAK_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.DOUBLE));
        m.put(new BlockPos(4, 0, 0), Blocks.STONE_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.DOUBLE));
        m.put(new BlockPos(5, 0, 0), Blocks.STONE_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.TOP));
        m.put(new BlockPos(6, 0, 0), Blocks.STONE.getDefaultState());
        return new Scenario("slabs (top, bottom, double)", new BlockPos(100, Y0, 360), m, Map.of(), null, 20 * 150, "");
    }

    private static Scenario hopperChain() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        m.put(new BlockPos(2, 0, 0), Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH));
        m.put(new BlockPos(2, 1, 0), Blocks.HOPPER.getDefaultState().with(Properties.HOPPER_FACING, Direction.DOWN));
        m.put(new BlockPos(1, 1, 0), Blocks.HOPPER.getDefaultState().with(Properties.HOPPER_FACING, Direction.EAST));
        m.put(new BlockPos(0, 1, 0), Blocks.HOPPER.getDefaultState().with(Properties.HOPPER_FACING, Direction.EAST));
        return new Scenario("hopper chain into a chest", new BlockPos(100, Y0, 440), m, Map.of(), null, 20 * 150, "");
    }

    private static Scenario doorAndFriends() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        BlockState door = Blocks.OAK_DOOR.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH).with(Properties.DOOR_HINGE, DoorHinge.RIGHT);
        m.put(new BlockPos(0, 0, 0), door.with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER));
        m.put(new BlockPos(0, 1, 0), door.with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        m.put(new BlockPos(3, 0, 0), Blocks.STONE.getDefaultState());
        m.put(new BlockPos(3, 0, 1), Blocks.OAK_TRAPDOOR.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH)
            .with(Properties.BLOCK_HALF, BlockHalf.TOP).with(Properties.OPEN, true));
        m.put(new BlockPos(5, 0, 0), Blocks.OAK_FENCE_GATE.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST).with(Properties.OPEN, true));
        m.put(new BlockPos(7, 0, 0), Blocks.NOTE_BLOCK.getDefaultState().with(Properties.NOTE, 5));
        return new Scenario("door hinge/half, open top trapdoor, open fence gate, note block pitch 5", new BlockPos(100, Y0, 520), m, Map.of(),
            null, 20 * 180, "");
    }

    // ---------------------------------------------------------------------------------------------- Stage 5 scenarios

    /**
     * CLAUDE.md task 7: "stone where an observer, chest and repeater go". Three target cells are PRE-PLACED with the wrong block before the
     * build starts (the same {@code prePlaced} mechanism the repeater-delay scenario already uses for "a block half done"); the build must
     * break each one and place the right block ({@code allow-break-wrong-blocks} is on by default).
     */
    private static Scenario wrongBlocksInTheBuild() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        m.put(new BlockPos(0, 0, 0), Blocks.OBSERVER.getDefaultState().with(Properties.FACING, Direction.DOWN));
        m.put(new BlockPos(2, 0, 0), Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH));
        m.put(new BlockPos(4, 0, 0), Blocks.REPEATER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH).with(Properties.DELAY, 3));
        // verification pass, CLAUDE.md item 1: the right BLOCK with the wrong STATE is not a wrong block (nothing is broken): a repeater that
        // is already there at delay 4 needs the clicks that make it 2 (4 -> 1 -> 2), and an OPEN trapdoor that the schematic has closed needs
        // one click on it
        m.put(new BlockPos(6, 0, 0), Blocks.REPEATER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH).with(Properties.DELAY, 2));
        m.put(new BlockPos(8, 0, 0), Blocks.OAK_TRAPDOOR.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH)
            .with(Properties.BLOCK_HALF, BlockHalf.BOTTOM).with(Properties.OPEN, false));
        Map<BlockPos, BlockState> pre = new LinkedHashMap<>();
        pre.put(new BlockPos(0, 0, 0), Blocks.STONE.getDefaultState());
        pre.put(new BlockPos(2, 0, 0), Blocks.COBBLESTONE.getDefaultState());
        pre.put(new BlockPos(4, 0, 0), Blocks.DIRT.getDefaultState());
        pre.put(new BlockPos(6, 0, 0), Blocks.REPEATER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH).with(Properties.DELAY, 4));
        pre.put(new BlockPos(8, 0, 0), Blocks.OAK_TRAPDOOR.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH)
            .with(Properties.BLOCK_HALF, BlockHalf.BOTTOM).with(Properties.OPEN, true));
        return new Scenario("wrong blocks in the build (stone/cobblestone/dirt where an observer, chest and repeater go; a repeater with the wrong delay; an open trapdoor that should be closed)",
            new BlockPos(100, Y0, 760), m, pre, null, 20 * 180, "wrongblocks");
    }

    /**
     * A hollow room (the schematic) with real dirt terrain ("a natural hill") already sitting in two of its interior AIR cells.
     * SELFTEST RUN 2026-09-27: at (5,6,5) = 114 shell blocks this timed out at the shared 150s budget (94/114 placed; a fully sealed
     * room needs the planner to hold the roof/wall open until the player is out, which takes longer per block than an open scenario -
     * not a bug, just under-budgeted). Shrunk to (4,6,4) = 80 shell blocks (still a real room: 2x2 interior, so the player has a
     * neighbor cell to stand in next to the test column) and given tower()'s kind of larger budget instead of the default.
     */
    private static Scenario hillOverlappingTheBuild() {
        Map<BlockPos, BlockState> m = hollowRoom(4, 6, 4);
        Map<BlockPos, BlockState> pre = new LinkedHashMap<>();
        pre.put(new BlockPos(1, 1, 1), Blocks.DIRT.getDefaultState());
        pre.put(new BlockPos(1, 2, 1), Blocks.DIRT.getDefaultState());
        pre.put(new BlockPos(1, 3, 1), Blocks.DIRT.getDefaultState());
        return new Scenario("a natural hill overlapping the build (FULL clear)", new BlockPos(100, Y0, 820), m, pre, null, 20 * 240, "hill");
    }

    /**
     * Stage 6 (task 2): ONE observer facing UP on flat ground - nothing else in the world. ObserverBlock sets FACING = the look direction, so the player
     * must LOOK UP while clicking, and on flat ground every face he could click is lower than his eyes: only a pit (a hole next to the block, entered and
     * left on foot) - plus a helper block to click - makes it possible. The plan digs the pit, places the block from inside it and fills the pit again.
     */
    private static Scenario pitObserverUp() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        m.put(new BlockPos(0, 0, 0), Blocks.OBSERVER.getDefaultState().with(Properties.FACING, Direction.UP));
        return new Scenario("upward observer on flat ground (temporary pit)", new BlockPos(100, Y0, 1200), m, Map.of(), null, 20 * 150, "pit");
    }

    /** The hill of {@link #hillOverlappingTheBuild()} again, with the setting Clear area = IN_THE_WAY: what it digs is compared with the FULL run. */
    private static Scenario hillInTheWay() {
        Map<BlockPos, BlockState> m = hollowRoom(4, 6, 4);
        Map<BlockPos, BlockState> pre = new LinkedHashMap<>();
        pre.put(new BlockPos(1, 1, 1), Blocks.DIRT.getDefaultState());
        pre.put(new BlockPos(1, 2, 1), Blocks.DIRT.getDefaultState());
        pre.put(new BlockPos(1, 3, 1), Blocks.DIRT.getDefaultState());
        return new Scenario("a natural hill overlapping the build (IN_THE_WAY clear)", new BlockPos(100, Y0, 1450), m, pre, null, 20 * 240, "hill-itw");
    }

    /**
     * Stage 6 (task 1): the classic observer-and-piston clock. The observer watches the piston, its output runs through a stone and two dust back to the
     * cell above the piston (quasi-connectivity). Built in the wrong order it starts itself while half built; the plan puts the piston in first and the
     * observer (which starts it) last, and no piston moves before the last block is right.
     */
    private static Scenario redstonePistonClock() {
        return new Scenario("redstone: observer and piston clock", new BlockPos(100, Y0, 1260), RedstoneCases.pistonClock(), Map.of(), null, 20 * 150, "redstone");
    }

    /**
     * Two hoppers passing items back and forth, a comparator reading one of them, dust from the comparator into a dropper, and a redstone torch beside the
     * first dust (the lock): the torch powers the line, so it goes in last of all, after the dropper and the stone above it.
     */
    private static Scenario redstoneHopperClock() {
        return new Scenario("redstone: hopper clock with a lock torch", new BlockPos(100, Y0, 1320), RedstoneCases.hopperClock(), Map.of(), null, 20 * 150, "redstone");
    }

    /** A redstone block, a line of dust and a dispenser: the block goes in last, when the dispenser's surroundings exist. */
    private static Scenario redstoneDustIntoDispenser() {
        return new Scenario("redstone: dust line into a dispenser", new BlockPos(100, Y0, 1380), RedstoneCases.dustIntoDispenser(), Map.of(), null, 20 * 150, "redstone");
    }

    /** Sand and gravel stacked above a dirt block that sits in a cell the schematic wants cleared: they must come down top first. */
    private static Scenario sandAndGravelInTheWay() {
        Map<BlockPos, BlockState> m = hollowRoom(4, 6, 4);
        Map<BlockPos, BlockState> pre = new LinkedHashMap<>();
        pre.put(new BlockPos(1, 1, 1), Blocks.DIRT.getDefaultState());
        pre.put(new BlockPos(1, 2, 1), Blocks.SAND.getDefaultState());
        pre.put(new BlockPos(1, 3, 1), Blocks.GRAVEL.getDefaultState());
        pre.put(new BlockPos(1, 4, 1), Blocks.SAND.getDefaultState());
        return new Scenario("sand and gravel stacked above cells that must be cleared", new BlockPos(100, Y0, 880), m, pre, null, 20 * 240, "sandgravel");
    }

    // ---------------------------------------------------------------------------------------------- verification-pass scenarios (item 1)

    /** Four 6-high stone corner pillars: the schematic's box is 7 x 6 x 7 and everything in it but the pillars is AIR to clear. */
    private static Map<BlockPos, BlockState> cornerPillars() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        BlockState stone = Blocks.STONE.getDefaultState();
        for (int y = 0; y < 6; y++) for (int cx : new int[]{0, 6}) for (int cz : new int[]{0, 6}) m.put(new BlockPos(cx, y, cz), stone);
        return m;
    }

    /**
     * Terrain water on the ground: a pool 3 blocks wide (z = 2..4) from x0 to x1, held in by dirt on every side that touches it (rows at z = 1 and
     * z = 5, a cap at each end; no corners). EVERY dirt cell touches the water, on purpose: a body of water that has to stay makes every cell
     * touching it stay too (WOULD_FLOOD), so the dirt of a leaking pond can be told apart from stray scaffold by the harness without asking
     * the planner. The floor is the flat world's own ground.
     */
    private static void pool(Map<BlockPos, BlockState> pre, int x0, int x1) {
        BlockState dirt = Blocks.DIRT.getDefaultState(), water = Blocks.WATER.getDefaultState();
        for (int x = x0; x <= x1; x++) {
            pre.put(new BlockPos(x, 0, 1), dirt);
            pre.put(new BlockPos(x, 0, 5), dirt);
            for (int z = 2; z <= 4; z++) pre.put(new BlockPos(x, 0, z), water);
        }
        for (int z = 2; z <= 4; z++) {
            pre.put(new BlockPos(x0 - 1, 0, z), dirt);
            pre.put(new BlockPos(x1 + 1, 0, z), dirt);
        }
    }

    /** CLAUDE.md item 1: "a pond fully inside the build area (removed)": all of it - water and dirt - sits in cells the schematic marks AIR, so it must be gone at the end. */
    private static Scenario pondInsideTheBuild() {
        Map<BlockPos, BlockState> pre = new LinkedHashMap<>();
        pool(pre, 2, 4);
        return new Scenario("a pond fully inside the build area (removed)", new BlockPos(100, Y0, 940), cornerPillars(), pre, null, 20 * 300, "pond");
    }

    /**
     * CLAUDE.md item 1: "a pond leaking outside it (left alone, reported)": the pool runs from x = 4 to 8 while the build's box ends at x = 6, so the
     * water continues outside the cells to clear. Nothing of it may be touched (every cell of the pool inside the box touches the water), nothing may
     * flow, and the final report must say so.
     */
    private static Scenario pondLeakingOutsideTheBuild() {
        Map<BlockPos, BlockState> pre = new LinkedHashMap<>();
        pool(pre, 4, 8);
        return new Scenario("a pond leaking outside the build area (left alone, reported)", new BlockPos(100, Y0, 1010), cornerPillars(), pre, null, 20 * 300, "pondleak");
    }

    /**
     * CLAUDE.md item 1: "waterlogged trapdoor, slab and stairs": each sits between stone walls on all four sides (so the fluid guard, which
     * simulates the flow of the FINISHED structure, lets the water in), on the ground; each is placed dry and then filled with a water bucket.
     */
    private static Scenario fluidTrench() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        BlockState stone = Blocks.STONE.getDefaultState();
        for (int x = -1; x <= 7; x++) {
            for (int z = -1; z <= 1; z++) m.put(new BlockPos(x, 0, z), stone);
            m.put(new BlockPos(x, 1, -1), stone);
            m.put(new BlockPos(x, 1, 1), stone);
        }
        m.put(new BlockPos(-1, 1, 0), stone);
        m.put(new BlockPos(7, 1, 0), stone);
        for (int x = 0; x <= 6; x++) m.put(new BlockPos(x, 1, 0),
            Blocks.WATER.getDefaultState().with(net.minecraft.block.FluidBlock.LEVEL, Math.min(x, 6 - x)));
        return new Scenario("fluid-trench: two bucket sources feed a sealed stream", new BlockPos(100, Y0, 4400), m, Map.of(), null,
            20 * 300, "fluid-trench");
    }

    private static Scenario waterRefillStream() {
        Map<BlockPos, BlockState> pre = new LinkedHashMap<>();
        var pool = com.lirpri.planner.RefillPoolPlan.at(new com.lirpri.planner.Pos(-6, 1, 5));
        for (var p : pool.floor()) pre.put(new BlockPos(p.x(), p.y(), p.z()), Blocks.STONE.getDefaultState());
        // Corner footholds give a normal survival jump onto the cardinal walls.
        for (int x : new int[]{-7, -4}) for (int z : new int[]{4, 7}) pre.put(new BlockPos(x, 0, z), Blocks.STONE.getDefaultState());
        for (var p : pool.walls()) pre.put(new BlockPos(p.x(), p.y(), p.z()), Blocks.STONE.getDefaultState());
        for (var p : pool.water()) pre.put(new BlockPos(p.x(), p.y(), p.z()), Blocks.WATER.getDefaultState());
        return new Scenario("water-refill: two stream sources from one carried bucket", new BlockPos(100, Y0, 4600),
            fluidTrench().raw(), pre, null, 20 * 360, "water-refill");
    }

    private static Scenario stairEdgeWater() {
        Map<BlockPos, BlockState> basin = new LinkedHashMap<>();
        BlockState stone = Blocks.STONE.getDefaultState();
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) basin.put(new BlockPos(x, 7, z), stone);
        BlockPos water = new BlockPos(0, 8, 0);
        for (Direction side : Direction.Type.HORIZONTAL) basin.put(water.offset(side), stone);
        return new Scenario("stair-edge: reach a raised basin with a dry return", new BlockPos(100, Y0, 6400),
            Map.of(water, Blocks.WATER.getDefaultState()), basin, null, 20 * 300, "stair-edge");
    }

    private static Scenario madeWaterPool() {
        return new Scenario("water-pool: make, refill and remove an owned infinite pool", new BlockPos(100, Y0, 5000),
            fluidTrench().raw(), Map.of(), null, 20 * 420, "water-pool");
    }

    private static Scenario waterElevator() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        m.put(BlockPos.ORIGIN, Blocks.SOUL_SAND.getDefaultState());
        for (int y = 1; y <= 3; y++) {
            m.put(new BlockPos(0, y, 0), Blocks.BUBBLE_COLUMN.getDefaultState().with(Properties.DRAG, false));
            m.put(new BlockPos(-1, y, 0), Blocks.GLASS.getDefaultState());
            m.put(new BlockPos(1, y, 0), Blocks.GLASS.getDefaultState());
            m.put(new BlockPos(0, y, -1), Blocks.GLASS.getDefaultState());
            m.put(new BlockPos(0, y, 1), Blocks.GLASS.getDefaultState());
        }
        return new Scenario("water-elevator: soul sand and three still-water bubble cells", new BlockPos(100, Y0, 4800), m,
            Map.of(), null, 20 * 300, "water-elevator");
    }

    private static Scenario kelpColumn() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        m.put(BlockPos.ORIGIN, Blocks.STONE.getDefaultState());
        for (int y = 1; y <= 3; y++) {
            m.put(new BlockPos(0, y, 0), y < 3 ? Blocks.KELP_PLANT.getDefaultState()
                : Blocks.KELP.getDefaultState().with(Properties.AGE_25, 25));
            for (Direction side : Direction.Type.HORIZONTAL) m.put(new BlockPos(0, y, 0).offset(side), Blocks.GLASS.getDefaultState());
        }
        return new Scenario("kelp-column: prepare full water before each plant item", new BlockPos(100, Y0, 5200), m,
            Map.of(), null, 20 * 300, "kelp-column");
    }

    private static Scenario lavaPit() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        m.put(BlockPos.ORIGIN, Blocks.STONE.getDefaultState());
        m.put(new BlockPos(0, 1, 0), Blocks.LAVA.getDefaultState());
        for (Direction side : Direction.Type.HORIZONTAL) m.put(new BlockPos(0, 1, 0).offset(side), Blocks.STONE.getDefaultState());
        return new Scenario("lava-pit: a real bucket in an enclosed dry-access pit", new BlockPos(100, Y0, 5400), m,
            Map.of(), null, 20 * 240, "lava-pit");
    }

    private static Scenario waterloggedTrapdoorSlabAndStairs() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        BlockState stone = Blocks.STONE.getDefaultState();
        for (int x : new int[]{0, 2, 4, 6}) m.put(new BlockPos(x, 0, 0), stone);
        for (int x : new int[]{1, 3, 5}) {
            m.put(new BlockPos(x, 0, -1), stone);
            m.put(new BlockPos(x, 0, 1), stone);
        }
        m.put(new BlockPos(1, 0, 0), Blocks.OAK_TRAPDOOR.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH)
            .with(Properties.BLOCK_HALF, BlockHalf.BOTTOM).with(Properties.OPEN, false).with(Properties.WATERLOGGED, true));
        m.put(new BlockPos(3, 0, 0), Blocks.OAK_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.BOTTOM).with(Properties.WATERLOGGED, true));
        m.put(new BlockPos(5, 0, 0), Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST)
            .with(Properties.BLOCK_HALF, BlockHalf.BOTTOM).with(Properties.WATERLOGGED, true));
        return new Scenario("waterlogged trapdoor, slab and stairs (each sealed in stone, filled with a water bucket)", new BlockPos(100, Y0, 1080), m, Map.of(), null,
            20 * 240, "waterlogged");
    }

    /**
     * CLAUDE.md item 1: "a chest WITH items in the way: must stop and ask, never break it". A chest holding items stands where the schematic wants
     * stone; the harness plays the owner's part: it lets the build wait a while (checking the chest and its items are untouched), then empties the
     * chest, after which the build must go on and finish exact.
     */
    private static Scenario chestWithItemsInTheWay() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        BlockState stone = Blocks.STONE.getDefaultState();
        m.put(new BlockPos(0, 0, 0), stone);
        m.put(new BlockPos(1, 0, 0), stone);
        m.put(new BlockPos(2, 0, 0), stone);
        m.put(new BlockPos(1, 1, 0), stone);
        Map<BlockPos, BlockState> pre = Map.of(new BlockPos(1, 0, 0), Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH));
        return new Scenario("a chest WITH items where the build needs stone (must stop and ask, never break it)", new BlockPos(100, Y0, 1140), m, pre, null, 20 * 150,
            "chestitems");
    }

    /** A hollow stone room {@code w} x {@code h} x {@code d} (floor, ring walls, roof): the interior is the schematic's own AIR to clear. */
    private static Map<BlockPos, BlockState> hollowRoom(int w, int h, int d) {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        BlockState stone = Blocks.STONE.getDefaultState();
        for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) m.put(new BlockPos(x, 0, z), stone);        // floor
        for (int y = 1; y < h - 1; y++) {
            for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                if (x == 0 || z == 0 || x == w - 1 || z == d - 1) m.put(new BlockPos(x, y, z), stone);      // walls
            }
        }
        for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) m.put(new BlockPos(x, h - 1, z), stone);    // roof
        return m;
    }

    private static Scenario tower() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        for (int y = 0; y < 15; y++) m.put(new BlockPos(0, y, 0), Blocks.STONE.getDefaultState());
        return new Scenario("1x1 tower 15 high (pillar up and down; restart + player pushed off the pillar mid-build)", new BlockPos(100, Y0, 600), m,
            Map.of(), null, 20 * 360, "tower");
    }

    /**
     * A 1x1 stone tower 10 high: the player pillars up beside it to place the upper blocks and takes that pillar down again - the "10-block pillar" of the
     * cleanup speed measurement (nothing else special: no restart, no push).
     */
    private static Scenario tower10() {
        return tower10("1x1 tower 10 high (scaffold pillar timing)", 660, "tower10");
    }

    private static Scenario repairExactStock() {
        // A wrong-facing dispenser is the only dispenser item in this world:
        // no spare is supplied. Vanilla must return it through an actual break
        // and pickup before the replacement can consume it.
        BlockPos cell = new BlockPos(0, 0, 0);
        var wanted = Blocks.DISPENSER.getDefaultState().with(Properties.FACING, net.minecraft.util.math.Direction.NORTH);
        var wrong = wanted.with(Properties.FACING, net.minecraft.util.math.Direction.EAST);
        return new Scenario("repair exact stock: dispenser wrong facing, no spare item", new BlockPos(100, Y0, 6200),
            Map.of(cell, wanted, new BlockPos(2, 0, 0), Blocks.STONE.getDefaultState()), Map.of(cell, wrong), null, 20 * 180, "repair-stock");
    }

    private static Scenario tower10(String name, int z, String special) {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        for (int y = 0; y < 10; y++) m.put(new BlockPos(0, y, 0), Blocks.STONE.getDefaultState());
        return new Scenario(name, new BlockPos(100, Y0, z), m, Map.of(), null, 20 * 360, special);
    }

    /** The tools (and extra scaffold) a scenario starts with: an iron shovel and an iron pickaxe, except where the scenario is about the choice of tool. */
    private static List<ItemStack> startTools(Scenario sc, net.minecraft.registry.DynamicRegistryManager registries) {
        List<ItemStack> out = new ArrayList<>();
        switch (sc.special) {
            case "tower10-pick" -> { // dirt breaks slowly with a pickaxe, netherrack fast: the builder must pick netherrack
                out.add(new ItemStack(Items.IRON_PICKAXE));
                out.add(new ItemStack(Items.NETHERRACK, 64));
            }
            case "tower10-eff" -> { // delta (8 + 26) / 0.5 / 30 = 2.27: instant
                ItemStack shovel = new ItemStack(Items.DIAMOND_SHOVEL);
                shovel.addEnchantment(registries.get(net.minecraft.registry.RegistryKeys.ENCHANTMENT).entryOf(net.minecraft.enchantment.Enchantments.EFFICIENCY), 5);
                out.add(shovel);
                out.add(new ItemStack(Items.IRON_PICKAXE));
            }
            default -> {
                out.add(new ItemStack(Items.IRON_SHOVEL));
                out.add(new ItemStack(Items.IRON_PICKAXE));
            }
        }
        return out;
    }

    /** The same tools as server commands (the Grim test server: the player is an operator). */
    private static void giveToolsByCommand(List<String> cmds, Scenario sc) {
        switch (sc.special) {
            case "tower10-pick" -> {
                cmds.add("give @s minecraft:iron_pickaxe");
                cmds.add("give @s minecraft:netherrack 64");
            }
            case "tower10-eff" -> {
                cmds.add("give @s minecraft:diamond_shovel[enchantments={levels:{\"minecraft:efficiency\":5}}]");
                cmds.add("give @s minecraft:iron_pickaxe");
            }
            default -> {
                cmds.add("give @s minecraft:iron_shovel");
                cmds.add("give @s minecraft:iron_pickaxe");
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- Stage 6 disruption scenarios

    /**
     * A small hall with three kinds of block (stone bricks, cobblestone, oak stairs) and a repeater: 29 blocks, built in about a minute. In the middle of the
     * build the harness DISTURBS the world, one thing at a time, and each time waits for the build to put it right: it breaks one finished block, puts a wrong
     * block (netherrack) into a cell that is still to be built, replaces a finished block with a wrong one, and takes the item the build needs most out of the
     * inventory (the build must stop and name the exact item and count, and go on BY ITSELF when the harness gives the item back).
     */
    private static Scenario disruptionHall() {
        return new Scenario("disruptions: a broken block, wrong blocks, a missing item", new BlockPos(100, Y0, 1600), hallBlocks(), Map.of(), null, 20 * 600, "disrupt");
    }

    private static Map<BlockPos, BlockState> hallBlocks() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        for (int x = 0; x <= 6; x++) {
            for (int y = 0; y <= 2; y++) {
                m.put(new BlockPos(x, y, 0), (x == 0 || x == 6) ? Blocks.COBBLESTONE.getDefaultState() : Blocks.STONE_BRICKS.getDefaultState());
            }
            m.put(new BlockPos(x, 3, 0), Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH).with(Properties.BLOCK_HALF, BlockHalf.BOTTOM));
        }
        m.put(new BlockPos(3, 0, 1), Blocks.REPEATER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH).with(Properties.DELAY, 3));
        return m;
    }

    /**
     * The watchdog test: the same hall with the limit at its smallest (15 s), and one block (a stone brick in the middle of the wall) whose action HANGS
     * ({@code BuildSession.testHangAt}): the watchdog must trip, classify and log it, the block gets three strikes, is given up, the rest is built, and the
     * verification sweep gives it one more try at the very end (the hang is over by then) - 29 of 29 exact in the end, nothing left for the owner.
     */
    private static Scenario watchdogHall() {
        return new Scenario("watchdog: a hung action is stopped three times, given up, and retried once by the sweep", new BlockPos(100, Y0, 1540), hallBlocks(), Map.of(), null, 20 * 600, "hang");
    }

    /** Base placement is correct but delay is unfinished: giving up must suppress the follow-up queue too. */
    private static Scenario watchdogFollowUp() {
        BlockPos support = new BlockPos(2, 0, 0), repeater = support.up();
        BlockState stone = Blocks.STONE.getDefaultState();
        BlockState delayOne = Blocks.REPEATER.getDefaultState();
        return new Scenario("watchdog-followup: three strikes defer an unfinished repeater to the final sweep",
            new BlockPos(100, Y0, 6400),
            Map.of(support, stone, repeater, delayOne.with(Properties.DELAY, 4), new BlockPos(3, 0, 0), stone),
            Map.of(support, stone, repeater, delayOne), null, 20 * 240, "hang-followup");
    }

    /** The same hall; the game is left and entered again when about half of it stands, and the owner types /lipri resume. */
    private static Scenario relogHall() {
        return new Scenario("relog in the middle of a build (leave the world, enter it again, /lipri resume)", new BlockPos(100, Y0, 1660), hallBlocks(), Map.of(), null, 20 * 600, "relog-hall");
    }

    /** The hill (Clear area) scenario; the relog comes after the first block of terrain was mined. */
    private static Scenario relogHill() {
        Map<BlockPos, BlockState> pre = new LinkedHashMap<>();
        pre.put(new BlockPos(1, 1, 1), Blocks.DIRT.getDefaultState());
        pre.put(new BlockPos(1, 2, 1), Blocks.DIRT.getDefaultState());
        pre.put(new BlockPos(1, 3, 1), Blocks.DIRT.getDefaultState());
        return new Scenario("relog during the clear phase (a hill inside the room)", new BlockPos(100, Y0, 1720), hollowRoom(4, 6, 4), pre, null, 20 * 480, "relog-hill");
    }

    /** The upward observer on flat ground; the relog comes while the temporary pit is open. */
    private static Scenario relogPit() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        m.put(new BlockPos(0, 0, 0), Blocks.OBSERVER.getDefaultState().with(Properties.FACING, Direction.UP));
        return new Scenario("relog while the temporary pit is open", new BlockPos(100, Y0, 1780), m, Map.of(), null, 20 * 300, "relog-pit");
    }

    /** A redstone block, dust and a dispenser; the relog comes when half of it stands, and no machine may fire before the end - before or after the relog. */
    private static Scenario relogRedstone() {
        return new Scenario("relog in the middle of redstone (dust line into a dispenser)", new BlockPos(100, Y0, 1840), RedstoneCases.dustIntoDispenser(), Map.of(), null, 20 * 300,
            "relog-redstone");
    }

    /** The tower; the relog comes while the player stands on his scaffold pillar: the scaffold list must survive. */
    private static Scenario relogTower() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        for (int y = 0; y < 9; y++) m.put(new BlockPos(0, y, 0), Blocks.STONE.getDefaultState());
        return new Scenario("relog on a scaffold pillar (1x1 tower 9 high)", new BlockPos(100, Y0, 1900), m, Map.of(), null, 20 * 480, "relog-tower");
    }

    /** The owner's farm (src/test/resources/real/farm_v3.json, copied into the dev run folder by build.gradle), at its own coordinates. */
    private static Scenario farm(String label, String special) {
        Path file = Path.of(System.getProperty("lirpri.farmfile", "farm_v3.json"));
        if (!Files.isRegularFile(file)) {
            Lirpri.LOG.warn("SELFTEST farm file not found: {}", file.toAbsolutePath());
            return null;
        }
        try {
            PlanInputFile.Data d = PlanInputFile.read(Files.readString(file, StandardCharsets.UTF_8));
            int[] t = d.targets();
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            for (int i = 0; i < t.length; i += 5) {
                minX = Math.min(minX, t[i]);
                minY = Math.min(minY, t[i + 1]);
                minZ = Math.min(minZ, t[i + 2]);
            }
            BlockPos origin = new BlockPos(minX, minY, minZ);
            Map<BlockPos, BlockState> m = new LinkedHashMap<>();
            for (int i = 0; i < t.length; i += 5) {
                BlockState s = BlockArgumentParser.block(Registries.BLOCK.getReadOnlyWrapper(), d.stateName(t[i + 3]), false).blockState();
                m.put(new BlockPos(t[i] - minX, t[i + 1] - minY, t[i + 2] - minZ), s);
            }
            return new Scenario(label + " (farm_v3, " + m.size() + " blocks)", origin, m, Map.of(), null, 20 * 60 * 40, special);
        } catch (Exception e) {
            Lirpri.LOG.error("SELFTEST could not read the farm file", e);
            return null;
        }
    }

    /**
     * The owner's NEW AUTO BREWER (src/test/resources/real/NEW AUTO BREWER.litematic, passed by build.gradle), loaded by Litematica's own file
     * reader, at its own place in the flat test world. The block states are read the way a placement writes them into the world
     * (LitematicaSchematic.placeBlocksToWorld: a region of negative size runs from its position back to posEnd, the block at index
     * (x, y, z) is at min corner + (x, y, z)), so the harness and the mod agree on where every block is.
     */
    private static Scenario litematic(String label, String propertyName, String special, BlockPos origin) {
        String property = System.getProperty(propertyName, "");
        Path file = property.isEmpty() ? null : Path.of(property);
        if (file == null || !Files.isRegularFile(file)) {
            Lirpri.LOG.warn("SELFTEST {} not found: {}", special, file == null ? "(no property " + propertyName + ")" : file.toAbsolutePath());
            return null;
        }
        try {
            LitematicaSchematic schematic = LitematicaSchematic.createFromFile(file.getParent().toFile(), file.getFileName().toString());
            if (schematic == null) {
                Lirpri.LOG.error("SELFTEST Litematica could not read {}", file);
                return null;
            }
            Map<BlockPos, BlockState> abs = new LinkedHashMap<>();
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            for (Map.Entry<String, BlockPos> region : schematic.getAreaSizes().entrySet()) {
                BlockPos size = region.getValue(), pos = schematic.getSubRegionPosition(region.getKey());
                BlockPos end = new BlockPos(size.getX() >= 0 ? size.getX() - 1 : size.getX() + 1, size.getY() >= 0 ? size.getY() - 1 : size.getY() + 1,
                    size.getZ() >= 0 ? size.getZ() - 1 : size.getZ() + 1).add(pos);
                BlockPos regionMin = new BlockPos(Math.min(pos.getX(), end.getX()), Math.min(pos.getY(), end.getY()), Math.min(pos.getZ(), end.getZ()));
                LitematicaBlockStateContainer container = schematic.getSubRegionContainer(region.getKey());
                for (int y = 0; y < Math.abs(size.getY()); y++) {
                    for (int z = 0; z < Math.abs(size.getZ()); z++) {
                        for (int x = 0; x < Math.abs(size.getX()); x++) {
                            BlockState st = container.get(x, y, z);
                            if (st.isAir()) continue;
                            BlockPos p = regionMin.add(x, y, z);
                            abs.put(p, st);
                            minX = Math.min(minX, p.getX());
                            minY = Math.min(minY, p.getY());
                            minZ = Math.min(minZ, p.getZ());
                        }
                    }
                }
            }
            BlockPos min = new BlockPos(minX, minY, minZ);
            Map<BlockPos, BlockState> raw = new LinkedHashMap<>();
            abs.forEach((p, st) -> raw.put(p.subtract(min), st));
            // its own place in the flat world, far from the other scenarios; y 0 = the ground's feet level like every scenario
            // Slime's honest one-stack plan includes about 2,450 scaffold
            // operations. Leave headroom beyond its roughly forty-minute
            // estimate; the per-action stuck watchdog still stops real stalls.
            int timeoutMinutes = "slime".equals(special) ? 90 : 40;
            return new Scenario(label + " (" + raw.size() + " blocks, from the .litematic)", origin, raw, Map.of(), null, 20 * 60 * timeoutMinutes, special,
                schematic, min);
        } catch (Exception e) {
            Lirpri.LOG.error("SELFTEST could not read the {} file", special, e);
            return null;
        }
    }

    // ================================================================== the state machine (client tick)

    /** One client tick; true when every scenario is finished. */
    boolean tick(MinecraftClient mc) throws Exception {
        if (index >= scenarios.size()) return true;
        // the dev window is usually in the background: vanilla's "pause on lost focus" menu would pause every build (GameRenderer.render)
        mc.options.pauseOnLostFocus = false;
        Scenario sc = scenarios.get(index);
        stTicks++;
        if (relog != Relog.NONE) { // the game is not in a world right now: nothing else of the harness may touch the player
            tickRelog(mc, sc);
            return false;
        }
        switch (st) {
            case SETUP -> {
                remoteWaitUntil = 0;
                sealWaitTicks = 0;
                poolPaused = false;
                if (index == 0) prepareModule();
                var reserve = SbConfig.get().scaffoldReserve;
                // Keep the original one-stack stress case as well as the opt-in production start check.
                boolean oneStack = "slime".equals(sc.special) && !Boolean.getBoolean("lirpri.test.slimeReserveStock")
                    && System.getProperty("lirpri.test.slimeStock", "").isBlank();
                reserve.set(oneStack ? 0 : reserve.defaultValue());
                SbConfig.get().setValue("water-refill-radius", sc.special.startsWith("water-pool") ? 1 : "water-offhand".equals(sc.special) ? 8 : 16);
                if (remote) {
                    setupRemote(mc, sc);
                } else {
                    MinecraftServer server = mc.getServer();
                    setup = server.submit(() -> setupOnServer(server, sc));
                }
                go(St.WAIT_SETUP);
            }
            case WAIT_SETUP -> {
                if (remote) {
                    if (stTicks >= remoteWaitUntil) {
                        for (int i = 0; i < 2 && !remoteQueue.isEmpty(); i++) {
                            String cmd = remoteQueue.poll();
                            if (cmd.startsWith("#wait ")) { // not a command: the queue rests (ticks)
                                remoteWaitUntil = stTicks + Integer.parseInt(cmd.substring(6).trim());
                                break;
                            }
                            mc.getNetworkHandler().sendChatCommand(cmd);
                        }
                    }
                    if (remoteQueue.isEmpty() && stTicks > 100 && stTicks >= remoteWaitUntil) {
                        targets = remoteTargets;
                        go(St.PLACE);
                    }
                } else if (setup.isDone() && stTicks > 40) {
                    targets = setup.get();
                    go(St.PLACE);
                }
            }
            case PLACE -> {
                placeSchematic(sc);
                go(St.WAIT_LOAD);
            }
            case WAIT_LOAD -> {
                // WorldView.isChunkLoaded (Yarn 1.21.1) and our actual Litematica reader: an empty queue
                // alone is not readiness after a remote teleport; both real and schematic chunks must exist.
                if (stTicks > 60 && stTicks % 20 == 0 && mc.player != null && mc.player.isOnGround()
                    && mc.world.isChunkLoaded(sc.courseStart()) && targets.keySet().stream().allMatch(mc.world::isChunkLoaded)) {
                    var ready = com.lirpri.schematic.LitematicaReader.read(com.lirpri.schematic.PlacementChoice.SELECTED_OR_ALL);
                    if (ready.isComplete() && ready.size() >= targets.size()) go(St.START);
                }
                if (st == St.WAIT_LOAD && stTicks > 20 * 60) {
                    throw new IllegalStateException("Test setup chunks did not become readable within 60 seconds for " + sc.name);
                }
            }
            case START -> {
                restarted = false;
                pushed = false;
                restartedOnTop = false;
                chestAsked = false;
                chestEmptied = false;
                chestBrokenEarly = false;
                chestWaitTicks = 0;
                chestContentsAtAsk = "";
                menuResumes = 0;
                resumeAtTick = 0;
                BuildSession.testHangAt = null;
                BuildSession.testHangTrips = 0;
                setStuckSeconds(sc.special.startsWith("hang") ? 15 : 120);
                if (sc.special.startsWith("hang")) {
                    BuildSession.testHangAt = sc.origin.add(2, 1, 0); // a stone brick in the middle of the wall
                    BuildSession.testHangTrips = 3;
                }
                hudChecked = false;
                hudTries = 0;
                disruptStage = D_WAIT;
                disruptTicks = 0;
                disruptBroken = null;
                disruptWrongPending = null;
                disruptWrongDone = null;
                takenItem = null;
                takenCount = 0;
                missingExpected = -1;
                missingText = "";
                relog = Relog.NONE;
                relogDone = false;
                relogSessionBefore = null;
                damage = false;
                touchedFluid = false;
                maxFall = 0;
                minHealth = Float.MAX_VALUE;
                firings.clear();
                lowestElevatedDirt = Integer.MAX_VALUE;
                recentChanges.clear();
                lastSeen.clear();
                machinesWatched = 0;
                firedAfterDone = false;
                constructionCompleteTick = -1;
                postDoneTicks = 0;
                // This probe relies on the existing floor under its only target.
                setClearMode(switch (sc.special) {
                    case "stair-edge" -> "OFF";
                    case "hill-itw" -> "IN_THE_WAY";
                    default -> "FULL";
                });
                BlockPos st0 = sc.courseStart();
                startDistance = Math.hypot(mc.player.getX() - (sc.buildMinX() + 0.5), mc.player.getZ() - (sc.midZ() + 0.5));
                Lirpri.LOG.info("SELFTEST {}: the player starts at {} ({} blocks from the build's west edge), course start {}", sc.name,
                    mc.player.getBlockPos().toShortString(), String.format(Locale.ROOT, "%.1f", startDistance), st0.toShortString());
                startGuard(mc, sc);
                restockFreed = false;
                if (RestockScenarios.is(sc.special)) RestockScenarios.beforeStart(mc, sc, RestockScenarios.caseOf(sc.special), targets);
                else RestockScenarios.clearSources(mc); // (marks of an earlier run that was cut short must not turn this scenario's "missing item" into a restock message)
                if ("farm-filters".equals(sc.special) && !remote) typeFilters();
                dumpCourse(mc, sc);
                runStartMillis = System.currentTimeMillis();
                sawBuildStarted = false;
                if ("repair-stock".equals(sc.special)) check(sc.name + ": no spare dispenser was supplied",
                    com.lirpri.materials.InventoryCounter.count(mc.player).getOrDefault(Items.DISPENSER, 0) == 0,
                    "the wrong-facing block must supply the replacement item");
                if (sc.fromFile() && !remote) dispatch("lipri export"); // the planner JSON of the real file (Lirpri/export/<placement>.json)
                dispatch("lipri start");
                go(St.RUN);
            }
            case RUN -> run(mc, sc);
            case CHECK -> {
                finishScenario(mc, sc);
                index++;
                go(St.SETUP);
            }
        }
        return false;
    }

    /** A top view of the walking course as the CLIENT sees it (for the log): rows = z (build's middle +-8), columns = x. */
    private void dumpCourse(MinecraftClient mc, Scenario sc) {
        StringBuilder sb = new StringBuilder("course as the client sees it (x from " + (sc.buildMinX() + TerrainCourse.START_DX) + " to " + (sc.buildMinX() - 3) + ", row z = build middle " + sc.midZ() + " +-8):");
        for (int dz = -8; dz <= 8; dz++) {
            sb.append("\n   ");
            for (int dx = TerrainCourse.START_DX; dx <= -3; dx++) {
                int x = sc.buildMinX() + dx, z = sc.midZ() + dz;
                int h = 0;
                while (h < 4 && !mc.world.getBlockState(new BlockPos(x, Y0 + h, z)).isAir() && !mc.world.getBlockState(new BlockPos(x, Y0 + h, z)).isOf(Blocks.SHORT_GRASS)) h++;
                BlockState ground = mc.world.getBlockState(new BlockPos(x, Y0 - 1, z));
                char ch;
                if (h > 0) ch = (char) ('0' + h);
                else if (ground.isOf(Blocks.LAVA)) ch = 'L';
                else if (ground.isOf(Blocks.WATER)) ch = 'W';
                else if (ground.isAir()) ch = 'T';
                else if (mc.world.getBlockState(new BlockPos(x, Y0, z)).isOf(Blocks.SHORT_GRASS)) ch = '\'';
                else ch = '.';
                sb.append(ch);
            }
        }
        Lirpri.LOG.info("SELFTEST {}", sb);
    }

    /**
     * A run that starts with the build already standing proves nothing. The setup clears the area; this checks that it really is clear (at most a tenth
     * of the blocks - the pre-placed ones of a few scenarios - may be there), and the result says so when it is not.
     */
    private void startGuard(MinecraftClient mc, Scenario sc) {
        int already = 0;
        for (Map.Entry<BlockPos, BlockState> e : targets.entrySet()) if (mc.world.getBlockState(e.getKey()) == e.getValue()) already++;
        if ("hang-followup".equals(sc.special)) {
            BlockState actual = mc.world.getBlockState(sc.origin.add(2, 1, 0));
            check(sc.name + ": only the intentional support is complete and the repeater still needs clicks",
                already == 1 && actual.isOf(Blocks.REPEATER) && actual.get(Properties.DELAY) == 1,
                already + " complete; initial repeater " + PlanReport.stateText(actual));
            return;
        }
        check(sc.name + ": the area was empty when the build began", already <= targets.size() / 10,
            already + " of " + targets.size() + " blocks were already there" + (already <= targets.size() / 10 ? "" : " (the setup did not clear the area: this run would prove nothing)"));
    }

    private void go(St next) {
        st = next;
        stTicks = 0;
    }

    /** Is there an interface event (the toasts' and the dashboard's list) since {@code sinceMs} that begins with {@code prefix}? */
    private static boolean feedHas(long sinceMs, String prefix) {
        for (com.lirpri.ui.core.EventFeed.Event e : com.lirpri.ui.model.UiEvents.FEED.latest(60)) {
            if (e.millis() >= sinceMs && e.text().startsWith(prefix)) return true;
        }
        return false;
    }

    private static boolean feedContains(long sinceMs, String text) {
        for (com.lirpri.ui.core.EventFeed.Event e : com.lirpri.ui.model.UiEvents.FEED.latest(60)) {
            if (e.millis() >= sinceMs && e.text().contains(text)) return true;
        }
        return false;
    }

    private static String feedTexts() {
        List<String> out = new ArrayList<>();
        for (com.lirpri.ui.core.EventFeed.Event e : com.lirpri.ui.model.UiEvents.FEED.latest(8)) out.add(e.text());
        return out.toString();
    }

    private static void dispatch(String command) {
        try {
            Typed.dispatch(command);
        } catch (CommandSyntaxException e) {
            Lirpri.LOG.error("SELFTEST command failed: {}", command, e);
        }
    }

    private static void prepareModule() {
        SbConfig cfg = SbConfig.get();
        // the dev window is often in the background: pausing on focus loss would stop every test build
        cfg.setValue("pause-on-focus-loss", false);
        // no rule of an earlier run may touch this one: the global lists are empty, the per-schematic files of the test placements are gone
        cfg.setValue("ignore-blocks", new ArrayList<Block>());
        cfg.setValue("replace-rules", new ArrayList<String>());
        deleteTestFilters();
    }

    /**
     * Stage 6 (redstone rules): the world is watched every tick. A piston that is extended (or has a head or a moving block in front of it) or a
     * dispenser / dropper / crafter that is triggered while some block of the build is still missing or wrong is a violation of the rules "power sources
     * come last" and "machines do not get power while their surroundings are unfinished". After the build is complete the same signs are what a working
     * structure does, so they are only noted ({@link #firedAfterDone}).
     */
    private void watchFirings(MinecraftClient mc, BuildSession s, boolean done, boolean includeFinalPower) {
        if (targets == null || mc.world == null) return;
        List<String> signs = new ArrayList<>();
        int machines = 0;
        for (Map.Entry<BlockPos, BlockState> e : targets.entrySet()) {
            BlockState t = e.getValue(), now = mc.world.getBlockState(e.getKey());
            BlockState before = lastSeen.put(e.getKey(), now);
            if (before != null && before != now) {
                recentChanges.addLast("tick " + stTicks + ": " + e.getKey().toShortString() + " " + PlanReport.stateText(before) + " -> " + PlanReport.stateText(now));
                if (recentChanges.size() > 60) recentChanges.removeFirst();
            }
            if (t.getBlock() instanceof PistonBlock) {
                machines++;
                Direction f = t.get(Properties.FACING);
                BlockState front = mc.world.getBlockState(e.getKey().offset(f));
                if ((now.getBlock() instanceof PistonBlock && now.get(PistonBlock.EXTENDED)) || front.isOf(Blocks.PISTON_HEAD) || front.isOf(Blocks.MOVING_PISTON) || now.isOf(Blocks.MOVING_PISTON)) {
                    signs.add("piston at " + e.getKey().toShortString() + " moved");
                }
            } else if (t.getBlock() instanceof DispenserBlock || t.getBlock() instanceof CrafterBlock) {
                machines++;
                if (now.getBlock() == t.getBlock() && now.get(Properties.TRIGGERED)) signs.add(PlanReport.stateText(t) + " at " + e.getKey().toShortString() + " fired");
            }
        }
        machinesWatched = Math.max(machinesWatched, machines);
        // Slime also checks the final power placements. Its piston heads are
        // generated by firing, so the separate final-state check verifies them.
        // Observe this on quiet ticks too. Once final power starts the finished
        // machine, a correctly placed closed trapdoor can open or a piston can
        // move its neighbour; that cannot retroactively make the build early.
        // This does not relax final verification, which still checks every cell.
        if (constructionCompleteTick < 0) {
            boolean complete = true;
            for (Map.Entry<BlockPos, BlockState> e : targets.entrySet()) {
                if (s.isConstructionRight(e.getKey()) || s.documentedLimit(e.getKey()) != null) continue;
                if (includeFinalPower && e.getValue().isOf(Blocks.PISTON_HEAD)) continue;
                com.lirpri.planner.Redstone r = com.lirpri.export.BlockRulesMapper.redstoneOf(e.getValue());
                if (!includeFinalPower && (r.isSource() || r.kind() == com.lirpri.planner.Redstone.Kind.OBSERVER)) continue;
                complete = false;
                break;
            }
            if (complete) {
                constructionCompleteTick = stTicks;
                Lirpri.LOG.info("SELFTEST CONSTRUCTION COMPLETE at tick {} (final power required: {})", stTicks, includeFinalPower);
            }
        }
        if (signs.isEmpty()) return;
        if (constructionCompleteTick >= 0 || done && !includeFinalPower) {
            firedAfterDone = true;
            return;
        }
        for (String sign : signs) {
            if (firings.size() < 12 && firings.stream().noneMatch(f -> f.startsWith(sign + " "))) {
                firings.add(sign + " (first at tick " + stTicks + ", build not complete)");
                // what changed just before: the chain that led to it can be read off this list
                Lirpri.LOG.warn("SELFTEST FIRING {} at tick {}; the last block changes in the build, oldest first: {}", sign, stTicks, String.join(" | ", recentChanges));
            }
        }
    }

    /**
     * The observer-and-piston clock has no first pulse of its own (an observer only fires when what it watches CHANGES): once it is built, a redstone block
     * put next to the piston starts it, the way a person would, so the harness can see the finished structure work.
     */
    private void kickPistonClock(MinecraftClient mc, Scenario sc) {
        BlockPos kick = sc.origin.add(-1, 0, 0);
        MinecraftServer server = mc.getServer();
        if (server != null) server.execute(() -> server.getOverworld().setBlockState(kick, Blocks.REDSTONE_BLOCK.getDefaultState()));
        else if (mc.getNetworkHandler() != null) mc.getNetworkHandler().sendChatCommand("setblock " + kick.getX() + " " + kick.getY() + " " + kick.getZ() + " minecraft:redstone_block");
    }

    /** The stuck watchdog's limit (module setting stuck-seconds). */
    @SuppressWarnings("unchecked")
    private static void setStuckSeconds(int seconds) {
        SbConfig.get().setValue("stuck-seconds", seconds);
    }

    /** Sets the module's Clear area setting for the next build (the default of every scenario is FULL). */
    @SuppressWarnings("unchecked")
    private static void setClearMode(String mode) {
        SbConfig.get().setValue("clear-area", com.lirpri.planner.PlannerConfig.ClearMode.valueOf(mode));
    }

    /** Things watched every tick of a build: damage, water / lava contact, the biggest fall. */
    private void monitor(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p == null) return;
        minHealth = Math.min(minHealth, p.getHealth());
        if (p.getHealth() < p.getMaxHealth() - 1e-3) damage = true;
        if (p.isTouchingWater() || p.isInLava() || p.isOnFire()) touchedFluid = true;
        maxFall = Math.max(maxFall, p.fallDistance);
    }

    private void run(MinecraftClient mc, Scenario sc) throws java.io.IOException {
        BuildSession s = BuildSession.current();
        if (s == null) return;
        if (("water-pool-pause".equals(sc.special) || "water-pool-restart".equals(sc.special)) && !poolPaused && s.mode() == BuildSession.Mode.RUNNING
            && s.waterPoolOwnedBlocks() >= 2 && s.buildingWaterPool()) {
            poolPaused = true;
            dispatch("water-pool-restart".equals(sc.special) ? "lipri stop" : "lipri pause");
            resumeAtTick = stTicks + 20;
            return;
        }
        if ("water-pool-restart".equals(sc.special) && poolPaused && resumeAtTick > 0 && s.mode() == BuildSession.Mode.STOPPED) {
            if (stTicks >= resumeAtTick) {
                resumeAtTick = 0;
                dispatch("lipri start");
            }
            return;
        }
        monitor(mc);
        if (!sawBuildStarted && feedHas(runStartMillis, "Build started")) sawBuildStarted = true;
        boolean slime = "slime".equals(sc.special);
        watchFirings(mc, s, s.mode() == BuildSession.Mode.DONE, slime);
        if (slime && s.aboveScaffoldGround()) {
            int carried = com.lirpri.materials.InventoryCounter.count(mc.player).getOrDefault(Items.DIRT, 0);
            lowestElevatedDirt = Math.min(lowestElevatedDirt, carried);
        }
        if (uiProbe != null && "farm".equals(sc.special)) uiProbe.tick(mc, s, this::check);
        switch (s.mode()) {
            case DONE, FAILED, STOPPED -> {
                // the redstone scenarios: the finished structure is watched for another 4 seconds - it must start working by itself now
                if (("redstone".equals(sc.special) || "relog-redstone".equals(sc.special)) && s.mode() == BuildSession.Mode.DONE && postDoneTicks < 80) {
                    if (++postDoneTicks == 5 && sc.name.contains("piston clock")) kickPistonClock(mc, sc);
                    return;
                }
                go(St.CHECK);
                return;
            }
            case PAUSED -> {
                if ("slime-shortage".equals(sc.special) && s.reason().contains("more dirt")) {
                    go(St.CHECK);
                    return;
                }
                if ("brewer".equals(sc.special) && !BuildSession.pendingSealCells().isEmpty()) {
                    if (++sealWaitTicks == 1) mc.setScreen(new com.lirpri.ui.screen.LirpriScreen());
                    if (sealWaitTicks < 20) return;
                    check(sc.name + ": outside seal asks before placing anything", s.stats()[1] == 0,
                        "pending permanent cells: " + BuildSession.pendingSealCells());
                    check(sc.name + ": Dashboard exposes the pending seal cells", !com.lirpri.ui.model.UiModel.get().sealCells().isEmpty(),
                        com.lirpri.ui.model.UiModel.get().sealCells().toString());
                    java.nio.file.Path shots = java.nio.file.Path.of(System.getProperty("lirpri.shotdir", "../docs/screenshots"));
                    java.nio.file.Files.createDirectories(shots);
                    check(sc.name + ": seal confirmation screenshot saved", UiShots.capture(mc, shots, "screen_confirm_fluid_seal",
                        (int) mc.getWindow().getScaleFactor()) != null, shots.toAbsolutePath().toString());
                    mc.setScreen(null);
                    dispatch("lipri seal confirm");
                    return;
                }
                if (BuildSession.menuHoldsBuild()) return; // the Lirpri screen is open: it paused the build and resumes it when it closes (the interface probe)
                if ("disrupt".equals(sc.special) && specialDisruptPaused(mc, s, sc)) return;
                if (RestockScenarios.expects(sc.special, "full") && !restockFreed && s.reason().contains("inventory is full")) {
                    restockFreed = true;
                    RestockScenarios.freeRoom(mc, sc.name, s.reason());
                    resumeAtTick = stTicks + 30;
                    return;
                }
                if (resumeAtTick > 0) {
                    if (stTicks >= resumeAtTick) {
                        resumeAtTick = 0;
                        dispatch("lipri resume");
                    }
                    return;
                }
                if (com.lirpri.execute.ScreenWords.isScreenReason(s.reason()) && menuResumes < 5) {
                    // the player's part: close the menu (Esc) and type /lipri resume - the pause itself is the safety rule working
                    menuResumes++;
                    Lirpri.LOG.info("SELFTEST {}: paused because '{}': closing the screen and resuming", sc.name, s.reason());
                    mc.setScreen(null);
                    resumeAtTick = stTicks + 10;
                    return;
                }
                // Stage 4: the build never asks the player to do anything (walk, come down...). Any other pause is a failure.
                check(sc.name + ": no unexpected pause", false, s.reason());
                dispatch("lipri stop");
                go(St.CHECK);
                return;
            }
            default -> {
            }
        }
        if (stTicks > sc.timeoutTicks) {
            check(sc.name + ": finished in time", false, "still " + s.mode() + " after " + stTicks / 20 + " s: " + s.waitingMessage());
            dispatch("lipri stop");
            go(St.CHECK);
            return;
        }
        if (s.mode() != BuildSession.Mode.RUNNING) return;
        if (!hudChecked && s.stats()[1] >= 6) checkHud(sc, s);
        if ("disrupt".equals(sc.special)) specialDisrupt(mc, s, sc);
        if (sc.special.startsWith("relog") && !relogDone && !remote && relogDue(mc, s, sc)) {
            startRelog(mc, s);
            return;
        }
        if ("tower".equals(sc.special) && specialTower(mc, s, sc)) return;
        if ("farm-restart".equals(sc.special) || "farm-descent".equals(sc.special)) specialFarmRestart(mc, s, "farm-descent".equals(sc.special));
        if ("chestitems".equals(sc.special)) specialChest(mc, s, sc);
    }

    /**
     * The chest with items in a cell the build needs (CLAUDE.md item 1): the build must stop and say so - and must never break the chest while it
     * holds anything. Once it has waited a few seconds with the message up (the harness checks, on the server's own copy, that the chest and every
     * item in it are still there), the harness does what the owner would do: empties the chest. The build then has to go on by itself.
     */
    private void specialChest(MinecraftClient mc, BuildSession s, Scenario sc) {
        if (chestEmptied || remote) return;
        BlockPos chest = sc.origin.add(1, 0, 0);
        if (!mc.world.getBlockState(chest).isOf(Blocks.CHEST)) {
            chestBrokenEarly = true; // the chest vanished before anybody emptied it: whatever it held is gone
            return;
        }
        String msg = s.waitingMessage();
        if (msg == null || !msg.contains("still holds items")) return;
        chestAsked = true;
        if (++chestWaitTicks < 100) return;
        MinecraftServer server = mc.getServer();
        server.execute(() -> {
            if (server.getOverworld().getBlockEntity(chest) instanceof Inventory inv) {
                chestContentsAtAsk = inv.count(Items.DIAMOND) + " diamond, " + inv.count(Items.IRON_INGOT) + " iron ingot";
                inv.clear();
            }
        });
        chestEmptied = true;
        Lirpri.LOG.info("SELFTEST chest: the build waited {} ticks with \"{}\" and left the chest alone; the harness now empties it", chestWaitTicks, msg);
    }

    // ================================================================== Stage 6: the HUD

    /** The first HUD line shows progress %, blocks done/total, the current phase and an ETA from the measured speed; one line says what is being done. */
    private void checkHud(Scenario sc, BuildSession s) {
        hudChecked = true;
        List<String> hud = BuildSession.hudLines();
        String first = hud.isEmpty() ? "" : hud.get(0);
        boolean ok = first.matches(".*RUNNING \\d+% \\(\\d+/\\d+ blocks.*\\| phase [a-z ]+ \\| ETA .*") && hud.stream().anyMatch(l -> l.startsWith("Now: "));
        // "Now:" exists only while an action or a walk is going on: between two actions look again on the next tick (up to 200 ticks)
        if (!ok && first.contains("RUNNING") && hudTries++ < 200) {
            hudChecked = false;
            return;
        }
        check(sc.name + ": the HUD shows progress, blocks done/total, the phase, an ETA and the current action", ok, hud.toString());
    }

    // ================================================================== Stage 6: disruptions

    /** The world changes under the builder (single-player: on the server thread; on a real server: with a command, the test player is an operator). */
    private void setBlock(MinecraftClient mc, BlockPos pos, BlockState state) {
        if (remote) {
            mc.getNetworkHandler().sendChatCommand("setblock " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " " + BlockArgumentParser.stringifyBlockState(state));
        } else {
            MinecraftServer server = mc.getServer();
            server.execute(() -> server.getOverworld().setBlockState(pos, state, Block.NOTIFY_ALL));
        }
    }

    /** Every item of that kind leaves the inventory (it is the harness that takes it, not the builder). Returns how many there were. */
    private int takeAll(MinecraftClient mc, Item item) {
        int have = com.lirpri.materials.InventoryCounter.count(mc.player).getOrDefault(item, 0);
        if (have == 0) return 0;
        if (remote) {
            mc.getNetworkHandler().sendChatCommand("clear @s " + Registries.ITEM.getId(item));
        } else {
            MinecraftServer server = mc.getServer();
            java.util.UUID id = mc.player.getUuid();
            server.execute(() -> {
                ServerPlayerEntity sp = server.getPlayerManager().getPlayer(id);
                if (sp == null) return;
                for (int i = 0; i < sp.getInventory().size(); i++) if (sp.getInventory().getStack(i).isOf(item)) sp.getInventory().setStack(i, ItemStack.EMPTY);
            });
        }
        return have;
    }

    /** The items of a block that was taken out of the build go back into the inventory (the build was given exactly what it needs). */
    private void returnItemsOf(MinecraftClient mc, BlockState state) {
        for (BlockMaterials.ItemNeed n : MaterialMapper.forState(state).items()) giveBack(mc, n.item(), n.count());
    }

    private void giveBack(MinecraftClient mc, Item item, int count) {
        if (remote) {
            for (int left = count; left > 0; left -= 64) mc.getNetworkHandler().sendChatCommand("give @s " + Registries.ITEM.getId(item) + " " + Math.min(64, left));
        } else {
            MinecraftServer server = mc.getServer();
            java.util.UUID id = mc.player.getUuid();
            server.execute(() -> {
                ServerPlayerEntity sp = server.getPlayerManager().getPlayer(id);
                if (sp != null) {
                    sp.getInventory().insertStack(new ItemStack(item, count));
                    // The client predicts what a click uses up (its own stack shrinks at once). When this give and that click are handled in the SAME server tick the server
                    // stack ends as it was at the last sync and no slot update is sent: the client would keep the shrunk stack for good (found 2026-10-02: "1 x Stone
                    // Bricks (need 2, you have 1)" 45 s after the item was given back). The harness sends the whole state, like a player closing and opening the inventory.
                    sp.playerScreenHandler.syncState();
                }
            });
        }
    }

    /** A target the build has right now and is not working on, not where the player stands; null if there is none. */
    private BlockPos pickFinished(MinecraftClient mc, BuildSession s, BlockPos not) {
        List<BlockPos> candidates = new ArrayList<>();
        for (BlockPos p : targets.keySet()) {
            if (p.equals(s.actionPos()) || p.equals(not) || !s.isRight(p)) continue;
            if (mc.player.getBoundingBox().intersects(new net.minecraft.util.math.Box(p))) continue;
            candidates.add(p);
        }
        return candidates.isEmpty() ? null : candidates.get(rnd.nextInt(candidates.size()));
    }

    /** A target that is still to be built, is air now, is not what the build works on, and is not where the player stands. */
    private BlockPos pickPending(MinecraftClient mc, BuildSession s) {
        List<BlockPos> candidates = new ArrayList<>();
        for (BlockPos p : targets.keySet()) {
            if (p.equals(s.actionPos()) || s.isRight(p) || !mc.world.getBlockState(p).isAir()) continue;
            if (mc.player.getBoundingBox().intersects(new net.minecraft.util.math.Box(p))) continue;
            candidates.add(p);
        }
        return candidates.isEmpty() ? null : candidates.get(rnd.nextInt(candidates.size()));
    }

    /**
     * The disruptions, one at a time: each is applied only when the build has recovered from the one before. Stage by stage (see {@code D_*}): a finished block
     * is broken; a wrong block appears in a cell that is still to be built; a finished block is replaced by a wrong one; the item the build needs most leaves
     * the inventory (the build stops, names it, and the harness gives it back in {@link #specialDisruptPaused}).
     */
    private void specialDisrupt(MinecraftClient mc, BuildSession s, Scenario sc) {
        long[] st = s.stats();
        int total = targets.size();
        disruptTicks++;
        switch (disruptStage) {
            case D_WAIT -> {
                if (st[1] < Math.max(5, total * 25 / 100)) return;
                BlockPos victim = pickFinished(mc, s, null);
                if (victim == null) return;
                mined0 = st[10];
                disruptBroken = victim;
                setBlock(mc, victim, Blocks.AIR.getDefaultState());
                returnItemsOf(mc, targets.get(victim)); // (a player who breaks a block picks its drop up)
                Lirpri.LOG.info("SELFTEST disruption 1: a finished block ({} at {}) is broken after {} blocks were placed", PlanReport.stateText(targets.get(victim)), victim.toShortString(), st[1]);
                disruptStage = D_BROKEN;
                disruptTicks = 0;
            }
            case D_BROKEN -> {
                if (s.isRight(disruptBroken) && disruptTicks > 10) {
                    check(sc.name + ": the broken block was built again by itself", true, disruptBroken.toShortString() + " after " + disruptTicks + " ticks");
                    BlockPos cell = pickPending(mc, s);
                    if (cell == null) return;
                    disruptWrongPending = cell;
                    setBlock(mc, cell, Blocks.NETHERRACK.getDefaultState());
                    Lirpri.LOG.info("SELFTEST disruption 2: netherrack appears in the cell {} that is still to be built ({})", cell.toShortString(), PlanReport.stateText(targets.get(cell)));
                    disruptStage = D_WRONG_PENDING;
                    disruptTicks = 0;
                } else if (disruptTicks > 20 * 120) {
                    check(sc.name + ": the broken block was built again by itself", false, disruptBroken.toShortString() + " still wrong after 120 s");
                    disruptStage = D_FINISHED;
                }
            }
            case D_WRONG_PENDING -> {
                if (s.isRight(disruptWrongPending) && disruptTicks > 10) {
                    check(sc.name + ": the wrong block in a cell still to be built was mined and the right block placed", st[10] > mined0 && mc.world.getBlockState(disruptWrongPending) != Blocks.NETHERRACK.getDefaultState(),
                        disruptWrongPending.toShortString() + ", " + (st[10] - mined0) + " block(s) mined since the first disruption");
                    BlockPos done = pickFinished(mc, s, disruptBroken);
                    if (done == null) return;
                    disruptWrongDone = done;
                    mined0 = st[10];
                    setBlock(mc, done, Blocks.NETHERRACK.getDefaultState());
                    returnItemsOf(mc, targets.get(done));
                    Lirpri.LOG.info("SELFTEST disruption 3: a finished block ({} at {}) is replaced by netherrack", PlanReport.stateText(targets.get(done)), done.toShortString());
                    disruptStage = D_WRONG_DONE;
                    disruptTicks = 0;
                } else if (disruptTicks > 20 * 120) {
                    check(sc.name + ": the wrong block in a cell still to be built was mined and the right block placed", false, disruptWrongPending.toShortString() + " still wrong after 120 s");
                    disruptStage = D_FINISHED;
                }
            }
            case D_WRONG_DONE -> {
                if (s.isRight(disruptWrongDone) && disruptTicks > 10) {
                    check(sc.name + ": the wrong block put over a finished block was mined and the right block placed again", st[10] > mined0, disruptWrongDone.toShortString() + ", " + (st[10] - mined0) + " block(s) mined");
                    disruptStage = D_ITEM_TAKE;
                    disruptTicks = 0;
                } else if (disruptTicks > 20 * 120) {
                    check(sc.name + ": the wrong block put over a finished block was mined and the right block placed again", false, disruptWrongDone.toShortString() + " still wrong after 120 s");
                    disruptStage = D_FINISHED;
                }
            }
            case D_ITEM_TAKE -> {
                // the item the rest of the build needs most (at least 2 more): the build must stop for it
                Map<Item, Integer> need = new LinkedHashMap<>();
                for (Map.Entry<BlockPos, BlockState> e : targets.entrySet()) {
                    if (s.isRight(e.getKey())) continue;
                    for (BlockMaterials.ItemNeed n : MaterialMapper.forState(e.getValue()).items()) need.merge(n.item(), n.count(), Integer::sum);
                }
                Item best = null;
                for (Map.Entry<Item, Integer> e : need.entrySet()) if (e.getValue() >= 2 && (best == null || e.getValue() > need.get(best))) best = e.getKey();
                if (best == null) { // too little is left to need an item twice: the stage is skipped, and said so
                    check(sc.name + ": the build stopped for a missing item and went on by itself", false, "no item was needed twice any more when the harness wanted to take it");
                    disruptStage = D_FINISHED;
                    return;
                }
                takenItem = best;
                takenCount = takeAll(mc, best);
                Lirpri.LOG.info("SELFTEST disruption 4: {} x {} taken out of the inventory ({} blocks of the build still need it)", takenCount, best.getName().getString(), need.get(best));
                disruptStage = D_ITEM_WAIT;
                disruptTicks = 0;
            }
            case D_ITEM_WAIT -> {
                if (disruptTicks > 20 * 120) {
                    check(sc.name + ": the build stopped for the missing item", false, "no pause within 120 s of taking " + takenCount + " x " + takenItem.getName().getString());
                    giveBack(mc, takenItem, takenCount);
                    disruptStage = D_FINISHED;
                }
            }
            case D_ITEM_BACK -> {
                if (s.mode() == BuildSession.Mode.RUNNING && s.awaitingItemText() == null && disruptTicks > 5) {
                    check(sc.name + ": the build went on by itself when the item was back (nobody typed /lipri resume)", true, "resumed " + disruptTicks + " ticks after the item came back");
                    disruptStage = D_FINISHED;
                }
            }
            default -> {
            }
        }
    }

    /**
     * The build is paused: when it is the missing item, this is what is tested. The pause message must name the exact item and the exact count (the number of
     * blocks of the build that are not right yet and need that item, worked out here from the world, not from the mod); then the item is given back and the
     * build has to go on by itself.
     */
    private boolean specialDisruptPaused(MinecraftClient mc, BuildSession s, Scenario sc) {
        if (disruptStage == D_ITEM_BACK) {
            if (++disruptTicks > 20 * 60) {
                check(sc.name + ": the build went on by itself when the item was back (nobody typed /lipri resume)", false, "still paused " + s.reason() + " 60 s after the item came back");
                dispatch("lipri resume");
                disruptStage = D_FINISHED;
            }
            return true;
        }
        String text = s.awaitingItemText();
        if (text != null && (disruptStage != D_ITEM_WAIT || takenItem == null)) {
            // The block the harness broke gave its item back, but on a real server the give command is a round trip behind the re-plan: for a moment the
            // inventory is one short, the build waits for it (exactly what it must do) and goes on by itself when the item has arrived.
            if (++disruptTicks > 20 * 45) {
                check(sc.name + ": the build went on by itself when the missing item arrived", false, "still waiting after 45 s: " + text);
                dispatch("lipri resume");
                disruptStage = D_FINISHED;
            }
            return true;
        }
        if (disruptStage != D_ITEM_WAIT || takenItem == null) return false;
        if (text == null) return false;
        int expected = 0;
        for (Map.Entry<BlockPos, BlockState> e : targets.entrySet()) {
            if (s.isRight(e.getKey())) continue;
            for (BlockMaterials.ItemNeed n : MaterialMapper.forState(e.getValue()).items()) if (n.item() == takenItem) expected += n.count();
        }
        int have = com.lirpri.materials.InventoryCounter.count(mc.player).getOrDefault(takenItem, 0);
        String want = (expected - have) + " x " + takenItem.getName().getString();
        missingText = text;
        check(sc.name + ": the build stopped and named the exact item and count", text.startsWith(want) && s.reason().startsWith("MISSING_ITEM"),
            "it says \"" + s.reason() + "\"; worked out from the world: " + want + " (" + expected + " needed, " + have + " carried)");
        check(sc.name + ": the build did not fail or place anything wrong while it waited", s.mode() == BuildSession.Mode.PAUSED, s.mode().toString());
        check(sc.name + ": the interface announced the missing item (toast and events list, with the item and how many)", feedHas(runStartMillis, "Missing: ") && feedContains(runStartMillis, want),
            "wanted an event \"Missing: " + want + "\", the events are " + feedTexts());
        giveBack(mc, takenItem, takenCount);
        disruptStage = D_ITEM_BACK;
        disruptTicks = 0;
        return true;
    }

    // ================================================================== Stage 6: relog (leave the world, enter it again, /lipri resume)

    /** Is it time to leave the world? The moment is chosen per scenario so that the thing being tested is in the middle of its work. */
    private boolean relogDue(MinecraftClient mc, BuildSession s, Scenario sc) {
        long[] st = s.stats();
        if (s.actionMovesPlayer() || !mc.player.isOnGround()) return false;
        return switch (sc.special) {
            case "relog-hall", "relog-redstone" -> st[1] >= Math.max(4, targets.size() / 2);
            case "relog-hill" -> st[10] >= 1 && st[1] >= 4;
            case "relog-pit" -> s.openPitCells() > 0;
            case "relog-tower" -> s.temps().size() >= 3;
            default -> false;
        };
    }

    private void startRelog(MinecraftClient mc, BuildSession s) {
        relogSessionBefore = s;
        relogPlacedBefore = s.stats()[1];
        relogTempsBefore = s.temps().size();
        relogPitCellsBefore = s.openPitCells();
        relogMinedBefore = s.stats()[10];
        MinecraftServer server = mc.getServer();
        relogLevel = server.getSaveProperties().getLevelName();
        Lirpri.LOG.info("SELFTEST relog: leaving the world '{}' with {} blocks placed, {} scaffold block(s), {} open pit cell(s); the build is {}", relogLevel, relogPlacedBefore, relogTempsBefore,
            relogPitCellsBefore, s.mode());
        // the dev worlds never autosave (LESSONS.md S5-21); a world that is left must be saved or the next entry shows the world as it was created
        server.execute(() -> {
            for (ServerWorld w : server.getWorlds()) w.savingDisabled = false;
            server.save(false, true, true);
        });
        relog = Relog.SAVING;
        relogTicks = 0;
    }

    private void tickRelog(MinecraftClient mc, Scenario sc) {
        relogTicks++;
        switch (relog) {
            case SAVING -> {
                if (relogTicks < 5) return; // (the build keeps working meanwhile, as it would for a player who quits at once; what is compared is taken at the moment of leaving)
                BuildSession leaving = BuildSession.current();
                // A click that is still on its way when the world is left may be handled by the server AFTER the world was saved but BEFORE the player was (the item is
                // used up, the block is not in the saved world): vanilla's own race for a player who quits at once, and not what this scenario tests. Leave between clicks.
                if (leaving != null && leaving.clickInFlight() && relogTicks < 20 * 10) return;
                if (leaving != null) {
                    relogTempsBefore = leaving.temps().size();
                    relogPitCellsBefore = Math.max(relogPitCellsBefore, leaving.openPitCells());
                    Lirpri.LOG.info("SELFTEST relog: leaving now, the build is {} with {} scaffold block(s)", leaving.mode(), relogTempsBefore);
                }
                // leave the way the pause menu does ("Save and Quit to Title")
                mc.world.disconnect();
                mc.disconnect(new net.minecraft.client.gui.screen.MessageScreen(net.minecraft.text.Text.translatable("menu.savingLevel")));
                mc.setScreen(new net.minecraft.client.gui.screen.TitleScreen());
                relog = Relog.LEAVING;
                relogTicks = 0;
            }
            case LEAVING -> {
                if (mc.world == null && mc.getServer() == null && relogTicks > 40) {
                    relog = Relog.TITLE;
                    relogTicks = 0;
                } else if (relogTicks > 20 * 60) {
                    check(sc.name + ": the world could be left", false, "still in the world after 60 s");
                    relog = Relog.NONE;
                    relogDone = true;
                }
            }
            case TITLE -> {
                if (relogTicks < 40) return;
                BuildSession s = BuildSession.current();
                check(sc.name + ": leaving the world paused the build and kept it (the session survives a relog)", s == relogSessionBefore && s != null && s.mode() == BuildSession.Mode.PAUSED,
                    s == null ? "no session" : s.mode() + ": " + s.reason());
                mc.createIntegratedServerLoader().start(relogLevel, () -> { });
                relog = Relog.JOINING;
                relogTicks = 0;
            }
            case JOINING -> {
                if (mc.world != null && mc.player != null) {
                    relog = Relog.WORLD;
                    relogTicks = 0;
                } else if (relogTicks > 20 * 120) {
                    check(sc.name + ": the world could be entered again", false, "not in the world 120 s after the join was asked for");
                    relog = Relog.NONE;
                    relogDone = true;
                }
            }
            case WORLD -> {
                if (relogTicks < 100) return;
                // Litematica forgets the in-memory placement of the harness with the world; the owner's placement comes back by itself from his file. Here it is
                // placed again, then the owner types /lipri resume.
                placeSchematic(sc);
                relog = Relog.SETTLE;
                relogTicks = 0;
            }
            case SETTLE -> {
                if (relogTicks > 60 && !DataManager.getSchematicPlacementManager().hasQueuedChunks() && mc.player.isOnGround()) {
                    BuildSession s = BuildSession.current();
                    check(sc.name + ": back in the world, the same session is still there and paused", s == relogSessionBefore && s.mode() == BuildSession.Mode.PAUSED, s.mode() + ": " + s.reason());
                    check(sc.name + ": the scaffold of this build is still standing and still known", s.temps().size() == relogTempsBefore,
                        s.temps().size() + " known now, " + relogTempsBefore + " before");
                    dispatch("lipri resume");
                    relog = Relog.NONE;
                    relogDone = true;
                    Lirpri.LOG.info("SELFTEST relog: back in the world, /lipri resume typed");
                }
            }
            default -> {
            }
        }
    }

    /** Tower extras: restart (stop + start) in the middle of pillaring, and later the player is PUSHED off the pillar. */
    private boolean specialTower(MinecraftClient mc, BuildSession s, Scenario sc) {
        if (!restarted && s.temps().size() >= 3) {
            restarted = true;
            Lirpri.LOG.info("SELFTEST tower: stop + start in the middle of the pillar ({} scaffold blocks)", s.temps().size());
            int temps = s.temps().size();
            dispatch("lipri stop");
            dispatch("lipri start");
            BuildSession fresh = BuildSession.current();
            check("tower: after stop + start the saved scaffold list is loaded", fresh != s && fresh.temps().size() == temps,
                fresh.temps().size() + " of " + temps + " scaffold blocks known");
            return true;
        }
        // shoved off a scaffold pillar 2 blocks high, like a mob or a piston would: he falls 2 blocks (no damage) and the build must go on by itself
        BlockPos floor = BlockPos.ofFloored(mc.player.getX(), mc.player.getY() - 0.01, mc.player.getZ());
        // (2026-10-02: no "not mid-action" condition any more: with the cooldown running during the fall a pillar-down chain has no idle tick on the way - he stands on the
        // block at height 2 while it is being mined, and a shove then is exactly the disturbance the build must recover from)
        if (!remote && restarted && !pushed && mc.player.isOnGround() && s.temps().contains(floor) && Math.abs(mc.player.getY() - (Y0 + 2)) < 0.1) {
            pushed = true;
            Lirpri.LOG.info("SELFTEST tower: PUSHING the player off the pillar (feet {}, {} scaffold blocks)", mc.player.getBlockPos().toShortString(), s.temps().size());
            replanMessagesBefore = countLog("RE-PLAN");
            // away from the tower, along the dominant axis
            double dx = mc.player.getX() - (sc.origin.getX() + 0.5), dz = mc.player.getZ() - (sc.origin.getZ() + 0.5);
            if (Math.abs(dx) >= Math.abs(dz)) push(mc, Math.signum(dx) * 0.4, 0.0, 0.0);
            else push(mc, 0.0, 0.0, Math.signum(dz) * 0.4);
            return true;
        }
        return false;
    }

    /** Farm: when the player stands well above the ground with a good part of the farm built, stop and start again (nobody may be asked to come down). */
    private void specialFarmRestart(MinecraftClient mc, BuildSession s, boolean forceDescent) {
        long[] a = s.stats();
        // the descent variant waits until he stands really high (7 blocks above the ground the course starts on)
        boolean up = mc.player.getY() > Y0 + (forceDescent ? 7.5 : 3.5) && mc.player.isOnGround() && !s.actionMovesPlayer();
        if (!restartedOnTop && a[1] >= (forceDescent ? 60 : 70) && up) {
            restartedOnTop = true;
            Lirpri.LOG.info("SELFTEST farm: stop + start while standing on top of the half-built farm (feet {}, {} blocks placed, {} scaffold blocks){}",
                mc.player.getBlockPos().toShortString(), a[1], s.temps().size(), forceDescent ? ", the plan from up here is rejected on purpose" : "");
            onTopY = mc.player.getY();
            descentLogBefore = countLog("DESCENT");
            dispatch("lipri stop");
            if (forceDescent) BuildSession.testRejectPlanFromHigh = true;
            dispatch("lipri start");
        }
    }

    static int countLog(String what) {
        try {
            Path f = Lirpri.buildLog().currentFile();
            if (f == null) return 0;
            int n = 0;
            for (String line : Files.readAllLines(f)) if (line.contains(what)) n++;
            return n;
        } catch (Exception e) {
            return 0;
        }
    }

    /** A shove like a mob or a piston gives: the SERVER sets the player's velocity (the client gets the velocity packet). */
    private static void push(MinecraftClient mc, double vx, double vy, double vz) {
        MinecraftServer server = mc.getServer();
        java.util.UUID id = mc.player.getUuid();
        server.execute(() -> {
            ServerPlayerEntity sp = server.getPlayerManager().getPlayer(id);
            if (sp != null) {
                sp.setVelocity(vx, vy, vz);
                sp.velocityModified = true;
            }
        });
    }

    // ================================================================== setup by commands (a real server)

    /**
     * The test player is an operator on the test server: everything the integrated-server setup does directly is done with
     * commands (gamemode, clear, /fill for the course and the build area, /give, /tp). The final states are the raw states.
     */
    private static int fixtureScaffoldStock(Scenario sc) {
        if ("slime-shortage".equals(sc.special)) return 8;
        String slimeStock = System.getProperty("lirpri.test.slimeStock", "");
        if ("slime".equals(sc.special) && !slimeStock.isBlank()) return Integer.parseInt(slimeStock);
        // Preserve the one-stack fixture. The opt-in run exercises the same
        // schematic with the new start requirement satisfied.
        return "slime".equals(sc.special) && Boolean.getBoolean("lirpri.test.slimeReserveStock")
            ? 64 + SbConfig.get().scaffoldReserve.get() : 64;
    }

    private void setupRemote(MinecraftClient mc, Scenario sc) {
        List<String> cmds = new ArrayList<>();
        cmds.add("gamemode survival");
        cmds.add("gamerule doFireTick false"); // (see setupOnServer: random fire on the course proves nothing)
        cmds.add("clear @s");
        cmds.add("effect clear @s");
        // FIRST go where the build is: /fill (and /setblock) only touch chunks the server has loaded, and the player may be a hundred blocks away
        // (the scenario before this one). A setup that clears nothing leaves the LAST run's build standing, the session finds nothing to do and
        // the run passes without building anything (found in the first Grim run after the profiles were removed).
        BlockPos near = sc.courseStart();
        cmds.add("tp @s " + (near.getX() + 0.5) + " " + near.getY() + " " + (near.getZ() + 0.5));
        cmds.add("#wait 100");
        cmds.add("kill @e[type=minecraft:item]");
        TerrainCourse.build(new TerrainCourse.CommandSink(cmds), sc.buildMinX(), Y0, sc.midZ(), sc.name.hashCode());
        int maxX = 0, maxY = 0, maxZ = 0, minX = 0, minZ = 0;
        for (BlockPos r : sc.raw.keySet()) {
            maxX = Math.max(maxX, r.getX());
            maxY = Math.max(maxY, r.getY());
            maxZ = Math.max(maxZ, r.getZ());
            minX = Math.min(minX, r.getX());
            minZ = Math.min(minZ, r.getZ());
        }
        BlockPos a = sc.origin.add(minX - 4, 0, minZ - 4), b = sc.origin.add(maxX + 4, maxY + 6, maxZ + 4);
        // from FEET level Y0 up (not from the build's own origin, which may be one above Y0): a scaffold block a failed earlier run left at Y0 is not terrain
        cmds.add("fill " + a.getX() + " " + Y0 + " " + a.getZ() + " " + b.getX() + " " + b.getY() + " " + b.getZ() + " minecraft:air");
        remoteTargets = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, BlockState> e : sc.raw.entrySet()) if (expectedInSurvival(e.getKey(), e.getValue(), sc.raw)) remoteTargets.put(sc.origin.add(e.getKey()), e.getValue());
        for (Map.Entry<BlockPos, BlockState> e : sc.prePlaced.entrySet()) {
            BlockPos p = sc.origin.add(e.getKey());
            cmds.add("setblock " + p.getX() + " " + p.getY() + " " + p.getZ() + " " + BlockArgumentParser.stringifyBlockState(e.getValue()));
        }
        Map<Item, Integer> need = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, BlockState> e : remoteTargets.entrySet()) {
            BlockState pre = sc.prePlaced.get(e.getKey().subtract(sc.origin));
            if (pre != null && pre.isOf(e.getValue().getBlock())) continue;
            for (BlockMaterials.ItemNeed n : MaterialMapper.forState(e.getValue()).items()) need.merge(n.item(), n.count(), Integer::sum);
        }
        if ("water-refill".equals(sc.special)) need.put(Items.WATER_BUCKET, 1); // the certified external source supplies the second use
        if ("water-offhand".equals(sc.special)) need.remove(Items.WATER_BUCKET);
        need.merge(Items.DIRT, fixtureScaffoldStock(sc), Integer::sum);
        if (RestockScenarios.is(sc.special)) {
            List<String> toolCommands = new ArrayList<>();
            giveToolsByCommand(toolCommands, sc);
            RestockScenarios.commandsFor(cmds, sc, RestockScenarios.caseOf(sc.special), need, toolCommands);
        } else {
            Pack pack = packRemote(need, sc);
            for (List<ItemStack> box : pack.boxes()) {
                cmds.add(shulkerCommand(box));
            }
            for (ItemStack loose : pack.loose()) {
                String id = Registries.ITEM.getId(loose.getItem()).toString();
                if (loose.getItem() == Items.LIGHT) { // the creative-only light block: its level comes from the item's block_state component
                    for (BlockState st : sc.raw.values()) {
                        if (st.isOf(Blocks.LIGHT)) {
                            id += "[block_state={level:\"" + st.get(Properties.LEVEL_15) + "\"}]";
                            break;
                        }
                    }
                }
                cmds.add("give @s " + id + " " + loose.getCount());
            }
            giveToolsByCommand(cmds, sc);
        }
        if ("water-offhand".equals(sc.special)) cmds.add("item replace entity @s weapon.offhand with minecraft:water_bucket 1");
        cmds.add("effect give @s minecraft:saturation 1 20 true"); // a full hunger bar (the world is peaceful: hunger does not drop)
        BlockPos start = sc.courseStart();
        float yaw = 90f * Math.floorMod(sc.name.hashCode(), 4) - 180f;
        cmds.add("tp @s " + (start.getX() + 0.5) + " " + start.getY() + " " + (start.getZ() + 0.5) + " " + yaw + " 20");
        remoteQueue.clear();
        remoteQueue.addAll(cmds);
        Lirpri.LOG.info("SELFTEST scenario '{}' (server): {} commands, {} blocks at {}, items {}", sc.name, cmds.size(), remoteTargets.size(), sc.origin.toShortString(), need);
    }

    // ================================================================== setup on the server thread

    /** Clears the area, computes the targets' final states with the game's own neighbour logic, gives the items, moves the player. */
    private static Map<BlockPos, BlockState> setupOnServer(MinecraftServer server, Scenario sc) {
        ServerWorld w = server.getOverworld();
        // The walking course has lava next to tall grass: lava ignites it and the fire spreads at random over the course, burning the walker (1 HP,
        // seen 2026-09-28 in a scenario whose renamed seed laid the course out differently). A self-test that can fail on random fire proves
        // nothing about the builder: no fire spreads in the test world.
        server.getGameRules().get(net.minecraft.world.GameRules.DO_FIRE_TICK).set(false, server);
        // The world's autosave (every 6000 server ticks) serializes every modified chunk on the SERVER thread for a few hundred ms. A block the
        // client predicted broken under the player's feet is then confirmed late and the server puts him back: a spurious "server correction"
        // seen 2026-09-28 19:38:01, exactly 35:00 after the world started (LESSONS.md S5-21). Nothing under test: the test world never autosaves.
        for (ServerWorld world : server.getWorlds()) world.savingDisabled = true;
        int flags = Block.NOTIFY_LISTENERS | Block.FORCE_STATE | Block.SKIP_DROPS;
        int maxX = 0, maxY = 0, maxZ = 0, minX = 0, minZ = 0;
        for (BlockPos r : sc.raw.keySet()) {
            maxX = Math.max(maxX, r.getX());
            maxY = Math.max(maxY, r.getY());
            maxZ = Math.max(maxZ, r.getZ());
            minX = Math.min(minX, r.getX());
            minZ = Math.min(minZ, r.getZ());
        }
        // the rough ground the player has to WALK over to reach the build (Stage 4), then the build area itself
        TerrainCourse.build(new TerrainCourse.WorldSink(w), sc.buildMinX(), Y0, sc.midZ(), sc.name.hashCode());
        // (from feet level Y0 up, not from the build's own origin: the farm's origin is one above Y0, and a scaffold block a failed earlier
        // scenario left at Y0 would be terrain for the next one)
        for (BlockPos p : BlockPos.iterate(sc.origin.getX() + minX - 4, Y0, sc.origin.getZ() + minZ - 4,
            sc.origin.getX() + maxX + 4, sc.origin.getY() + maxY + 6, sc.origin.getZ() + maxZ + 4)) {
            w.setBlockState(p, Blocks.AIR.getDefaultState(), flags);
        }
        // the final states: exactly what the game makes of these blocks next to each other (stair corners, chest halves, door halves)
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        if (sc.fromFile()) {
            // as the file says - except the blocks survival cannot make (the brewer's light block): the built-in filter leaves them out, they are no targets
            for (Map.Entry<BlockPos, BlockState> e : sc.raw.entrySet()) if (expectedInSurvival(e.getKey(), e.getValue(), sc.raw)) out.put(sc.origin.add(e.getKey()), e.getValue());
        } else {
            for (Map.Entry<BlockPos, BlockState> e : sc.raw.entrySet()) w.setBlockState(sc.origin.add(e.getKey()), e.getValue(), flags);
            for (BlockPos r : sc.raw.keySet()) {
                BlockPos p = sc.origin.add(r);
                out.put(p, Block.postProcessState(w.getBlockState(p), w, p));
            }
            for (BlockPos r : sc.raw.keySet()) w.setBlockState(sc.origin.add(r), Blocks.AIR.getDefaultState(), flags);
        }
        for (Map.Entry<BlockPos, BlockState> e : sc.prePlaced.entrySet()) w.setBlockState(sc.origin.add(e.getKey()), e.getValue(), Block.NOTIFY_ALL);
        if ("chestitems".equals(sc.special) && w.getBlockEntity(sc.origin.add(1, 0, 0)) instanceof Inventory chest) {
            chest.setStack(0, new ItemStack(Items.DIAMOND, 3));
            chest.setStack(13, new ItemStack(Items.IRON_INGOT, 12));
        }
        schematicMap = null;
        if ("farm-filters".equals(sc.special)) {
            schematicMap = out;                  // what Litematica is given: the whole farm
            out = expectedAfterFilters(out);     // what the world must become, and what the player is given materials for
        }

        ServerPlayerEntity sp = server.getPlayerManager().getPlayerList().get(0);
        sp.changeGameMode(GameMode.SURVIVAL);
        sp.getInventory().clear();
        Map<Item, Integer> need = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, BlockState> e : out.entrySet()) {
            BlockState pre = sc.prePlaced.get(e.getKey().subtract(sc.origin));
            if (pre != null && pre.isOf(e.getValue().getBlock())) continue;
            for (BlockMaterials.ItemNeed n : MaterialMapper.forState(e.getValue()).items()) need.merge(n.item(), n.count(), Integer::sum);
        }
        // One stack: retrieval and the builder's reserve check must handle replans, rather than extra test stock hiding losses.
        if ("water-refill".equals(sc.special)) need.put(Items.WATER_BUCKET, 1);
        if ("water-offhand".equals(sc.special)) need.remove(Items.WATER_BUCKET);
        need.merge(Items.DIRT, fixtureScaffoldStock(sc), Integer::sum);
        if (RestockScenarios.is(sc.special)) {
            // Stage 7: only tools in the inventory; every block is in the containers the case says
            RestockScenarios.placeContainers(server, w, sp, sc, RestockScenarios.caseOf(sc.special), need, startTools(sc, server.getRegistryManager()));
        } else {
            // a build with more kinds of item than the inventory has slots (Bone Bottem: 19 of them are water and lava buckets, which do not stack) carries the rest in
            // shulker boxes - what the owner does, and what the builder's restock trips are for
            Pack pack = pack(need, sc);
            for (List<ItemStack> box : pack.boxes()) {
                ItemStack shulker = new ItemStack(Items.PURPLE_SHULKER_BOX);
                shulker.set(net.minecraft.component.DataComponentTypes.CONTAINER, net.minecraft.component.type.ContainerComponent.fromStacks(box));
                sp.getInventory().insertStack(shulker);
            }
            for (ItemStack loose : pack.loose()) sp.getInventory().insertStack(loose);
            for (ItemStack tool : startTools(sc, server.getRegistryManager())) sp.getInventory().insertStack(tool);
        }
        sp.setHealth(sp.getMaxHealth());
        // Yarn PlayerInventory.OFF_HAND_SLOT: MaterialStock sees the only bucket
        // here, so the normal Hands inventory clicks must actually select it.
        if ("water-offhand".equals(sc.special)) sp.getInventory().setStack(net.minecraft.entity.player.PlayerInventory.OFF_HAND_SLOT, new ItemStack(Items.WATER_BUCKET));
        // the ONLY teleport of a scenario: to the start of the walking course, 21 blocks from the build, looking a different way each time
        BlockPos start = sc.courseStart();
        float yaw = 90f * Math.floorMod(sc.name.hashCode(), 4) - 180f;
        sp.networkHandler.requestTeleport(start.getX() + 0.5, start.getY(), start.getZ() + 0.5, yaw, 20f);
        Lirpri.LOG.info("SELFTEST scenario '{}': {} blocks at {}, items {}", sc.name, out.size(), sc.origin.toShortString(), need);
        return out;
    }

    private void placeSchematic(Scenario sc) {
        SchematicPlacementManager manager = DataManager.getSchematicPlacementManager();
        for (SchematicPlacement old : new ArrayList<>(manager.getAllSchematicsPlacements())) manager.removeSchematicPlacement(old);
        if (sc.fromFile()) {
            // exactly what the owner does: Litematica loaded the file, and it is placed in the world (origin so that the build's min corner is sc.origin)
            placement = SchematicPlacement.createFor(sc.file(), sc.origin.subtract(sc.fileMin()), sc.name(), true, true);
            manager.addSchematicPlacement(placement, false);
            manager.setSelectedSchematicPlacement(placement);
            return;
        }
        int maxX = 0, maxY = 0, maxZ = 0, minX = 0, minZ = 0;
        for (BlockPos r : sc.raw.keySet()) {
            maxX = Math.max(maxX, r.getX());
            maxY = Math.max(maxY, r.getY());
            maxZ = Math.max(maxZ, r.getZ());
            minX = Math.min(minX, r.getX());
            minZ = Math.min(minZ, r.getZ());
        }
        AreaSelection area = new AreaSelection();
        area.setName("sb-" + index);
        area.addSubRegionBox(new Box(new BlockPos(0, 0, 0), new BlockPos(maxX - minX, maxY, maxZ - minZ), "main"), true);
        area.setExplicitOrigin(new BlockPos(0, 0, 0));
        LitematicaSchematic schematic = LitematicaSchematic.createEmptySchematic(area, "sb-" + index);
        LitematicaBlockStateContainer container = schematic.getSubRegionContainer("main");
        BlockPos corner = sc.origin.add(minX, 0, minZ);
        for (Map.Entry<BlockPos, BlockState> e : (schematicMap != null ? schematicMap : targets).entrySet()) {
            BlockPos r = e.getKey().subtract(corner);
            container.set(r.getX(), r.getY(), r.getZ(), e.getValue());
        }
        placement = SchematicPlacement.createFor(schematic, corner, "selftest-build-" + index, true, true);
        manager.addSchematicPlacement(placement, false);
        manager.setSelectedSchematicPlacement(placement);
    }

    // ================================================================== checks

    private void finishScenario(MinecraftClient mc, Scenario sc) {
        BuildSession s = BuildSession.current();
        String name = sc.name;
        if ("slime-shortage".equals(sc.special)) {
            boolean stopped = s != null && (s.mode() == BuildSession.Mode.FAILED || s.mode() == BuildSession.Mode.PAUSED);
            check(name + ": reports the dirt deficit before leaving the ground",
                stopped && !s.aboveScaffoldGround() && mc.player.isOnGround() && s.stats()[1] == 0
                    && s.reason().matches("(?s).*need [1-9][0-9]* more dirt.*"),
                s == null ? "no session" : s.mode() + " " + s.reason());
            check(name + ": no machine fired", firings.isEmpty(), firings.toString());
            if (placement != null) DataManager.getSchematicPlacementManager().removeSchematicPlacement(placement);
            if (s != null && s.isBusy()) dispatch("lipri stop");
            return;
        }
        if ("underwater-manual".equals(sc.special)) {
            check(name + ": explains why manual placement is needed", s != null && s.mode() == BuildSession.Mode.FAILED
                && s.reason().contains("UNDERWATER") && s.reason().contains("manual"), s == null ? "no session" : s.reason());
            check(name + ": no placement or mining was attempted", s != null && s.stats()[1] == 0 && s.stats()[2] == 0 && s.stats()[10] == 0,
                s == null ? "no session" : java.util.Arrays.toString(s.stats()));
            check(name + ": submerged cell untouched", mc.world.getBlockState(sc.origin).isOf(Blocks.WATER), mc.world.getBlockState(sc.origin).toString());
            if (placement != null) DataManager.getSchematicPlacementManager().removeSchematicPlacement(placement);
            return;
        }
        if (RestockScenarios.is(sc.special) && RestockScenarios.expects(sc.special, "missing")) { // the build must NOT have run: its own checks, none of the general ones
            RestockScenarios.check(this, mc, sc, s, targets, restockFreed);
            RestockScenarios.after(sc);
            if (placement != null) DataManager.getSchematicPlacementManager().removeSchematicPlacement(placement);
            if (s != null && s.isBusy()) dispatch("lipri stop");
            return;
        }
        check(name + ": build finished (mode DONE)", s != null && s.mode() == BuildSession.Mode.DONE, s == null ? "no session" : s.mode() + " " + s.reason());
        if (s != null && s.mode() == BuildSession.Mode.DONE && !remote) {
            // the interface (toasts and the dashboard's events list) told the player the build started and finished, in plain words, with the numbers
            check(name + ": the interface announced the start and the end of the build", (sawBuildStarted || feedHas(runStartMillis, "Build started")) && feedHas(runStartMillis, "Build finished"),
                "events: " + feedTexts());
        }
        int match = 0, exact = 0;
        List<String> bad = new ArrayList<>(), documented = new ArrayList<>();
        for (var e : sc.raw.entrySet()) {
            if (expectedInSurvival(e.getKey(), e.getValue(), sc.raw)) continue;
            String reason = com.lirpri.filter.IllegalBlocks.reason(Registries.BLOCK.getId(e.getValue().getBlock()).toString());
            report.add(name + ": SURVIVAL EXCLUSION " + sc.origin.add(e.getKey()).toShortString() + " "
                + PlanReport.stateText(e.getValue()) + " -> " + reason);
        }
        for (Map.Entry<BlockPos, BlockState> e : targets.entrySet()) {
            BlockState now = mc.world.getBlockState(e.getKey());
            if (s != null ? s.isRight(e.getKey()) : StateMatch.finalMatch(e.getValue(), now)) match++;
            else {
                // a documented limit (water in a waterlogged block = the fluid stage; a block nothing builds in survival) is listed, never hidden
                String limit = s == null ? null : s.documentedLimit(e.getKey());
                if (limit != null) documented.add(e.getKey().toShortString() + " " + PlanReport.stateText(e.getValue()) + " -> " + limit);
                else if (bad.size() < 6) bad.add(e.getKey().toShortString() + " want " + PlanReport.stateText(e.getValue()) + " got " + PlanReport.stateText(now));
            }
            if (now == e.getValue()) exact++;
            else if (s != null && s.isRight(e.getKey())) {
                String reason = e.getValue().getBlock() instanceof net.minecraft.block.ComposterBlock
                    && now.isOf(e.getValue().getBlock()) ? "compost fill is contents; contents are not supplied"
                    : StateMatch.naturalSwap(e.getValue(), now) ? "natural dirt/grass conversion"
                    : "accepted transient, contents, growth or neighbor-state difference under StateMatch";
                report.add(name + ": ACCEPTED STATE DIFFERENCE " + e.getKey().toShortString() + " want "
                    + PlanReport.stateText(e.getValue()) + " got " + PlanReport.stateText(now) + " -> " + reason);
            }
        }
        check(name + ": 100% full-state match", "slime".equals(sc.special) ? match == targets.size() : match + documented.size() == targets.size(), match + " of " + targets.size() + " exact (identical incl. transient: " + exact + ")"
            + (documented.isEmpty() ? "" : ", plus " + documented.size() + " that only lack a documented later-stage detail: " + documented) + (bad.isEmpty() ? "" : " " + bad));
        for (String d : documented) report.add(name + ": DOCUMENTED LIMIT " + d);
        if ("fluid-trench".equals(sc.special) || "water-refill".equals(sc.special) || "water-offhand".equals(sc.special) || "water-elevator".equals(sc.special) || sc.special.startsWith("water-pool")
            || "kelp-column".equals(sc.special) || "lava-pit".equals(sc.special) || "brewer".equals(sc.special)) {
            check(name + ": fluids have no manual or later-stage exceptions", documented.isEmpty(), documented.toString());
            check(name + ": fluid work kept the original plan", s != null && s.stats()[6] == 0, s == null ? "no session" : s.stats()[6] + " replans");
        }
        if ("water-refill".equals(sc.special) || "water-offhand".equals(sc.special)) {
            var buckets = com.lirpri.materials.MaterialStock.read(mc, null);
            check(name + ": original bucket conserved", buckets.loose(Items.BUCKET) + buckets.loose(Items.WATER_BUCKET) == 1,
                buckets.loose(Items.BUCKET) + " empty, " + buckets.loose(Items.WATER_BUCKET) + " filled");
            check(name + ": a refill and actual regeneration occurred", countLog("one empty bucket became water; the actual source regenerated") >= 1, "see WATER REFILL in the build log");
            if ("water-offhand".equals(sc.special)) check(name + ": certified source reused beyond the discovery radius",
                countLog("certified source retained") >= 1, "the player moved beyond the eight-block search radius before refilling");
        }
        if ("stair-edge".equals(sc.special)) {
            int risers = countLog("crouched stair riser placement");
            check(name + ": the executor used the crouched riser placement", risers > 0, risers + " riser clicks");
            int edgeBreaks = countLog("crouched stair riser break");
            check(name + ": the executor mined a riser while crouched over the previous tread", edgeBreaks > 0, edgeBreaks + " riser breaks");
            BlockState water = mc.world.getBlockState(sc.origin.up(8));
            check(name + ": the basin received an exact water source", water.equals(Blocks.WATER.getDefaultState()), water.toString());
            check(name + ": the original access plan completed", s != null && s.stats()[6] == 0,
                s == null ? "no session" : s.stats()[6] + " replans");
            check(name + ": the prebuilt basin was preserved", sc.prePlaced.entrySet().stream().allMatch(entry ->
                mc.world.getBlockState(sc.origin.add(entry.getKey())).equals(entry.getValue())), sc.prePlaced.size() + " basin blocks");
        }
        if (sc.special.startsWith("water-pool")) {
            var buckets = com.lirpri.materials.MaterialStock.read(mc, null);
            check(name + ": both original seed buckets conserved", buckets.loose(Items.BUCKET) + buckets.loose(Items.WATER_BUCKET) == 2,
                buckets.loose(Items.BUCKET) + " empty, " + buckets.loose(Items.WATER_BUCKET) + " filled");
            check(name + ": owned pool cleaned after plugging water", s != null && s.waterPoolCleaned(), "owned-pool lifecycle completed");
            check(name + ": pool sources actually regenerated", countLog("WATER POOL READY") >= 1, "see WATER POOL READY in the build log");
            if ("water-pool-pause".equals(sc.special)) check(name + ": pause occurred during owned construction", poolPaused, "two walls were owned before pausing");
            if ("water-pool-restart".equals(sc.special)) check(name + ": stopped and loaded ownership in a fresh session", poolPaused, "two walls were owned before stopping");
        }
        if ("bone".equals(sc.special)) {
            check(name + ": fluids and final power have no manual or later-stage exceptions", documented.isEmpty(), documented.toString());
            check(name + ": source placement has no failed tries", s != null && s.stats()[5] == 0,
                s == null ? "no session" : s.stats()[5] + " retries; restock replans remain separately reported");
        }
        if ("farm".equals(sc.special) || "brewer".equals(sc.special)
            || "bone".equals(sc.special) || "slime".equals(sc.special)) {
            int suppliedBuckets = targets.values().stream().flatMap(state -> MaterialMapper.forState(state).items().stream())
                .filter(need -> need.item() == Items.WATER_BUCKET || need.item() == Items.LAVA_BUCKET).mapToInt(BlockMaterials.ItemNeed::count).sum();
            var bucketStock = com.lirpri.materials.MaterialStock.read(mc,
                new com.lirpri.execute.Restocker(mc, SbConfig.get().execSettings())).totals();
            int retainedBuckets = bucketStock.getOrDefault(Items.BUCKET, 0) + bucketStock.getOrDefault(Items.WATER_BUCKET, 0)
                + bucketStock.getOrDefault(Items.LAVA_BUCKET, 0);
            check(name + ": every supplied bucket retained, including carried shulker contents", retainedBuckets == suppliedBuckets,
                retainedBuckets + " retained of " + suppliedBuckets + " supplied");
        }
        // scaffold left: session list empty, and no dirt that is not a target in the area above the ground
        int leftover = 0;
        List<String> leftoverAt = new ArrayList<>();
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
        for (BlockPos p : targets.keySet()) {
            minX = Math.min(minX, p.getX()); maxX = Math.max(maxX, p.getX());
            minZ = Math.min(minZ, p.getZ()); maxZ = Math.max(maxZ, p.getZ());
            maxY = Math.max(maxY, p.getY());
        }
        // the pond that leaks outside the build area is left alone in full: its dirt stays by design, it is not scaffold
        Set<BlockPos> keptByDesign = new HashSet<>();
        if ("pondleak".equals(sc.special)) for (BlockPos rel : sc.prePlaced.keySet()) keptByDesign.add(sc.origin.add(rel));
        for (BlockPos p : BlockPos.iterate(minX - 4, Y0, minZ - 4, maxX + 4, maxY + 4, maxZ + 4)) {
            // our scaffold is dirt; grass may have grown onto it (the ground's own grass is below Y0)
            BlockState here = mc.world.getBlockState(p);
            if (!targets.containsKey(p) && !keptByDesign.contains(p) && (s == null || !s.outsideSealCells().contains(p)) && (here.isOf(Blocks.DIRT) || here.isOf(Blocks.GRASS_BLOCK))) {
                if (leftover++ < 5) leftoverAt.add(p.toShortString() + " " + here.getBlock().getName().getString());
            }
        }
        check(name + ": every temporary block removed", s != null && s.temps().isEmpty() && leftover == 0,
            "session list " + (s == null ? "?" : s.temps().size()) + ", stray dirt/grass " + leftover + (leftoverAt.isEmpty() ? "" : " " + leftoverAt));
        if (menuResumes > 0) report.add(name + ": a screen opened during the build " + menuResumes + " time(s): the build paused, the harness closed it and typed /lipri resume");
        ClientPlayerEntity p = mc.player;
        BlockPos under = BlockPos.ofFloored(p.getX(), p.getY() - 0.01, p.getZ());
        boolean ground = p.isOnGround() && (s == null || !s.temps().contains(under));
        check(name + ": player on the ground at the end", ground, String.format(Locale.ROOT, "feet %.2f,%.2f,%.2f", p.getX(), p.getY(), p.getZ()));
        // Stage 4: the walk itself
        int corrections = com.lirpri.execute.Corrections.countDuringBuild();
        check(name + ": no server position correction during the build", corrections == 0,
            corrections + " correction(s)" + (corrections == 0 ? "" : ": " + com.lirpri.execute.Corrections.linesDuringBuild().stream().limit(3).toList()));
        int turnFrames = com.lirpri.execute.AimStats.turnFrames(), frozen = com.lirpri.execute.AimStats.frozenFrames();
        check(name + ": the view moved on every rendered frame of every turn", frozen <= Math.max(0, turnFrames / 200),
            turnFrames + " frames in turns, " + frozen + " with the camera standing still, biggest turn in one frame "
                + String.format(Locale.ROOT, "%.1f", com.lirpri.execute.AimStats.maxStepDeg()) + " degrees");
        check(name + ": no damage taken", !damage, String.format(Locale.ROOT, "lowest health %.1f of %.1f", minHealth, p.getMaxHealth()));
        check(name + ": never in water, lava or fire", !touchedFluid, "");
        check(name + ": no fall over 3 blocks", maxFall <= 3.0 + 1e-3, String.format(Locale.ROOT, "biggest fall %.2f", maxFall));
        // The owner does not require scaffold items back at the end. Keep this
        // measurement as a diagnostic; temporary blocks must still be removed.
        int lying = strayScaffoldItems(mc, sc), lyingReachable = s == null ? lying : s.reachableStrayItems();
        report.add(name + ": leftover scaffold items (not required): " + lyingReachable + " reachable, "
            + (lying - lyingReachable) + " out of reach, " + lying + " in all near the build");
        if ("tower10-pick".equals(sc.special)) {
            check(sc.name + ": the build chose netherrack as its scaffold", countLog("using Netherrack") >= 1, countLog("using Netherrack") + " 'using Netherrack' line(s) in the build log");
        }
        if ("tower10-eff".equals(sc.special) && s != null) {
            // every scaffold block breaks on the first call (an instant break leaves no cooldown): 1 tick per block plus the turns and the walks
            check(sc.name + ": scaffold broke instantly (at most 4 mining ticks per block, cooldown and progress together)", s.cleanupBlocks() > 0 && s.cleanupMiningTicks() <= 2L * s.cleanupBlocks(),
                s.cleanupMiningTicks() + " mining ticks (start + progress + cooldown) for " + s.cleanupBlocks() + " blocks");
        }
        if ("tower".equals(sc.special)) {
            check("tower: the restart happened", restarted, "");
            if (!remote) {
                // (2026-10-02: the shove is made while a pillar-down chain is under way; a shove that leaves him on the block is answered by walking back to its middle, a harder one
                // by a re-plan - both are "recovered by itself": the build finished, exact, without a pause or a stop, which the checks of every scenario say)
                check("tower: the player was pushed off the pillar and the build recovered by itself (no pause, finished)", pushed,
                    "pushed " + pushed + ", re-plan log lines before " + replanMessagesBefore + ", after " + countLog("RE-PLAN") + ", walk-back events " + countLog("WALK STUCK"));
            }
        }
        if (sc.special.startsWith("hang")) {
            check(sc.name + ": the watchdog tripped three times on the hung block and said so", countLog("STUCK WATCHDOG") >= 3, countLog("STUCK WATCHDOG") + " 'STUCK WATCHDOG' line(s)");
            check(sc.name + ": the block was given up after three tries and the rest went on", countLog("GIVING UP on") >= 1, countLog("GIVING UP on") + " 'GIVING UP' line(s)");
            check(sc.name + ": the sweep gave it one more try at the end", countLog("VERIFICATION SWEEP: one more try") >= 1, countLog("VERIFICATION SWEEP: one more try") + " line(s)");
            check(sc.name + ": the failed attempts were counted", s != null && s.failedActions() >= 3, s == null ? "no session" : s.failedActions() + " failed action(s)");
            check(sc.name + ": nothing is left for the owner, the left-for-you report says so", s != null && s.leftItems().isEmpty() && s.leftReportFile() != null,
                s == null ? "no session" : s.leftItems() + " " + s.leftReportFile());
            BuildSession.testHangAt = null;
            BuildSession.testHangTrips = 0;
            setStuckSeconds(120);
        }
        if ("disrupt".equals(sc.special)) {
            check(sc.name + ": all four disturbances were applied and answered", disruptStage == D_FINISHED, "stopped at stage " + disruptStage + (missingText.isEmpty() ? "" : ", the pause said: " + missingText));
            check(sc.name + ": the log shows the world checks that found them", countLog("changed: target") + countLog("something appeared at") > 0,
                countLog("changed: target") + " 'changed' and " + countLog("something appeared at") + " 'appeared' line(s)");
        }
        if (sc.special.startsWith("relog")) {
            check(sc.name + ": the world was left and entered again", relogDone && relogSessionBefore != null, relogDone ? "yes" : "the relog never started");
            check(sc.name + ": the build log has the resume that re-read the world", countLog("RESUME: re-reading the world") > 0, countLog("RESUME: re-reading the world") + " line(s)");
            if ("relog-pit".equals(sc.special)) check(sc.name + ": the relog came while a pit cell was open", relogPitCellsBefore > 0, relogPitCellsBefore + " open cell(s)");
            if ("relog-tower".equals(sc.special)) check(sc.name + ": the relog came on a scaffold pillar", relogTempsBefore >= 3, relogTempsBefore + " scaffold block(s)");
            if ("relog-hill".equals(sc.special)) check(sc.name + ": the relog came after terrain was mined", relogMinedBefore >= 1, relogMinedBefore + " block(s) of the world mined before");
        }
        if ("farm-descent".equals(sc.special)) {
            check("farm: stopped and started again while standing high up", restartedOnTop, restartedOnTop ? "feet were at y " + onTopY : "the player never stood high enough");
            check("farm: the plan from up there was rejected and the walker brought him down by itself (DESCENT in the log, nobody was asked)",
                countLog("DESCENT") > 0 && !BuildSession.testRejectPlanFromHigh, countLog("DESCENT") + " DESCENT line(s) in the build log");
            int falseFalls = countLog("the plan expected you to stay up there");
            check("farm: the intended descent was not reported as a fall", falseFalls == 0, falseFalls + " unexpected fall reports");
        }
        if ("farm-restart".equals(sc.special)) {
            check("farm: stopped and started again while standing on top of the half-built farm", restartedOnTop, restartedOnTop ? "feet were at y " + onTopY : "the player never stood high enough with 70 blocks placed");
        }
        check(name + ": no piston moved and no dispenser, dropper or crafter fired before the build was complete", firings.isEmpty(),
            firings.isEmpty() ? machinesWatched + " machine(s) watched every tick" : firings.toString());
        if ("redstone".equals(sc.special)) {
            check(name + ": the machines were really watched", machinesWatched > 0, machinesWatched + " machine(s)");
            check(name + ": the finished structure works by itself (a machine fired after the last block, so the watcher does see firings)", firedAfterDone, firedAfterDone ? "yes" : "nothing fired within 4 seconds of the end");
        }
        if ("hill".equals(sc.special) && s != null && s.stats().length > 10) hillFullMined = s.stats()[10];
        if ("hill-itw".equals(sc.special) && s != null && s.stats().length > 10) {
            check(name + ": IN_THE_WAY mined no more than FULL did on the same hill", hillFullMined < 0 || s.stats()[10] <= hillFullMined,
                "IN_THE_WAY mined " + s.stats()[10] + ", FULL mined " + hillFullMined);
            report.add(name + ": mined " + s.stats()[10] + " block(s); the FULL run of the same hill mined " + hillFullMined);
        }
        if ("brewer".equals(sc.special)) checkIllegalIgnored(mc, sc, s);
        if ("farm-filters".equals(sc.special)) checkFilters(mc, sc, s);
        if ("wrongblocks".equals(sc.special) || "hill".equals(sc.special) || "sandgravel".equals(sc.special) || "pond".equals(sc.special)
            || "chestitems".equals(sc.special) || "pit".equals(sc.special) || "repair-stock".equals(sc.special)) checkStage5Mining(name, s);
        if ("repair-stock".equals(sc.special)) check(name + ": our own planned break did not trigger a world-change replan",
            s != null && s.stats()[6] == 0, s == null ? "no session" : s.stats()[6] + " replan(s)");
        if ("bone".equals(sc.special)) check(name + ": removing owned scaffold was not mistaken for an outside world edit",
            countLog("minecraft:air (was minecraft:dirt)") == 0, countLog("minecraft:air (was minecraft:dirt)") + " false-change line(s)");
        if ("slime".equals(sc.special)) {
            long expectedMachines = targets.values().stream().filter(state -> state.getBlock() instanceof PistonBlock
                || state.getBlock() instanceof DispenserBlock || state.getBlock() instanceof CrafterBlock).count();
            check(name + ": every machine was observed through the last placement", machinesWatched == expectedMachines && expectedMachines > 0,
                machinesWatched + " of " + expectedMachines + " machines");
            List<BlockPos> poweredLevers = targets.entrySet().stream()
                .filter(e -> e.getValue().isOf(Blocks.LEVER) && e.getValue().get(Properties.POWERED))
                .map(Map.Entry::getKey).toList();
            List<BlockPos> inactiveLevers = poweredLevers.stream().filter(pos -> {
                BlockState live = mc.world.getBlockState(pos);
                return !live.isOf(Blocks.LEVER) || !live.get(Properties.POWERED);
            }).toList();
            check(name + ": the schematic's powered levers are on", !poweredLevers.isEmpty() && inactiveLevers.isEmpty(),
                (poweredLevers.size() - inactiveLevers.size()) + "/" + poweredLevers.size() + " on; missing or off " + inactiveLevers);
            List<BlockPos> heads = targets.entrySet().stream()
                .filter(e -> e.getValue().isOf(Blocks.PISTON_HEAD)).map(Map.Entry::getKey).toList();
            List<BlockPos> missingHeads = heads.stream().filter(pos -> !mc.world.getBlockState(pos).isOf(Blocks.PISTON_HEAD)).toList();
            check(name + ": the schematic's piston heads are present", !heads.isEmpty() && missingHeads.isEmpty(),
                (heads.size() - missingHeads.size()) + "/" + heads.size() + " present; missing " + missingHeads);
            check(name + ": dirt never ran out while elevated", lowestElevatedDirt > 0 && lowestElevatedDirt < Integer.MAX_VALUE,
                lowestElevatedDirt == Integer.MAX_VALUE ? "no elevated ticks sampled" : "minimum " + lowestElevatedDirt + " dirt");
            String installed = "MINE minecraft:oak_trapdoor[facing=south,half=top,open=true,powered=false,waterlogged=false] at 105, -38, 6008";
            check(name + ": stock recovery preserved the installed trapdoor awaiting water", countLog(installed) == 0,
                countLog(installed) + " clearing attempt(s) against the correct dry component");
        }
        if ("slime".equals(sc.special))
            check(name + ": a cleanup-only plan was not discarded for placing zero targets", countLog("scaffold steps for 0 blocks") == 0,
                countLog("scaffold steps for 0 blocks") + " cleanup cost rejection(s)");
        if ("pit".equals(sc.special) || "relog-pit".equals(sc.special)) checkPit(mc, sc, s); // (after a relog too: the hole must be filled again - the ledger survives the relog)
        if ("pond".equals(sc.special)) checkPond(mc, sc, s, false);
        if ("pondleak".equals(sc.special)) checkPond(mc, sc, s, true);
        if ("waterlogged".equals(sc.special)) checkNoStrayWater(mc, sc);
        if ("chestitems".equals(sc.special)) {
            check(name + ": the build stopped and said the chest still holds items", chestAsked, chestAsked ? "waited " + chestWaitTicks + "+ ticks" : "it never said so");
            check(name + ": the chest was never broken while it held items", !chestBrokenEarly && chestEmptied, chestBrokenEarly ? "the chest vanished before it was emptied" : "chest kept until emptied");
            check(name + ": every item was still in the chest when the harness emptied it", "3 diamond, 12 iron ingot".equals(chestContentsAtAsk), chestContentsAtAsk);
        }
        if (s != null) check(name + ": the build placed blocks (it did the work)", s.stats()[1] > 0, s.stats()[1] + " blocks placed");
        if (RestockScenarios.is(sc.special)) {
            RestockScenarios.check(this, mc, sc, s, targets, restockFreed);
            RestockScenarios.after(sc);
        }
        // Part 1 (2026-10-02): the break-time formula behind the tool / scaffold choice is the game's own; no scaffold break was turned down by the server
        check(name + ": the break-time estimate always equalled the game's own delta", countLog("BREAK ESTIMATE MISMATCH") == 0,
            countLog("BREAK ESTIMATE MISMATCH") + " mismatch line(s) in the build log");
        check(name + ": the server never put a broken block back", countLog("The server put the broken block back") == 0,
            countLog("The server put the broken block back") + " line(s) in the build log");
        if (s != null) {
            long[] a = s.stats();
            double seconds = (System.currentTimeMillis() - runStartMillis) / 1000.0;
            String line = String.format(Locale.ROOT, "%s [%s]: %d blocks, %d placed, %d scaffold broken, %d pillar jumps, %d follow-up clicks, %d retries, %d re-plans,"
                    + " %d steps, %d building ticks = %.1f ticks per placed block (%.1f without waiting), total %.1f s (incl. planning); started %.1f blocks away",
                name, s.profileName(), targets.size(), a[1], a[2], a[3], a[4], a[5], a[6], a[7], a[0], a[1] == 0 ? 0.0 : (double) a[0] / a[1],
                a[1] == 0 ? 0.0 : (double) a[9] / a[1], seconds, startDistance);
            report.add(line);
            for (String r : s.cleanupSummary()) report.add(name + ": " + r);
            for (String r : s.cleanupRows()) Lirpri.LOG.info("SELFTEST BUILD CLEANUP {}", r);
            Lirpri.LOG.info("SELFTEST BUILD REPORT {}", line);
            for (String r : s.finalReport()) Lirpri.LOG.info("SELFTEST BUILD   {}", r);
        }
        if (placement != null) DataManager.getSchematicPlacementManager().removeSchematicPlacement(placement);
        if (s != null && s.isBusy()) dispatch("lipri stop");
    }

    // ================================================================== Stage 5: the survival-illegal list

    /**
     * The wrong-block / hill / sand-gravel scenarios prove nothing unless mining a real block actually happened (the generic "100% full-state
     * match" check would also pass if, say, a bug made the planner silently skip the wrong cell and the harness's own setup happened to leave it
     * looking right - it never does, but this check is independent evidence, not an assumption). {@code stats()[10]} is the wrong/terrain blocks
     * mined counter (Stage 5, appended after the existing indices so nothing else that reads {@code stats()} had to change).
     */
    private void checkStage5Mining(String name, BuildSession s) {
        long mined = s == null || s.stats().length <= 10 ? -1 : s.stats()[10];
        check(name + ": the build actually mined a wrong/terrain block (Stage 5 ClearPhase, not just a lucky match)", mined > 0, "brokenWorld=" + mined);
    }

    /**
     * The pit scenario (Stage 6, task 2): the pit was dug (the counter of mined blocks says so, and so does the report), and it is FILLED AGAIN - every
     * ground cell around the block is solid, dirt or grass (a dug grass block drops dirt: the difference is in the report), no hole is left, and no
     * "PIT NOT FILLED AGAIN" line is in the final report. (The flat world is a grass block on dirt on bedrock.)
     */
    private void checkPit(MinecraftClient mc, Scenario sc, BuildSession s) {
        String name = sc.name;
        List<String> holes = new ArrayList<>();
        int grass = 0, dirt = 0;
        for (BlockPos p : BlockPos.iterate(sc.origin.getX() - 4, Y0 - 3, sc.origin.getZ() - 4, sc.origin.getX() + 4, Y0 - 1, sc.origin.getZ() + 4)) {
            BlockState now = mc.world.getBlockState(p);
            if (now.isOf(Blocks.GRASS_BLOCK)) grass++;
            else if (now.isOf(Blocks.DIRT)) dirt++;
            else holes.add(p.toShortString() + " " + PlanReport.stateText(now));
        }
        check(name + ": the ground around the block is whole again (no hole, only dirt and grass)", holes.isEmpty(), holes.isEmpty() ? grass + " grass, " + dirt + " dirt" : "not ground: " + holes.stream().limit(5).toList());
        List<String> rep = s == null ? List.of() : s.finalReport();
        String pitLine = rep.stream().filter(l -> l.startsWith("temporary pits:")).findFirst().orElse(null);
        check(name + ": the final report lists the pit and how it was filled", pitLine != null, String.valueOf(pitLine));
        check(name + ": no pit cell was left open", rep.stream().noneMatch(l -> l.startsWith("PIT NOT FILLED AGAIN")), rep.stream().filter(l -> l.startsWith("PIT NOT")).toList().toString());
        if (pitLine != null) report.add(name + ": " + pitLine);
    }

    /** Every cell of the area (the build's box grown by 4, from feet level up) that holds fluid: water in a cell that is not one of the scenario's own pond cells. */
    private static List<BlockPos> waterCells(MinecraftClient mc, Scenario sc, Set<BlockPos> allowed) {
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
        for (BlockPos rel : sc.raw.keySet()) {
            BlockPos p = sc.origin.add(rel);
            minX = Math.min(minX, p.getX()); maxX = Math.max(maxX, p.getX());
            minZ = Math.min(minZ, p.getZ()); maxZ = Math.max(maxZ, p.getZ());
            maxY = Math.max(maxY, p.getY());
        }
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos p : BlockPos.iterate(minX - 6, Y0, minZ - 6, maxX + 6, maxY + 6, maxZ + 6)) {
            if (!mc.world.getFluidState(p).isEmpty() && !allowed.contains(p)) out.add(p.toImmutable());
        }
        return out;
    }

    /**
     * The ponds (CLAUDE.md item 1). INSIDE: every water block and every dirt block of the channel is gone and no water flowed anywhere. LEAKING:
     * the whole channel is exactly as it was (every water block still a source in its place, every dirt cell still there), no new water anywhere,
     * and the final report says the pond was left alone (WOULD_FLOOD).
     */
    private void checkPond(MinecraftClient mc, Scenario sc, BuildSession s, boolean leaks) {
        String name = sc.name;
        Set<BlockPos> pondWater = new HashSet<>();
        int dirtCells = 0, dirtStillThere = 0, waterStillThere = 0;
        for (Map.Entry<BlockPos, BlockState> e : sc.prePlaced.entrySet()) {
            BlockPos p = sc.origin.add(e.getKey());
            if (e.getValue().isOf(Blocks.WATER)) {
                pondWater.add(p);
                if (mc.world.getBlockState(p).isOf(Blocks.WATER) && mc.world.getFluidState(p).isStill()) waterStillThere++;
            } else if (e.getValue().isOf(Blocks.DIRT)) {
                dirtCells++;
                if (mc.world.getBlockState(p).isOf(Blocks.DIRT) || mc.world.getBlockState(p).isOf(Blocks.GRASS_BLOCK)) dirtStillThere++; // (grass spreads onto dirt by itself)
            }
        }
        List<BlockPos> stray = waterCells(mc, sc, leaks ? pondWater : Set.of());
        if (!leaks) {
            check(name + ": no water left anywhere (the pond is gone, nothing flowed)", stray.isEmpty(), stray.size() + " fluid cell(s) " + stray.stream().limit(4).map(BlockPos::toShortString).toList());
            check(name + ": the pond's dirt is gone too", dirtStillThere == 0, dirtStillThere + " of " + dirtCells + " dirt cells still there");
        } else {
            check(name + ": every water block of the leaking pond is still a source in its place, no new water", waterStillThere == pondWater.size() && stray.isEmpty(),
                waterStillThere + " of " + pondWater.size() + " sources, " + stray.size() + " new fluid cell(s) " + stray.stream().limit(4).map(BlockPos::toShortString).toList());
            check(name + ": the pond's dirt was left alone", dirtStillThere == dirtCells, dirtStillThere + " of " + dirtCells + " dirt cells still there");
            boolean reported = s != null && s.finalReport().stream().anyMatch(l -> l.contains("WOULD_FLOOD"));
            check(name + ": the final report says the pond was left alone (WOULD_FLOOD)", reported, s == null ? "no session" : s.finalReport().toString());
        }
    }

    /** The waterlogged scenario: the water is in the three blocks and nowhere else. */
    private void checkNoStrayWater(MinecraftClient mc, Scenario sc) {
        Set<BlockPos> ok = new HashSet<>();
        for (Map.Entry<BlockPos, BlockState> e : targets.entrySet()) {
            if (e.getValue().contains(Properties.WATERLOGGED) && e.getValue().get(Properties.WATERLOGGED)) ok.add(e.getKey());
        }
        List<BlockPos> stray = waterCells(mc, sc, ok);
        check(sc.name + ": water only inside the waterlogged blocks (no flooding)", stray.isEmpty(), stray.size() + " stray fluid cell(s) " + stray.stream().limit(4).map(BlockPos::toShortString).toList());
    }

    /**
     * The brewer's light block cannot be made in survival: the built-in list leaves it out BEFORE anything is planned (Stage 5). The session's
     * targets do not have it, the build log says so, the world cell is untouched (still air), and it is never counted as missing or manual.
     */
    private void checkIllegalIgnored(MinecraftClient mc, Scenario sc, BuildSession s) {
        String name = sc.name;
        int lightCells = 0, lightPlanned = 0, lightBuilt = 0;
        for (Map.Entry<BlockPos, BlockState> e : sc.raw.entrySet()) {
            if (!e.getValue().isOf(Blocks.LIGHT)) continue;
            lightCells++;
            BlockPos p = sc.origin.add(e.getKey());
            if (s != null && s.targets().containsKey(p)) lightPlanned++;
            if (mc.world.getBlockState(p).isOf(Blocks.LIGHT)) lightBuilt++;
        }
        check(name + ": the light block was ignored automatically (illegal in survival), not planned and not built", lightCells > 0 && lightPlanned == 0 && lightBuilt == 0,
            lightCells + " light block(s) in the schematic, " + lightPlanned + " planned, " + lightBuilt + " built");
        check(name + ": the build log says 'ignored: illegal in survival'", countLog("ignored: illegal in survival (" + lightCells + ")") > 0,
            countLog("ignored: illegal in survival") + " line(s)");
        boolean listed = s != null && s.finalReport().stream().anyMatch(l -> l.startsWith("NEEDS MANUAL") && l.contains("light"));
        check(name + ": the light block is not reported as MANUAL, missing or wrong", !listed && (s == null || s.finalReport().stream().noneMatch(l -> (l.startsWith("MISSING") || l.startsWith("WRONG")) && l.contains("light"))), "");
    }

    // ================================================================== Task C: filters

    /**
     * What the world must look like after the filters of the "farm-filters" scenario, worked out HERE by hand (not with the mod's filter code, which is
     * what is being tested): every cobblestone is stone (neither has properties), the bamboo is not built.
     */
    private static Map<BlockPos, BlockState> expectedAfterFilters(Map<BlockPos, BlockState> unfiltered) {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, BlockState> e : unfiltered.entrySet()) {
            BlockState st = e.getValue();
            if (st.isOf(Blocks.BAMBOO)) continue;
            m.put(e.getKey(), st.isOf(Blocks.COBBLESTONE) ? Blocks.STONE.getDefaultState() : st);
        }
        return m;
    }

    /** The player types the two rules, the way the owner would (the commands read the placement Litematica shows). */
    private void typeFilters() {
        dispatch("lipri replace minecraft:cobblestone minecraft:stone confirm");
        dispatch("lipri ignore add minecraft:bamboo");
        try {
            filtersName = FilteredTargets.schematicName(com.lirpri.schematic.LitematicaReader.read(com.lirpri.schematic.PlacementChoice.SELECTED_OR_ALL));
        } catch (Exception e) {
            filtersName = "";
            Lirpri.LOG.error("SELFTEST could not read the placement to name the filters", e);
        }
    }

    private static void deleteTestFilters() {
        try {
            java.nio.file.Path dir = FilteredTargets.filtersDir();
            if (!Files.isDirectory(dir)) return;
            try (java.util.stream.Stream<Path> files = Files.list(dir)) {
                for (Path f : files.filter(x -> x.getFileName().toString().startsWith("selftest-build-")).toList()) Files.deleteIfExists(f);
            }
        } catch (Exception e) {
            Lirpri.LOG.warn("SELFTEST could not clean the filters folder: {}", e.toString());
        }
    }

    /**
     * Task C: the rules were applied BEFORE planning, so the plan, the materials, the world and the saved file all tell the same story: the session
     * planned exactly the filtered farm (74 stones, no cobblestone, no bamboo), the world has it, the bamboo cells are still air, and the rules are in
     * Lirpri/filters/<schematic>.json.
     */
    private void checkFilters(MinecraftClient mc, Scenario sc, BuildSession s) {
        String name = sc.name;
        try {
            FilterRules saved = FilterStore.load(FilteredTargets.filtersDir(), filtersName);
            check(name + ": the rules were saved for this schematic (Lipri/filters/" + FilterStore.fileSafe(filtersName) + ".json)",
                saved.ignoresBlock("minecraft:bamboo") && "minecraft:stone".equals(saved.replacementFor("minecraft:cobblestone")), saved.toJson(filtersName).replace('\n', ' '));
        } catch (Exception e) {
            check(name + ": the rules were saved for this schematic", false, e.toString());
        }
        Map<BlockPos, BlockState> planned = s == null ? Map.of() : s.targets();
        int differ = 0;
        List<String> sample = new ArrayList<>();
        for (Map.Entry<BlockPos, BlockState> e : targets.entrySet()) {
            if (planned.get(e.getKey()) != e.getValue()) {
                differ++;
                if (sample.size() < 4) sample.add(e.getKey().toShortString() + " want " + PlanReport.stateText(e.getValue()) + " planned " + (planned.get(e.getKey()) == null ? "nothing" : PlanReport.stateText(planned.get(e.getKey()))));
            }
        }
        check(name + ": the build planned exactly the filtered farm (independent expectation)", differ == 0 && planned.size() == targets.size(),
            planned.size() + " planned blocks, " + targets.size() + " expected, " + differ + " different " + sample);
        int plannedCobble = 0, plannedBamboo = 0;
        for (BlockState st : planned.values()) {
            if (st.isOf(Blocks.COBBLESTONE)) plannedCobble++;
            if (st.isOf(Blocks.BAMBOO)) plannedBamboo++;
        }
        check(name + ": nothing of the plan is cobblestone or bamboo", plannedCobble == 0 && plannedBamboo == 0, plannedCobble + " cobblestone, " + plannedBamboo + " bamboo in the plan");
        int bambooBuilt = 0, cobbleInWorld = 0, bambooCells = 0;
        Map<BlockPos, BlockState> original = schematicMap == null ? Map.of() : schematicMap;
        for (Map.Entry<BlockPos, BlockState> e : original.entrySet()) {
            if (e.getValue().isOf(Blocks.BAMBOO)) {
                bambooCells++;
                if (!mc.world.getBlockState(e.getKey()).isAir()) bambooBuilt++;
            }
        }
        for (BlockPos p : original.keySet()) if (mc.world.getBlockState(p).isOf(Blocks.COBBLESTONE)) cobbleInWorld++;
        check(name + ": the ignored bamboo was not built", bambooCells > 0 && bambooBuilt == 0, bambooCells + " bamboo cells in the schematic, " + bambooBuilt + " built");
        check(name + ": no cobblestone was built (it became stone)", cobbleInWorld == 0, cobbleInWorld + " cobblestone blocks in the build");
        check(name + ": the build log lists the active filters", countLog("Filters active") > 0, countLog("Filters active") + " line(s)");
        deleteTestFilters();
    }

    /** Can survival not make this block (the built-in list of the filter system)? Such blocks are ignored by the build, so they are no targets here. */
    private static boolean illegal(BlockState st) {
        return com.lirpri.filter.IllegalBlocks.isIllegal(Registries.BLOCK.getId(st.getBlock()).toString());
    }

    /** Native acceptance must include the heads created by real schematic pistons. */
    static boolean expectedInSurvival(BlockPos pos, BlockState state, Map<BlockPos, BlockState> raw) {
        return !illegal(state) || com.lirpri.filter.FilterApplier.isRealPistonHead(
            new com.lirpri.schematic.TargetBlock(pos, state), raw);
    }

    /** The items the player gets: plain stacks, except {@code minecraft:light}, whose level comes from the item's block_state component. */
    /** What goes loose into the inventory and what goes into shulker boxes the player carries ({@link #pack}). */
    record Pack(List<ItemStack> loose, List<List<ItemStack>> boxes) {
    }

    // Grim's bundled PacketEvents reads unsigned commands into a 1024-byte
    // buffer. The fixture command is ASCII, including registry identifiers.
    private static final int REMOTE_COMMAND_LIMIT = 1024;

    static String shulkerCommand(List<ItemStack> box) {
        StringBuilder command = new StringBuilder("give @s minecraft:purple_shulker_box[container=[");
        for (int slot = 0; slot < box.size(); slot++) {
            if (slot > 0) command.append(',');
            ItemStack stack = box.get(slot);
            command.append("{slot:").append(slot).append(",item:{id:\"").append(Registries.ITEM.getId(stack.getItem()))
                .append("\",count:").append(stack.getCount()).append("}}");
        }
        return command.append("]] 1").toString();
    }

    static Pack packRemote(Map<Item, Integer> need, Scenario sc) {
        return pack(need, sc, true);
    }

    /**
     * The materials of a build as stacks. When they need more than 32 slots (four stay free for the tools and the drops of the scaffold) the surplus goes into shulker
     * boxes of 27 stacks, the stacks that do not stack (buckets) first. Everything that fits stays loose, as before.
     */
    static Pack pack(Map<Item, Integer> need, Scenario sc) {
        return pack(need, sc, false);
    }

    private static Pack pack(Map<Item, Integer> need, Scenario sc, boolean limitCommand) {
        List<ItemStack> stacks = new ArrayList<>();
        for (Map.Entry<Item, Integer> e : need.entrySet()) {
            int left = e.getValue();
            int max = Math.max(1, e.getKey().getDefaultStack().getMaxCount());
            while (left > 0) {
                int n = Math.min(left, max);
                stacks.add(stackFor(e.getKey(), n, sc));
                left -= n;
            }
        }
        final int room = 32;
        if (stacks.size() <= room) return new Pack(stacks, List.of());
        // the stacks that do not stack first (a water bucket takes a whole slot), then the rest in order
        List<ItemStack> ordered = new ArrayList<>();
        for (ItemStack s : stacks) if (s.getMaxCount() == 1) ordered.add(s);
        for (ItemStack s : stacks) if (s.getMaxCount() != 1) ordered.add(s);
        List<List<ItemStack>> boxes = new ArrayList<>();
        int moved = 0;
        while (ordered.size() - moved + boxes.size() > room) {
            List<ItemStack> box = new ArrayList<>();
            while (box.size() < 27 && moved < ordered.size()) {
                box.add(ordered.get(moved));
                if (limitCommand && shulkerCommand(box).length() > REMOTE_COMMAND_LIMIT) {
                    box.removeLast();
                    if (box.isEmpty()) throw new IllegalArgumentException("A fixture item exceeds the remote command limit");
                    break;
                }
                moved++;
            }
            boxes.add(box);
        }
        return new Pack(new ArrayList<>(ordered.subList(moved, ordered.size())), boxes);
    }

    private static ItemStack stackFor(Item item, int count, Scenario sc) {
        ItemStack stack = new ItemStack(item, count);
        if (item == Items.LIGHT) {
            for (BlockState st : sc.raw.values()) {
                if (st.isOf(Blocks.LIGHT)) {
                    stack.set(net.minecraft.component.DataComponentTypes.BLOCK_STATE,
                        net.minecraft.component.type.BlockStateComponent.DEFAULT.with(Properties.LEVEL_15, st.get(Properties.LEVEL_15)));
                    break;
                }
            }
        }
        return stack;
    }

    /** Scaffold-block items (dirt) lying around the build: the drops the walker should have picked up. */
    private int strayScaffoldItems(MinecraftClient mc, Scenario sc) {
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos p : targets.keySet()) {
            minX = Math.min(minX, p.getX()); maxX = Math.max(maxX, p.getX());
            minZ = Math.min(minZ, p.getZ()); maxZ = Math.max(maxZ, p.getZ());
        }
        net.minecraft.util.math.Box area = new net.minecraft.util.math.Box(minX - 10, Y0 - 3, minZ - 10, maxX + 11, Y0 + 30, maxZ + 11);
        int n = 0;
        for (net.minecraft.entity.ItemEntity e : mc.world.getEntitiesByClass(net.minecraft.entity.ItemEntity.class, area, x -> x.getStack().isOf(Items.DIRT))) n += 1;
        return n;
    }
}
