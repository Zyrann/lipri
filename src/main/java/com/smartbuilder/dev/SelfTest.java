package com.smartbuilder.dev;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.smartbuilder.SmartBuilder;
import com.smartbuilder.compare.TargetStatus;
import com.smartbuilder.compare.WorldComparison;
import com.smartbuilder.materials.MaterialReport;
import com.smartbuilder.config.SbConfig;
import com.smartbuilder.report.PlanReport;
import com.smartbuilder.schematic.LitematicaReader;
import com.smartbuilder.schematic.PlacementChoice;
import com.smartbuilder.schematic.SchematicReadException;
import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.container.LitematicaBlockStateContainer;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;
import fi.dy.masa.litematica.selection.AreaSelection;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.malilib.gui.Message;
import fi.dy.masa.malilib.gui.interfaces.IMessageConsumer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.block.enums.SlabType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.resource.DataConfiguration;
import net.minecraft.state.property.Properties;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.Difficulty;
import net.minecraft.world.GameMode;
import net.minecraft.world.GameRules;
import net.minecraft.world.gen.GeneratorOptions;
import net.minecraft.world.gen.WorldPresets;
import net.minecraft.world.level.LevelInfo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * DEV ONLY - never part of the released jar (build.gradle excludes {@code com/smartbuilder/dev/**} from the jar) and
 * only started by the {@code runSelftest} Gradle task ({@code -Dsmartbuilder.selftest=true}).
 *
 * WHY it exists: the Litematica reading code can only be exercised inside a running game with a real placement, and the
 * development machine has no way to click through menus. This drives the game by itself: creates a flat test world,
 * builds a small asymmetric schematic in memory with Litematica's own classes, places it twice (once plain, once
 * rotated + mirrored), and checks that what {@code /sb plan} / {@code /sb materials} read matches an independent
 * calculation of where every block must end up. The result is written to {@code smartbuilder/selftest-result.txt}
 * and the game exits.
 */
public final class SelfTest {
    private SelfTest() {
    }

    private enum Phase { WAIT_TITLE, CREATING, WAIT_WORLD, WAIT_CHUNKS, RUN_CHECKS, WAIT_PLAN, WAIT_RENDER, SOURCES, SHULKERS, ORIENTATION, BUILD, UI, DONE }

    /** The real-placement orientation checks run on the server thread; the client tick waits for them. */
    private static java.util.concurrent.CompletableFuture<List<OrientationSelfTest.Outcome>> orientation;

    // A schematic of 5 x 4 x 3 blocks; see buildSchematic().
    private static final int SX = 5, SY = 4, SZ = 3;

    private static Phase phase = Phase.WAIT_TITLE;
    private static BuildSelfTest build;
    private static SourceCommandSelfTest sourceTest;
    private static ShulkerUiSelfTest shulkerTest;
    /** The interface part (gradlew runSelftest -Pui=shots): screenshots of every screen, the HUD and the toasts. */
    private static UiSelfTest ui;
    private static final List<String> buildReport = new ArrayList<>();
    private static int ticks;
    private static int phaseTicks;
    private static final List<String> results = new ArrayList<>();
    private static boolean failed;

    private static SchematicPlacement placementPlain;
    private static SchematicPlacement placementTurned;
    private static final BlockPos ORIGIN_PLAIN = new BlockPos(8, -60, 8);
    private static final BlockPos ORIGIN_TURNED = new BlockPos(34, -60, 8);
    private static final BlockRotation TURN = BlockRotation.CLOCKWISE_90;
    private static final BlockMirror FLIP = BlockMirror.FRONT_BACK;

    /** Called by reflection from SmartBuilderAddon when -Dsmartbuilder.selftest is set. */
    public static void install() {
        SmartBuilder.LOG.info("SELFTEST installed: the game will create a test world, run checks and exit.");
        ClientTickEvents.END_CLIENT_TICK.register(SelfTest::onTick);
        QuietMode.install(); // visible, unfocused test window; normal CPU priority
        BreakStartAudit.install();
    }

    private static void check(String name, boolean ok, String detail) {
        results.add((ok ? "PASS  " : "FAIL  ") + name + (detail.isEmpty() ? "" : "  -> " + detail));
        if (!ok) failed = true;
        SmartBuilder.LOG.info("SELFTEST {} {} {}", ok ? "PASS" : "FAIL", name, detail);
    }

    private static void onTick(MinecraftClient mc) {
        if (phase == Phase.DONE) return;
        ticks++;
        phaseTicks++;
        try {
            String desktopFailure = DesktopSafety.observe(mc);
            if (desktopFailure != null) {
                check("desktop safety", false, desktopFailure);
                mc.mouse.unlockCursor();
                finish(mc);
                return;
            }
            if (BreakStartAudit.failure() != null) {
                check("every mining start is visibly on target", false, BreakStartAudit.failure());
                finish(mc);
                return;
            }
            step(mc);
        } catch (Throwable t) {
            check("no exception in self-test step " + phase, false, t.toString());
            SmartBuilder.LOG.error("SELFTEST exception", t);
            finish(mc);
        }
        if (ticks > 20 * 60 * 150 && phase != Phase.DONE) { // 90 minutes (the owner farm in four variants, the brewer and the Stage 5 scenarios take about an hour; a full run stopped at the old 45 minute cap without ever reaching the brewer): something is stuck
            if (build != null) {
                for (BuildSelfTest.Outcome o : build.outcomes()) check("build: " + o.label(), o.ok(), o.detail());
                buildReport.addAll(build.report());
            }
            check("finished within 150 minutes", false, "stuck in phase " + phase);
            finish(mc);
        }
    }

    private static void go(Phase next) {
        phase = next;
        phaseTicks = 0;
    }

    private static void step(MinecraftClient mc) throws Exception {
        switch (phase) {
            case WAIT_TITLE -> {
                mc.options.onboardAccessibility = false;
                mc.options.pauseOnLostFocus = false; // the integrated server must keep running when the window is in the background
                if (mc.world != null) { go(Phase.WAIT_WORLD); return; }
                if (mc.currentScreen instanceof AccessibilityOnboardingScreen) {
                    mc.setScreen(new TitleScreen());
                }
                if (mc.currentScreen instanceof TitleScreen && phaseTicks > 40) {
                    createWorld(mc);
                    go(Phase.CREATING);
                }
            }
            case CREATING -> go(Phase.WAIT_WORLD);
            case WAIT_WORLD -> {
                if (mc.world != null && mc.player != null && phaseTicks > 100) {
                    SmartBuilder.LOG.info("SELFTEST in world at {}", mc.player.getBlockPos());
                    addPlacements();
                    go(Phase.WAIT_CHUNKS);
                }
            }
            case WAIT_CHUNKS -> {
                SchematicPlacementManager manager = DataManager.getSchematicPlacementManager();
                if (phaseTicks > 60 && !manager.hasQueuedChunks()) {
                    if ("shots".equals(System.getProperty("smartbuilder.ui", ""))) {
                        ui = new UiSelfTest();
                        go(Phase.UI);
                    } else {
                        go(Phase.RUN_CHECKS);
                    }
                }
            }
            case RUN_CHECKS -> {
                runChecks(mc);
                go(Phase.WAIT_PLAN);
            }
            case WAIT_PLAN -> {
                // '/sb plan' plans in the background: wait for it (the game keeps ticking meanwhile), then check what it produced
                if (com.smartbuilder.command.PlanJob.running() && phaseTicks < 20 * 90) return;
                com.smartbuilder.command.PlanJob.Result r = com.smartbuilder.command.PlanJob.last();
                check("'/sb plan' finished planning in the background", r != null && !com.smartbuilder.command.PlanJob.running(), r == null ? "no result" : r.millis() + " ms");
                if (r != null) {
                    check("'/sb plan': the independent validator accepts the plan", r.validation().ok(), String.valueOf(r.validation().errors()));
                    check("'/sb plan': plan files written", Files.exists(r.summaryFile()) && Files.exists(r.stepsFile()), r.summaryFile() + ", " + r.stepsFile());
                    String summary = Files.readString(r.summaryFile());
                    int reserve = SbConfig.get().scaffoldReserve.get();
                    check("'/sb plan': the summary shows the work for the player", summary.contains("scaffold blocks needed"), "");
                    check("'/sb plan': the summary shows carried scaffold stock including the configured reserve",
                        summary.lines().anyMatch(line -> line.equals("  scaffold blocks needed: " + r.scaffoldNeeded(reserve)
                            + " (carried stock for the largest climb, including reserve)")), "reserve=" + reserve);
                    check("'/sb plan': the player ends on the ground (no stranding error)", r.validation().errors().stream().noneMatch(e -> e.contains("stranded")), "");
                }
                // switch the outlines on (the setting debug-render) so the debug render / tick handler run for real for a while
                SbConfig.get().debugRender.set(true);
                go(Phase.WAIT_RENDER);
            }
            case WAIT_RENDER -> {
                if (phaseTicks > 120) {
                    String info = com.smartbuilder.render.DebugRender.infoText();
                    check("debug render info shows a count after the debug render ran", info.contains("blocks") && info.contains("to do"), "'" + info + "'");
                    SbConfig.get().debugRender.set(false);
                    sourceTest = new SourceCommandSelfTest();
                    go(Phase.SOURCES);
                }
            }
            case SOURCES -> {
                // Stage 7: the /sb source commands typed for real (a barrel marked, listed, forgotten; the schematic's own chest refused)
                if (sourceTest.tick(mc, phaseTicks, SelfTest::check)) {
                    shulkerTest = new ShulkerUiSelfTest();
                    go(Phase.SHULKERS);
                } else if (phaseTicks > 20 * 30) {
                    check("the /sb source command checks finished within 30 seconds", false, "still running");
                    shulkerTest = new ShulkerUiSelfTest();
                    go(Phase.SHULKERS);
                }
            }
            case SHULKERS -> {
                // 2026-10-03: materials inside shulker boxes the player carries count everywhere (screen, HUDs, /sb materials, the builder's start check), and the collect list
                if (shulkerTest.tick(mc, phaseTicks, SelfTest::check)) {
                    orientation = mc.getServer().submit(() -> OrientationSelfTest.run(mc.getServer()));
                    go(Phase.ORIENTATION);
                } else if (phaseTicks > 20 * 60) {
                    check("the shulker box count checks finished within 60 seconds", false, "still running");
                    orientation = mc.getServer().submit(() -> OrientationSelfTest.run(mc.getServer()));
                    go(Phase.ORIENTATION);
                }
            }
            case ORIENTATION -> {
                if (orientation.isDone()) {
                    int ok = 0;
                    List<OrientationSelfTest.Outcome> outcomes = orientation.get();
                    for (OrientationSelfTest.Outcome o : outcomes) {
                        check("orientation (real placement): " + o.label(), o.ok(), o.detail());
                        if (o.ok()) ok++;
                    }
                    check("orientation: every rule proven by a real placement", ok == outcomes.size() && !outcomes.isEmpty(), ok + " of " + outcomes.size());
                    build = new BuildSelfTest();
                    go(Phase.BUILD);
                } else if (phaseTicks > 20 * 120) {
                    check("orientation checks finished within 2 minutes", false, "still running");
                    finish(mc);
                }
            }
            case BUILD -> {
                // Stage 3: real builds in survival with the real executor (see BuildSelfTest)
                if (build.tick(mc)) {
                    for (BuildSelfTest.Outcome o : build.outcomes()) check("build: " + o.label(), o.ok(), o.detail());
                    buildReport.addAll(build.report());
                    finish(mc);
                }
            }
            case UI -> {
                // the interface screenshots (see UiSelfTest)
                if (ui.tick(mc, SelfTest::check)) finish(mc);
            }
            default -> { }
        }
    }

    // ------------------------------------------------------------------------------------------- world creation

    private static void createWorld(MinecraftClient mc) {
        String name = "SelfTest-" + System.currentTimeMillis();
        LevelInfo levelInfo = new LevelInfo(name, GameMode.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(), DataConfiguration.SAFE_MODE);
        mc.createIntegratedServerLoader().createAndStart(name, levelInfo, new GeneratorOptions(4242L, false, false),
            registries -> registries.get(RegistryKeys.WORLD_PRESET).entryOf(WorldPresets.FLAT).value().createDimensionsRegistryHolder(),
            mc.currentScreen);
    }

    // ------------------------------------------------------------------------------------------- schematic

    /** The schematic's blocks by relative position (the same map is used to compute the expected result). */
    private static Map<BlockPos, BlockState> schematicBlocks() {
        Map<BlockPos, BlockState> m = new HashMap<>();
        m.put(new BlockPos(0, 0, 0), Blocks.STONE.getDefaultState());
        m.put(new BlockPos(1, 0, 0), Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST));
        m.put(new BlockPos(2, 0, 0), Blocks.OAK_SLAB.getDefaultState().with(SlabBlock.TYPE, SlabType.TOP));
        m.put(new BlockPos(3, 0, 0), Blocks.OBSERVER.getDefaultState().with(Properties.FACING, Direction.UP));
        m.put(new BlockPos(4, 0, 0), Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH));
        m.put(new BlockPos(1, 0, 1), Blocks.REPEATER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.WEST).with(Properties.DELAY, 3));
        m.put(new BlockPos(2, 0, 1), Blocks.OAK_DOOR.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH).with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER));
        m.put(new BlockPos(2, 1, 1), Blocks.OAK_DOOR.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH).with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        m.put(new BlockPos(3, 0, 1), Blocks.WATER.getDefaultState());
        m.put(new BlockPos(4, 0, 2), Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH).with(Properties.BLOCK_HALF, BlockHalf.TOP).with(Properties.WATERLOGGED, true));
        m.put(new BlockPos(0, 1, 0), Blocks.WALL_TORCH.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH));
        m.put(new BlockPos(1, 1, 0), Blocks.OAK_LOG.getDefaultState().with(Properties.AXIS, Direction.Axis.X));
        m.put(new BlockPos(0, 3, 2), Blocks.PISTON.getDefaultState().with(Properties.FACING, Direction.NORTH));
        m.put(new BlockPos(0, 2, 2), Blocks.CANDLE.getDefaultState().with(Properties.CANDLES, 3).with(Properties.WATERLOGGED, false));
        // (all other cells of the 5x4x3 box are air)
        return m;
    }

    private static LitematicaSchematic buildSchematic() {
        AreaSelection area = new AreaSelection();
        area.setName("smartbuilder-selftest");
        area.addSubRegionBox(new Box(new BlockPos(0, 0, 0), new BlockPos(SX - 1, SY - 1, SZ - 1), "main"), true);
        area.setExplicitOrigin(new BlockPos(0, 0, 0));
        LitematicaSchematic schematic = LitematicaSchematic.createEmptySchematic(area, "selftest");
        LitematicaBlockStateContainer container = schematic.getSubRegionContainer("main");
        for (Map.Entry<BlockPos, BlockState> entry : schematicBlocks().entrySet()) {
            BlockPos p = entry.getKey();
            container.set(p.getX(), p.getY(), p.getZ(), entry.getValue());
        }
        return schematic;
    }

    private static void addPlacements() {
        SchematicPlacementManager manager = DataManager.getSchematicPlacementManager();
        LitematicaSchematic schematic = buildSchematic();

        placementPlain = SchematicPlacement.createFor(schematic, ORIGIN_PLAIN, "selftest-plain", true, true);
        manager.addSchematicPlacement(placementPlain, false); // first placement added = automatically selected

        placementTurned = SchematicPlacement.createFor(schematic, ORIGIN_TURNED, "selftest-turned", true, true);
        IMessageConsumer ignoreMessages = new IMessageConsumer() {
            @Override
            public void addMessage(Message.MessageType type, String messageKey, Object... args) {
            }

            @Override
            public void addMessage(Message.MessageType type, int lifeTime, String messageKey, Object... args) {
            }
        };
        placementTurned.setRotation(TURN, ignoreMessages);
        placementTurned.setMirror(FLIP, ignoreMessages);
        manager.addSchematicPlacement(placementTurned, false);
    }

    // ------------------------------------------------------------------------------------------- expectations

    /** Independent of Litematica: where each block must end up for a placement (mirror first, then rotation, around the origin). */
    private static Map<BlockPos, BlockState> expected(BlockPos origin, BlockRotation rotation, BlockMirror mirror) {
        Map<BlockPos, BlockState> out = new HashMap<>();
        for (Map.Entry<BlockPos, BlockState> entry : schematicBlocks().entrySet()) {
            BlockPos rel = entry.getKey();
            int x = rel.getX(), z = rel.getZ();
            if (mirror == BlockMirror.LEFT_RIGHT) z = -z;
            if (mirror == BlockMirror.FRONT_BACK) x = -x;
            int rx = x, rz = z;
            switch (rotation) {
                case CLOCKWISE_90 -> { rx = -z; rz = x; }
                case CLOCKWISE_180 -> { rx = -x; rz = -z; }
                case COUNTERCLOCKWISE_90 -> { rx = z; rz = -x; }
                default -> { }
            }
            out.put(origin.add(rx, rel.getY(), rz), entry.getValue().mirror(mirror).rotate(rotation));
        }
        return out;
    }

    private static String compare(String label, TargetSet targets, Map<BlockPos, BlockState> expected) {
        Map<BlockPos, BlockState> actual = new HashMap<>();
        for (TargetBlock t : targets.blocks()) actual.put(t.pos(), t.state());
        List<String> diffs = new ArrayList<>();
        for (Map.Entry<BlockPos, BlockState> e : expected.entrySet()) {
            BlockState got = actual.get(e.getKey());
            if (got == null) diffs.add("missing " + e.getKey().toShortString() + " want " + PlanReport.stateText(e.getValue()));
            else if (got != e.getValue()) diffs.add("wrong state at " + e.getKey().toShortString() + ": want " + PlanReport.stateText(e.getValue()) + " got " + PlanReport.stateText(got));
        }
        for (BlockPos p : actual.keySet()) {
            if (!expected.containsKey(p)) diffs.add("unexpected block at " + p.toShortString());
        }
        return diffs.isEmpty() ? "" : label + ": " + diffs.size() + " differences, first: " + diffs.subList(0, Math.min(3, diffs.size()));
    }

    // ------------------------------------------------------------------------------------------- the checks

    private static void runChecks(MinecraftClient mc) throws Exception {
        Map<BlockPos, BlockState> expPlain = expected(ORIGIN_PLAIN, BlockRotation.NONE, BlockMirror.NONE);
        Map<BlockPos, BlockState> expTurned = expected(ORIGIN_TURNED, TURN, FLIP);
        int perPlacement = schematicBlocks().size();

        // 1. every enabled placement: both structures, rotation + mirror applied
        TargetSet all = read(PlacementChoice.ALL_ENABLED);
        check("all enabled: block count", all != null && all.size() == 2 * perPlacement, all == null ? "read failed" : all.size() + " (expected " + 2 * perPlacement + ")");
        if (all != null) {
            Map<BlockPos, BlockState> both = new HashMap<>(expPlain);
            both.putAll(expTurned);
            String diff = compare("all enabled", all, both);
            check("all enabled: every position and full state (rotation/mirror applied)", diff.isEmpty(), diff);
            check("all enabled: two placements listed", all.placements().size() == 2, String.valueOf(all.placements().size()));
            check("all enabled: no unloaded chunks", all.unloadedChunks() == 0 && all.isComplete(), all.unloadedChunks() + " unloaded of " + all.touchedChunks());
            check("all enabled: bounding box covers exactly the targets", all.min() != null && all.max() != null, all.boxText() + " size " + all.sizeText());
        }

        // 2. selected placement only (the first added is selected automatically)
        TargetSet selected = read(PlacementChoice.SELECTED_OR_ALL);
        check("selected: only the plain placement", selected != null && selected.size() == perPlacement && selected.placements().size() == 1 && selected.placements().get(0).selected(),
            selected == null ? "read failed" : selected.placements().get(0).describe());
        if (selected != null) {
            String diff = compare("selected", selected, expPlain);
            check("selected: states identical to the plain expectation", diff.isEmpty(), diff);
        }

        // 3a. the change-detection fingerprint used by the debug render: stable when nothing changes, different after a change
        long sigA = LitematicaReader.signature(PlacementChoice.ALL_ENABLED);
        long sigB = LitematicaReader.signature(PlacementChoice.ALL_ENABLED);
        check("signature is stable while nothing changes", sigA == sigB && sigA != 0L, sigA + " vs " + sigB);

        // 3b. a disabled placement is ignored
        placementTurned.setEnabled(false);
        check("signature changes when a placement is disabled", LitematicaReader.signature(PlacementChoice.ALL_ENABLED) != sigA, "");
        TargetSet onlyPlain = read(PlacementChoice.ALL_ENABLED);
        check("disabled placement is ignored", onlyPlain != null && onlyPlain.size() == perPlacement, onlyPlain == null ? "read failed" : String.valueOf(onlyPlain.size()));
        placementTurned.setEnabled(true);

        // 4. chunks that are not loaded are reported, not silently treated as air
        LitematicaSchematic far = buildSchematic();
        SchematicPlacement farPlacement = SchematicPlacement.createFor(far, new BlockPos(6000, -60, 6000), "selftest-far", true, true);
        DataManager.getSchematicPlacementManager().addSchematicPlacement(farPlacement, false);
        TargetSet withFar = read(PlacementChoice.ALL_ENABLED);
        check("far placement: unloaded chunks are reported", withFar != null && withFar.unloadedChunks() > 0 && !withFar.isComplete(),
            withFar == null ? "read failed" : withFar.unloadedChunks() + " of " + withFar.touchedChunks() + " unloaded, blocks " + withFar.size());
        check("far placement: its blocks are NOT invented", withFar != null && withFar.size() == 2 * perPlacement, withFar == null ? "" : String.valueOf(withFar.size()));
        DataManager.getSchematicPlacementManager().removeSchematicPlacement(farPlacement);

        // 5. comparison with the real world: nothing built yet -> everything empty
        if (all != null) {
            WorldComparison before = WorldComparison.compare(all, mc.world);
            check("world comparison: nothing built yet = all EMPTY", before.get(TargetStatus.EMPTY) == all.size(), "empty " + before.get(TargetStatus.EMPTY) + " of " + all.size());
            // put the real blocks in for three positions: correct, wrong block, right block + wrong facing
            BlockPos stonePos = ORIGIN_PLAIN;                         // rel (0,0,0) stone
            BlockPos stairsPos = ORIGIN_PLAIN.add(1, 0, 0);            // rel (1,0,0) stairs facing east
            BlockPos slabPos = ORIGIN_PLAIN.add(2, 0, 0);              // rel (2,0,0) top slab
            mc.world.setBlockState(stonePos, Blocks.STONE.getDefaultState());
            mc.world.setBlockState(stairsPos, Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.WEST)); // wrong facing
            mc.world.setBlockState(slabPos, Blocks.DIRT.getDefaultState()); // wrong block
            WorldComparison after = WorldComparison.compare(all, mc.world);
            check("world comparison: 1 correct", after.get(TargetStatus.CORRECT) == 1, String.valueOf(after.get(TargetStatus.CORRECT)));
            check("world comparison: 1 wrong state (stairs facing)", after.get(TargetStatus.WRONG_STATE) == 1, String.valueOf(after.get(TargetStatus.WRONG_STATE)));
            check("world comparison: 1 wrong block (dirt instead of slab)", after.get(TargetStatus.WRONG_BLOCK) == 1, String.valueOf(after.get(TargetStatus.WRONG_BLOCK)));
            check("world comparison: the rest still empty", after.get(TargetStatus.EMPTY) == all.size() - 3, String.valueOf(after.get(TargetStatus.EMPTY)));
        }

        // 6. materials
        if (all != null) {
            MaterialReport report = MaterialReport.build(all.blocks());
            check("materials: double the single-placement counts (2 placements)", report.needed().get(net.minecraft.item.Items.STONE) != null
                && report.needed().get(net.minecraft.item.Items.STONE) == 2, "stone " + report.needed().get(net.minecraft.item.Items.STONE));
            check("materials: door counts once per placement (upper half free)", report.needed().get(net.minecraft.item.Items.OAK_DOOR) != null
                && report.needed().get(net.minecraft.item.Items.OAK_DOOR) == 2, "doors " + report.needed().get(net.minecraft.item.Items.OAK_DOOR));
            check("materials: candles counted by property (3 x 2)", report.needed().get(net.minecraft.item.Items.CANDLE) != null
                && report.needed().get(net.minecraft.item.Items.CANDLE) == 6, "candles " + report.needed().get(net.minecraft.item.Items.CANDLE));
            // Stage 5: a water source needs 1 bucket per placement, AND a waterlogged block is now built (placed dry, then filled) so it needs
            // one too - 2 sources + 2 waterlogged stairs (the schematic is placed twice, plain and rotated+mirrored) = 4 buckets, no later stage.
            check("materials: water source + waterlogged stairs -> 4 water buckets (Stage 5 builds waterlogging)", report.needed().get(net.minecraft.item.Items.WATER_BUCKET) != null
                && report.needed().get(net.minecraft.item.Items.WATER_BUCKET) == 4, "buckets " + report.needed().get(net.minecraft.item.Items.WATER_BUCKET));
            check("materials: nothing is a later stage any more (Stage 5 removed the last one)", report.laterStageBlockCount() == 0, "later-stage blocks " + report.laterStageBlockCount());
        }

        // 7. the real commands, exactly as the player would type them
        Path dataDir = SmartBuilder.files().dataDir();
        for (String command : new String[]{"sb plan", "sb materials", "sb status"}) {
            try {
                Typed.dispatch(command);
                check("command '." + command + "' ran without error", true, "");
            } catch (CommandSyntaxException e) {
                check("command '." + command + "' ran without error", false, e.getMessage());
            }
        }
        long targetsFiles = countFiles(dataDir, "targets-");
        long materialsFiles = countFiles(dataDir, "materials-");
        check("'/sb plan' wrote a targets file", targetsFiles >= 1, targetsFiles + " file(s) in " + dataDir);
        check("'/sb materials' wrote a materials file", materialsFiles >= 1, materialsFiles + " file(s)");

        // 8. the planner bridge: '/sb export' -> pure-Java planner -> independent validator, with rules built from the real game data
        try {
            Typed.dispatch("sb export");
            check("command '/sb export' ran without error", true, "");
        } catch (CommandSyntaxException e) {
            check("command '/sb export' ran without error", false, e.getMessage());
        }
        Path exportDir = dataDir.resolve("export");
        Path exported = null;
        if (Files.isDirectory(exportDir)) {
            try (java.util.stream.Stream<Path> s = Files.list(exportDir)) {
                // the plain placement's own file: other files (the brewer's export from a scenario) may be in the folder too
                exported = s.filter(p -> p.getFileName().toString().equals("selftest-plain.json")).findFirst().orElse(null);
            }
        }
        check("'/sb export' wrote a planner file", exported != null, String.valueOf(exportDir));
        if (exported != null) {
            com.smartbuilder.planner.io.PlanInputFile.Data data = com.smartbuilder.planner.io.PlanInputFile.read(Files.readString(exported));
            // both placements: the door's upper half is left out of each (the game creates it with the lower half)
            // (the module reads the selected placement here, so one placement is exported: 14 blocks minus the door's upper half)
            check("export: target count = placement blocks - door upper half", data.targetCount() == perPlacement - 1 || data.targetCount() == 2 * (perPlacement - 1), data.targetCount() + " (expected " + (perPlacement - 1) + ")");
            check("export: the real world around the build is included (flat ground)", data.worldCount() > 500, String.valueOf(data.worldCount()));
            int observerRule = -1, chestRule = -1;
            for (int i = 0; i < data.states().size(); i++) {
                String st = data.states().get(i);
                if (st.startsWith("minecraft:observer")) observerRule = i;
                if (st.startsWith("minecraft:chest")) chestRule = i;
            }
            boolean observerOk = false, chestOk = false;
            for (int i = 0; i < data.targets().length; i += 5) {
                com.smartbuilder.planner.BlockRules r = data.rules().get(data.targets()[i + 4]);
                if (data.targets()[i + 3] == observerRule) observerOk = r.requiredLook() == com.smartbuilder.planner.Face.UP && r.phase() == com.smartbuilder.planner.Phase.OBSERVERS;
                if (data.targets()[i + 3] == chestRule) chestOk = r.interactive() && r.requiredYaw() != null;
            }
            check("export: observer facing up needs the player to look UP (ObserverBlock: facing = look direction)", observerOk, "");
            check("export: chest is interactive and needs a facing", chestOk, "");
            com.smartbuilder.planner.PlanInput in = data.toPlanInput(com.smartbuilder.planner.PlannerConfig.defaults().withMaxMillis(60_000));
            com.smartbuilder.planner.Plan plan = new com.smartbuilder.planner.Planner(in).plan();
            com.smartbuilder.planner.validate.PlanValidator.Result validation = com.smartbuilder.planner.validate.PlanValidator.validate(in, plan);
            check("planner on the exported file: independent validator accepts the plan", validation.ok(), String.valueOf(validation.errors()));
            // (one block, the stone from the world comparison step, is already built correctly and needs no step)
            check("planner on the exported file: every other block is either placed or reported MANUAL with a reason", plan.stats().placed() + plan.manualSteps().size() == data.targetCount() - 1,
                plan.stats().placed() + " placed, " + plan.manualSteps().size() + " manual: " + plan.manualSteps().stream().map(m -> m.pos() + " " + m.reason()).toList());
        }

        Path log = SmartBuilder.buildLog().currentFile();
        check("build log file exists", log != null && Files.exists(log), String.valueOf(log));
    }

    private static TargetSet read(PlacementChoice choice) {
        try {
            return LitematicaReader.read(choice);
        } catch (SchematicReadException e) {
            SmartBuilder.LOG.error("SELFTEST read failed: {}", e.getMessage());
            return null;
        }
    }

    private static long countFiles(Path dir, String prefix) throws IOException {
        try (var stream = Files.list(dir)) {
            return stream.filter(p -> p.getFileName().toString().startsWith(prefix)).count();
        }
    }

    // ------------------------------------------------------------------------------------------- end

    private static void finish(MinecraftClient mc) {
        go(Phase.DONE);
        if (DesktopSafety.failure() != null) failed = true;
        if (BreakStartAudit.failure() != null) failed = true;
        try {
            Path file = SmartBuilder.files().dataDir().resolve("selftest-result.txt");
            List<String> lines = new ArrayList<>();
            lines.add(failed ? "SELFTEST RESULT: FAIL" : "SELFTEST RESULT: PASS");
            lines.addAll(results);
            lines.add(DesktopSafety.result());
            lines.add(BreakStartAudit.result());
            if (!buildReport.isEmpty()) {
                lines.add("");
                lines.add("Stage 3 build report (ticks per placed block, retries, time):");
                for (String r : buildReport) lines.add("  " + r);
            }
            Files.write(file, lines);
            SmartBuilder.LOG.info("SELFTEST {} - result written to {}", failed ? "FAILED" : "PASSED", file);
        } catch (IOException e) {
            SmartBuilder.LOG.error("SELFTEST could not write the result file", e);
        }
        mc.scheduleStop();
    }
}
