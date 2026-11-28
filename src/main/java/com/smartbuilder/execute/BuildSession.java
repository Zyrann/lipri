package com.smartbuilder.execute;

import com.smartbuilder.SmartBuilder;
import com.smartbuilder.command.PlanJob;
import com.smartbuilder.export.PlanExporter;
import com.smartbuilder.log.BuildLog;
import com.smartbuilder.materials.BlockMaterials;
import com.smartbuilder.materials.InventoryCounter;
import com.smartbuilder.materials.MaterialMapper;
import com.smartbuilder.config.SbConfig;
import com.smartbuilder.planner.Grid;
import com.smartbuilder.planner.Phase;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.PlanMetrics;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.io.PlanText;
import com.smartbuilder.report.PlanReport;
import com.smartbuilder.schematic.LitematicaReader;
import com.smartbuilder.schematic.SchematicReadException;
import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import com.smartbuilder.watch.LeftItem;
import com.smartbuilder.watch.LeftReport;
import com.smartbuilder.watch.SpeedMeter;
import com.smartbuilder.watch.StrikeLedger;
import com.smartbuilder.watch.StuckKind;
import com.smartbuilder.watch.StuckWatchdog;
import com.smartbuilder.watch.SweepControl;
import com.smartbuilder.config.Rgba;
import com.smartbuilder.config.ShapeMode;
import com.smartbuilder.event.Ev;
import com.smartbuilder.render.Boxes;
import com.smartbuilder.ui.Chat;
import net.minecraft.network.packet.Packet;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.command.argument.BlockArgumentParser;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * One build ({@code /sb start} ... done): plans in the background, checks materials, then carries out the plan one action at a
 * time, every tick, with the safety rules of Stage 3.
 *
 * <p>The ONE rule it lives by: the world is the truth, the plan only an order of work. Before every click the action re-solves from
 * the real player; after every click the server's answer is compared with the full target state; every 10 ticks the blocks already
 * done, the scaffold and the cells still to fill are compared with what the plan expects. Any difference - a block appeared or
 * vanished, sand fell, water flowed, the player left his pillar - pauses the work, re-reads the world and PLANS AGAIN from the real
 * situation (validated by the independent checker like every plan). A resume after a relog always re-plans: the saved step index is
 * never trusted.
 *
 * <p>Safety: the build pauses at once when the player takes damage, falls more than 3 blocks, opens a screen (chat, inventory), the
 * window loses focus (setting), or the connection ends. Only this build's own scaffold blocks are ever broken.
 */
public final class BuildSession {
    public enum Mode { PLANNING, RUNNING, PAUSED, REPLANNING, DONE, FAILED, STOPPED }

    /** Re-plans in a row without a single completed step before the build gives up (never loops silently). */
    private static final int MAX_REPLANS_WITHOUT_PROGRESS = 4;
    private static final String PREFIX = "SmartBuilder";
    /** Farther than this (blocks, horizontally) from the build: walk there before planning. */
    static final double APPROACH_DISTANCE = 14;
    /** ... to a spot this close to the build's box. */
    static final int APPROACH_RADIUS = 5;

    private static BuildSession current;

    private final MinecraftClient mc = MinecraftClient.getInstance();
    private final SbConfig module;
    private final BuildLog log = SmartBuilder.buildLog();
    private final Acks acks = new Acks();
    private final ExecSettings settings;
    private final ExecContext ctx;

    private Mode mode = Mode.PLANNING;
    private boolean stepMode;
    private String reason = "";
    private String waiting;
    private StandHint hintNow;
    private boolean planRequested;
    /** Walking to the build before planning (see {@link #approachOrPlan}). */
    private boolean approaching;
    /** The walk in progress is the way DOWN from high up (see {@link #startDescent}); {@code descents} counts them, {@code cleanupOnly} asks for a cleanup-only plan. */
    private boolean descending, cleanupOnly;
    /** Blocks the executor could not click although a plan did: the next plans treat them as not clickable (see {@link Action#failedNeighbour}). */
    private final Set<BlockPos> unclickable = new HashSet<>();
    /** Scaffold blocks the executor could not click from the stand a plan broke them from: the next plans break them from another stand. */
    private final List<com.smartbuilder.planner.BreakVeto> breakVetoes = new ArrayList<>();
    private final List<com.smartbuilder.planner.MoveVeto> moveVetoes = new ArrayList<>();
    private String stopAfterScaffoldCleanup;
    /** Self-test only: the first plan made from high up is rejected as if the independent check had failed (the descent is then exercised). */
    public static volatile boolean testRejectPlanFromHigh;
    /**
     * Self-test only (Stage 6): while the current action works on this cell the action is NOT ticked - a hang - until the stuck watchdog has tripped
     * {@link #testHangTrips} times on it. Proves the watchdog, the three strikes, the give-up and the sweep's second chance on one deterministic block.
     */
    public static volatile BlockPos testHangAt;
    public static volatile int testHangTrips;
    private int descents;
    private boolean needsReplan;
    /** The interface: the "build started" toast is shown once per build (re-plans do not repeat it). */
    private boolean uiStarted;
    /** The SmartBuilder screen paused this build and wants it back when it closes (see {@link #pauseForMenu}). */
    private boolean menuPaused;
    /** The pause / resume in progress was made by the menu: no chat line, no toast. */
    private boolean quiet;
    static final String MENU_REASON = "SmartBuilder menu open";

    private TargetSet targetSet;
    private String key = "";
    private final Progress.Checkpointer progressCheckpoint = new Progress.Checkpointer();
    private String name = "build";
    private final Map<BlockPos, BlockState> targets = new LinkedHashMap<>();
    private final Map<String, BlockState> stateByName = new HashMap<>();
    /** Targets nobody can build in survival (no item form, creative-only): never planned, listed in the final report (position -> reason). */
    private final Map<BlockPos, String> needsManual = new LinkedHashMap<>();
    private Plan plan;
    private PlanJob.Result planResult;
    private int stepIndex;
    private int finalPowerStep = Integer.MAX_VALUE;
    private final ArrayDeque<Action> finishQueue = new ArrayDeque<>();
    private final Map<BlockPos, StandHint> leverPlacementStands = new HashMap<>();
    /** Stage 6: the temporary pits of the plan (what was dug, what goes back, what came back as another block). */
    private final PitLedger pits = new PitLedger();
    private Action action;
    private final Set<BlockPos> temps = new LinkedHashSet<>();
    /** Cells the plan still fills, with what was there when it was made (something else appearing there = re-plan). */
    private final Map<BlockPos, BlockState> remaining = new HashMap<>();
    /** Stage 5: cells this plan was required to empty ("Clear area"), checked again at the very end. */
    private final Set<BlockPos> clearCells = new HashSet<>();
    /** Target cells already right (placed by us or found right). */
    private final Set<BlockPos> done = new HashSet<>();
    /** Walks in a row that failed (no way, spot cannot be stood on): after 3 the build pauses with MOVE_STUCK. */
    private int walkFailures;
    /** The end-of-build sweep for dropped scaffold blocks has been queued (once per plan). */
    private boolean sweepQueued;
    private boolean scaffoldPreflightPickup, scaffoldBudgetPickupTried;
    private final ScaffoldRecovery scaffoldRecovery = new ScaffoldRecovery();
    private ScaffoldRecovery.Partial partialScaffold;
    private Set<Pos> scaffoldAccess = Set.of();
    private boolean scaffoldRecoveryPickup, scaffoldContinuation, stockCleanupPlan;
    private final Map<BlockPos, Block> repairBreaks = new LinkedHashMap<>();


    // safety edges
    private boolean screenWasOpen, focusWasLost;
    private float lastHealth = -1;
    private BlockPos prevFloor;

    // statistics
    private long runningTicks, activeTicks;
    private int placed, broken, brokenWorld, jumps, followUps, totalRetries, replans, stepsDone;
    private final long startMillis = System.currentTimeMillis();
    private int progressRight, progressTotal;
    private String lastWaitLogged = "";
    private List<String> finalReport = List.of();

    // ---- Stage 6: the stuck watchdog, three strikes, the verification sweep, the measured speed and the end report
    /** Trips when no block of the build was placed or mined for the setting's number of seconds (ticks of a RUNNING build only). */
    private StuckWatchdog watchdog;
    /** "Never retry the same failing action more than 3 times": strikes per block (position + state), kept across re-plans, pauses and relogs of this session. */
    private final StrikeLedger strikes = new StrikeLedger();
    private final SweepControl sweepControl = new SweepControl();
    private final SpeedMeter speed = new SpeedMeter();
    /** Where the ticks of taking the scaffold down went (the timing table in the final report and the self-test result). */
    private final CleanupClock cleanup = new CleanupClock();
    /** Stage 7: restocking from containers and shulker boxes (what the plan places, which containers there are, when to go). */
    private final Restocker restocker;
    /** A restock trip is wanted: the session goes at the next good moment (set at the start of a build, by a missing item, by the lookahead). */
    private boolean tripRequested;
    private String tripReason = "";
    /** Trips made because the build STARTED lacking something, and trips made because an action ran out of an item (loop guards). */
    private int startTrips, missingItemTrips;
    /** The cells of every block of the placement (ignored ones too): no container among them is ever opened. */
    private final Set<BlockPos> schematicCells = new HashSet<>();
    /** Shulker boxes an earlier run of the builder left standing in the world (the ledger): picked up before anything else. */
    private boolean recoveryChecked;
    /** A block of the schematic given up after three strikes: not planned again in this build, except ONCE more by the final sweep. */
    private final Map<BlockPos, GivenUp> givenUp = new LinkedHashMap<>();
    /** Cells that are no target (scaffold that cannot be taken down, terrain that cannot be mined, a pit that cannot be filled) given up the same way. */
    private final Map<BlockPos, GivenUp> givenUpOther = new LinkedHashMap<>();
    private boolean givenUpRetried;
    private boolean watchdogAbandonedTarget;
    /** Per plan step: how many steps from there on place a block of the build, mine a block of the world or fill a pit (the watchdog only counts while some are left). */
    private int[] hardLeftFrom = new int[1];
    /** What the HUD shows as the stuck reason: the latest strike, until a block is placed again. */
    private StuckInfo stuck;
    /** The build waits for an item the player took out of the inventory (or never had): it goes on by itself when the item is back. */
    private AwaitingItem awaiting;
    private WaterRefillSites.Search waterSearch;
    private WaterRefillSites.Site refillSite;
    private boolean planAfterPoolRefill;
    private PlanJob.Result waterSearchPlan;
    private boolean waterSearchAttempted;
    private Action afterWaterRefill;
    private OwnedWaterPool waterPool;
    private final Map<BlockPos, BlockState> outsideSeals = new LinkedHashMap<>();
    private PlanJob.Result sealConfirmationPlan;

    public static List<String> pendingSealCells() {
        return current == null || current.sealConfirmationPlan == null ? List.of()
            : current.outsideSeals.entrySet().stream().map(e -> e.getKey().toShortString() + ": " + e.getValue().getBlock().getName().getString()).toList();
    }

    public static void confirmFluidSeal() {
        BuildSession s = current;
        if (s == null || s.sealConfirmationPlan == null) {
            Chat.say(Chat.Level.INFO, "There is no outside fluid seal waiting for confirmation.");
            return;
        }
        PlanJob.Result accepted = s.sealConfirmationPlan;
        s.sealConfirmationPlan = null;
        s.mode = Mode.PLANNING;
        s.reason = "Outside fluid seal confirmed";
        s.log.info("FLUID SEAL CONFIRMED: " + s.outsideSeals.keySet());
        s.onPlanned(accepted);
    }
    public Set<BlockPos> outsideSealCells() { return Set.copyOf(outsideSeals.keySet()); }

    /** Extra permanent cells share the reports' item count without becoming schematic progress. */
    public static Map<Item, Integer> outsideSealMaterials(BlockPos min, BlockPos max) {
        BuildSession s = current;
        if (s == null || s.mc.world == null || s.targetSet == null || min == null || max == null
            || s.mode == Mode.STOPPED || !s.insideBuildBox(min) || !s.insideBuildBox(max)) return Map.of();
        Map<Item, Integer> extras = new LinkedHashMap<>();
        for (var seal : s.outsideSeals.entrySet()) {
            if (StateMatch.finalDifference(seal.getValue(), s.mc.world.getBlockState(seal.getKey())) == null) continue;
            for (var need : MaterialMapper.forState(seal.getValue()).items()) extras.merge(need.item(), need.count(), Integer::sum);
        }
        return extras;
    }
    /** Strikes of kind SERVER_REJECTED over the whole build: a server that rejects everything is not hammered for ever. */
    private int serverRejected;
    private List<LeftItem> leftItems = List.of();
    private Path leftReportFile;
    /** Open pit cells the NEXT plan fills again (a re-plan or a relog interrupted the pit before its RESTORE steps ran): cell -> the block that goes in. */
    private final Map<BlockPos, BlockState> pitRepairs = new LinkedHashMap<>();
    private boolean pitRepairRound;

    private record GivenUp(StuckKind kind, String why, String code) {
    }

    private record StuckInfo(StuckKind kind, BlockPos pos, int strike, String why) {
    }

    /** What the build waits for: every item with the count the inventory must hold again, and the words the pause message uses. */
    private record AwaitingItem(Map<Item, Integer> needs, String text) {
    }

    /** The items the plan lacks, filled by {@link #missingMaterials} (item -> how many the plan needs in all); the scaffold is not in it. */
    private final Map<Item, Integer> missingItems = new LinkedHashMap<>();

    /** The owner typed {@code /sb start confirm-tnt}: the plan may place TNT (last of all, where nothing could power it). Kept for every re-plan of this build. */
    private boolean confirmTnt;

    private BuildSession(SbConfig module, boolean stepMode) {
        this.module = module;
        this.stepMode = stepMode;
        this.settings = module.execSettings();
        this.ctx = new ExecContext(mc, settings, new Random(), acks, temps, settings.scaffoldBlocks().isEmpty() ? null : settings.scaffoldBlocks().get(0));
        this.ctx.fluidTargets = java.util.Collections.unmodifiableMap(targets);
        this.restocker = new Restocker(mc, ctx, settings);
    }

    // ================================================================== commands

    /** Once per rendered frame (from {@code MouseMixin}): the builder's view moves on by the real time since the last frame. */
    public static void frameHook() {
        BuildSession s = current;
        if (s != null) s.ctx.aim.frame(s.mc);
    }

    public static BuildSession current() {
        return current;
    }

    /** ClientPlayNetworkHandler.onItemPickupAnimation, before vanilla decrements/removes the item entity (Yarn 1.21.1+build.3). */
    public static void scaffoldPickup(net.minecraft.network.packet.s2c.play.ItemPickupAnimationS2CPacket packet) {
        BuildSession s = current;
        if (s == null || !s.mc.isOnThread() || s.mc.world == null || s.mc.player == null
            || packet.getCollectorEntityId() != s.mc.player.getId()) return;
        var entity = s.mc.world.getEntityById(packet.getEntityId());
        if (!(entity instanceof net.minecraft.entity.ItemEntity item)) return;
        Item kind = item.getStack().getItem();
        if (s.settings.scaffoldBlocks().stream().noneMatch(b -> b.asItem() == kind)) return;
        s.ctx.scaffoldLedger.picked(kind.toString(), packet.getStackAmount(), item.getX(), item.getY(), item.getZ());
    }

    /** {@code /sb start} (or {@code /sb step} with nothing started): plan from the real world, check materials, build. */
    public static void start(boolean stepMode) {
        start(stepMode, false);
    }

    /** @param confirmTnt {@code /sb start confirm-tnt}: TNT blocks of the schematic are built too (Stage 6, redstone rule 4) */
    public static void start(boolean stepMode, boolean confirmTnt) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null) {
            Chat.say(Chat.Level.ERROR, "You are not in a world.");
            return;
        }
        if (current != null && current.isBusy()) {
            Chat.say(Chat.Level.WARNING, "A build is already %s. Use /sb stop first, or /sb pause / /sb resume.", current.mode.name().toLowerCase(Locale.ROOT));
            return;
        }
        if (current != null) current.dispose();
        SbConfig module = SbConfig.get();
        BuildSession s = new BuildSession(module, stepMode);
        s.confirmTnt = confirmTnt;
        current = s;
        s.begin();
    }

    /** {@code /sb pause}. */
    public static void pauseCommand() {
        if (current == null || !current.isBusy()) {
            Chat.say(Chat.Level.INFO, "Nothing is being built.");
            return;
        }
        if (current.mode == Mode.PAUSED) {
            if (current.menuPaused) { // the player pressed Pause while the menu held the build: from now on it stays paused until he resumes it
                current.menuPaused = false;
                current.reason = "you paused it";
                Chat.chatOnly(Chat.Level.INFO, "Paused. Type /sb resume (or press Resume in the SmartBuilder screen) to continue.");
                UiBridge.paused(current.reason);
                return;
            }
            Chat.say(Chat.Level.INFO, "Already paused (%s). Type /sb resume to continue.", current.reason);
            return;
        }
        current.pause("you typed /sb pause", false);
    }

    /** {@code /sb resume} (and {@code /sb step} while paused): re-check the world, re-plan when needed, continue. */
    public static void resume(boolean stepMode) {
        if (current == null) {
            // nothing in memory (game restarted): a fresh start picks up the saved scaffold list of this placement
            Chat.say(Chat.Level.INFO, "No build in memory: reading the placement and the world again (saved progress is used for the scaffold list).");
            start(stepMode);
            return;
        }
        current.resumeInternal(stepMode);
    }

    /** {@code /sb stop}. */
    public static void stop() {
        if (current == null || current.mode == Mode.STOPPED) {
            Chat.say(Chat.Level.INFO, "Nothing is being built.");
            return;
        }
        current.stopInternal("you typed /sb stop");
    }

    /** Lines for {@code /sb status}. */
    public static List<String> statusLines() {
        List<String> out = new ArrayList<>();
        if (current == null) {
            out.add("Build: nothing started (/sb start).");
            return out;
        }
        out.addAll(current.hud());
        if (current.planResult != null) out.add("Plan file: " + current.planResult.summaryFile());
        Path f = SmartBuilder.buildLog().currentFile();
        if (f != null) out.add("Build log: " + f);
        return out;
    }

    /** The HUD lines (also used by the self-test). */
    public static List<String> hudLines() {
        return current == null ? List.of("SmartBuilder: idle (/sb start)") : current.hud();
    }

    // ================================================================== getters for the HUD, the render and the self-test

    public Mode mode() {
        return mode;
    }

    public String reason() {
        return reason;
    }

    public String waitingMessage() {
        return waiting;
    }

    /** Where the player should stand now (null if nowhere in particular). */
    public StandHint hint() {
        return mode == Mode.RUNNING || mode == Mode.PAUSED ? hintNow : null;
    }

    public BlockPos actionPos() {
        return action == null ? null : action.pos;
    }

    /** The executor's tick counter (for the logs). */
    public long tickNow() {
        return ctx.tick;
    }

    /** The keys as vanilla reads them this tick (F B L R J P N; see {@link MoveTrace}). */
    public String keysNow() {
        return ctx.keys.pressed(mc);
    }

    /** The walker's state for the movement trace. */
    String walkDebug() {
        return ctx.walker.debugState();
    }

    /** The walker's phase, waypoint and steering point for the movement trace. */
    com.smartbuilder.walk.PathFollower.Trace steerNow() {
        return ctx.walker.traceState();
    }

    /**
     * What the mod is doing right now, in one short line (for the movement trace, the correction log and the slow-tick log):
     * "walking[JUMP 3/5 jumpAge=2] + step #12 PlaceAction/AIM".
     */
    public String activity() {
        StringBuilder b = new StringBuilder();
        if (ctx.walker.isActive()) b.append("walking[").append(ctx.walker.debugState()).append(']');
        else if (approaching) b.append("approach");
        if (action != null) {
            if (b.length() > 0) b.append(" + ");
            b.append("step #").append(action.index + 1).append(' ').append(action.getClass().getSimpleName()).append('/').append(action.phaseName());
        }
        if (b.length() == 0) b.append(mode.name().toLowerCase(Locale.ROOT));
        return b.toString();
    }

    /** Is the current action moving the player itself right now (a pillar jump, the fall after breaking the block under him)? */
    public boolean actionMovesPlayer() {
        return action != null && action.movingPlayer();
    }

    public Set<BlockPos> temps() {
        return java.util.Collections.unmodifiableSet(temps);
    }

    public Map<BlockPos, BlockState> targets() {
        return java.util.Collections.unmodifiableMap(targets);
    }

    public List<String> finalReport() {
        return finalReport;
    }

    /** The scaffold cleanup timing table (totals and per-block averages per category), empty when no scaffold was broken. */
    public List<String> cleanupSummary() {
        return cleanup.summary();
    }

    /** One line per scaffold block broken: where, how many ticks, and what the ticks were. */
    public List<String> cleanupRows() {
        return cleanup.rows();
    }

    /** Total ticks of the cleanup (breaks with their walking, and the pick-ups). */
    public long cleanupTicks() {
        return cleanup.totalTicks();
    }

    /** Ticks spent on mining calls themselves (cooldown + start + progress) over every scaffold block broken. */
    public long cleanupMiningTicks() {
        return cleanup.miningTicks();
    }

    /** Scaffold blocks broken so far (BREAK and BREAK_BELOW). */
    public int cleanupBlocks() {
        return cleanup.blocks();
    }

    /**
     * Numbers for the report: running ticks, placed, broken, jumps, follow-up clicks, retries, re-plans, steps, milliseconds since the
     * start, the ticks the actions worked (without the ticks spent waiting for the player to move), and (Stage 5, appended so existing
     * indices never move) wrong blocks / terrain cells mined.
     */
    public long[] stats() {
        return new long[]{runningTicks, placed, broken, jumps, followUps, totalRetries, replans, stepsDone, System.currentTimeMillis() - startMillis, activeTicks, brokenWorld};
    }

    public boolean waterPoolCleaned() { return waterPool != null && waterPool.done(); }
    public int waterPoolOwnedBlocks() { return waterPool == null ? 0 : waterPool.ownedCount(); }
    public boolean buildingWaterPool() { return waterPool != null && waterPool.building(); }

    public boolean isBusy() {
        return mode == Mode.PLANNING || mode == Mode.RUNNING || mode == Mode.PAUSED || mode == Mode.REPLANNING;
    }

    // ================================================================== start and planning

    private void begin() {
        log.beginSession("/sb start" + (stepMode ? " (step by step)" : ""), SmartBuilder.environmentLines());
        Corrections.reset();
        AimStats.reset();
        MoveTrace.begin(module.movementTrace.get() || Boolean.getBoolean("smartbuilder.trace"));
        MoveTrace.event("PROFILE", settings.profile().name() + " (turn speed limit " + (int) settings.profile().maxTurnSpeed() + " deg/s, acceleration limit "
            + (int) settings.profile().maxTurnAccel() + " deg/s2)");
        MoveTrace.event("AIM_CORRECTION_LIMIT", Integer.toString(PlaceAction.MAX_FINAL_CORRECTIONS));
        subscribe();
        watchdog = new StuckWatchdog(settings.stuckTicks(), runningTicks);
        mode = Mode.PLANNING;
        reason = "reading the placement";
        readPending = true;
        readTries = 0;
        readPlacement();
    }

    private boolean readPending;
    private int readTries;
    /** The filter lines last shown (see {@link #readPlacement}). */
    private List<String> filters = List.of();
    /** Litematica still loading its schematic world: try again every half second, for at most this many tries. */
    private static final int MAX_READ_TRIES = 40;

    /** Reads the placement (again, while Litematica is still loading it), then starts planning. */
    private void readPlacement() {
        readTries++;
        try {
            com.smartbuilder.filter.FilteredTargets.Result filtered = com.smartbuilder.filter.FilteredTargets.read(module.placementChoice());
            targetSet = filtered.targets();
            schematicCells.clear();
            for (TargetBlock raw : filtered.raw().blocks()) schematicCells.add(raw.pos()); // (the unfiltered placement: a chest the owner told us to ignore is still the schematic's)
            if (!filters.equals(filtered.lines())) { // said once per read that changed, not every half second while Litematica loads
                filters = filtered.lines();
                if (!filters.isEmpty()) {
                    Chat.chatOnly(Chat.Level.INFO, "Filters active for '%s':", filtered.schematic());
                    for (String l : filters) Chat.chatOnly(Chat.Level.INFO, "  %s", l);
                    log.section("Filters active for '" + filtered.schematic() + "'", filters);
                }
            }
        } catch (SchematicReadException e) {
            readPending = false;
            fail("NO_PLACEMENT", e.getMessage());
            return;
        }
        if (targetSet.isEmpty()) {
            readPending = false;
            fail("NO_PLACEMENT", "the placement contains no blocks");
            return;
        }
        if (!targetSet.isComplete()) {
            if (targetSet.unloadedChunks() == 0 && targetSet.litematicaBusy() && readTries < MAX_READ_TRIES) return; // still loading: next try soon
            readPending = false;
            fail("NOT_LOADED", targetSet.unloadedChunks() > 0
                ? targetSet.unloadedChunks() + " chunk(s) of the schematic are not loaded yet. Walk closer to the build and try again."
                : "Litematica is still loading the schematic after " + readTries / 2 + " s. Try again in a moment.");
            return;
        }
        readPending = false;
        for (TargetBlock tb : targetSet.blocks()) {
            targets.put(tb.pos(), tb.state());
            stateByName.put(BlockArgumentParser.stringifyBlockState(tb.state()), tb.state());
        }
        key = PlanJob.key(targetSet);
        String n = targetSet.placements().isEmpty() ? null : targetSet.placements().get(0).name();
        name = n == null || n.isBlank() ? "build" : n;
        if (fullyUnderwater()) {
            fail("UNDERWATER", "Fully underwater builds need manual placement: there is no dry access above this schematic. Nothing was built.");
            return;
        }
        loadSavedTemps();
        restocker.setSchematic(schematicCells, targetSet.min(), targetSet.max());
        log.info("Build of '" + name + "': " + targets.size() + " target blocks, reach " + String.format(Locale.ROOT, "%.2f", settings.reach())
            + ", profile " + settings.profile().name() + " (" + (mc.isInSingleplayer() ? "single-player" : "server") + "): clicks every " + settings.minDelayTicks() + "-"
            + settings.maxDelayTicks() + " ticks, turn " + settings.turnDegPerTick() + " deg/tick, sprint " + (settings.profile().sprint() ? "yes" : "no"));
        approachOrPlan("start");
    }

    private boolean fullyUnderwater() {
        boolean missing = false;
        for (var entry : targets.entrySet()) {
            if (StateMatch.finalDifference(entry.getValue(), mc.world.getBlockState(entry.getKey())) == null) continue;
            missing = true;
            if (!net.minecraft.fluid.Fluids.WATER.matchesType(mc.world.getFluidState(entry.getKey()).getFluid())) return false;
        }
        if (!missing) return false;
        BlockPos min = targetSet.min(), max = targetSet.max();
        // Yarn World.getFluidState: require the water to continue above the whole
        // target box, rather than misclassifying a shallow, dry-access plant pool.
        for (int x : new int[]{min.getX(), max.getX()}) for (int z : new int[]{min.getZ(), max.getZ()})
            if (!net.minecraft.fluid.Fluids.WATER.matchesType(mc.world.getFluidState(new BlockPos(x, max.getY() + 2, z)).getFluid())) return false;
        return true;
    }

    /**
     * Farther than {@link #APPROACH_DISTANCE} blocks (horizontally) from the build: WALK there first (the own walker over the live world),
     * to a spot {@link #APPROACH_RADIUS} blocks from the build's box, and plan from there - the trek (a one-way drop, a trench, water) is not
     * part of the planning problem. Otherwise plan at once.
     */
    private void approachOrPlan(String why) {
        double d = distanceToBuild();
        if (d <= APPROACH_DISTANCE) {
            approaching = false;
            Chat.chatOnly(Chat.Level.INFO, "Planning '%s' (%d blocks) from the real world... you can keep playing, the result appears here.", name, targets.size());
            requestPlan(why);
            return;
        }
        approaching = true;
        reason = "walking to the build";
        log.info(String.format(Locale.ROOT, "APPROACH: the player is %.1f blocks from the build; walking to a spot within %d blocks of it first (%s)", d, APPROACH_RADIUS, why));
        Chat.say(Chat.Level.INFO, "The build is %.0f blocks away: walking there first.", d);
        BlockPos min = targetSet.min(), max = targetSet.max();
        ctx.walker.goNear(min, max, APPROACH_RADIUS, "approach to the build");
    }

    /** Horizontal distance from the player to the build's bounding box (0 when he is inside its footprint). */
    private double distanceToBuild() {
        BlockPos min = targetSet.min(), max = targetSet.max();
        double px = mc.player.getX(), pz = mc.player.getZ();
        double dx = Math.max(Math.max(min.getX() - px, 0), px - (max.getX() + 1));
        double dz = Math.max(Math.max(min.getZ() - pz, 0), pz - (max.getZ() + 1));
        return Math.hypot(dx, dz);
    }

    /**
     * Come down from where the player stands high: first the walker looks for a way down by walking (steps, jumps, drops of at most 3).
     * If there is none but the player stands on this build's own scaffold, a cleanup-only plan (no blocks to place) takes the scaffold
     * down, pillar by pillar. Then the build is planned again from the ground.
     */
    private void startDescent() {
        approaching = true;
        descending = true;
        mode = Mode.REPLANNING;
        reason = "coming down";
        ctx.walker.goDown(groundY() + 1.0 + 0.6, "come down to the ground");
    }

    /** While approaching: the walker drives, the safety rules still apply. */
    private void approachTick() {
        ClientPlayerEntity p = mc.player;
        String danger = safety(p);
        if (danger != null) {
            approaching = false;
            pause(danger, danger.startsWith("you fell"));
            return;
        }
        if (mc.currentScreen != null || mc.cameraEntity != p) {
            ctx.keys.releaseMovement(mc);
            return;
        }
        if (p.isUsingItem()) { // eating
            ctx.keys.releaseMovement(mc);
            return;
        }
        switch (ctx.walker.tick()) {
            case ARRIVED -> {
                approaching = false;
                walkFailures = 0;
                prevFloor = ctx.floor(); // the deliberate approach or descent owns this move
                if (descending) {
                    descending = false;
                    log.info("DESCENT done: the player stands at " + p.getBlockPos().toShortString() + " on the ground; planning again");
                    reason = "start";
                    requestPlan("after coming down");
                    return;
                }
                log.info("APPROACH done: the player stands at " + p.getBlockPos().toShortString() + ", " + String.format(Locale.ROOT, "%.1f", distanceToBuild()) + " blocks from the build");
                Chat.chatOnly(Chat.Level.INFO, "Planning '%s' (%d blocks) from the real world... you can keep playing, the result appears here.", name, targets.size());
                reason = "start";
                requestPlan("start");
            }
            case FAILED -> {
                approaching = false;
                String kind = ctx.walker.failKind(), msg = ctx.walker.failMessage();
                if (descending) {
                    descending = false;
                    if (!temps.isEmpty()) {
                        log.warn("DESCENT: no way down by walking (" + msg + "); this build's scaffold (" + temps.size() + " block(s)) is taken down first");
                        cleanupOnly = true;
                        reason = "start";
                        requestPlan("scaffold cleanup first");
                    } else {
                        log.error("DESCENT FAILED: " + msg);
                        pause("MOVE_STUCK: the player is up at " + p.getBlockPos().toShortString() + " with no way down by walking and no scaffold of this build to take down (" + msg + ")", true);
                    }
                    return;
                }
                log.error("APPROACH FAILED " + kind + ": " + msg);
                // plan from where he is: blocks that cannot be reached are reported as MANUAL like any other
                Chat.say(Chat.Level.WARNING, "Could not walk to the build (%s). Planning from here.", msg);
                reason = "start";
                requestPlan("start");
            }
            default -> {
            }
        }
    }

    /** The scaffold this build left in the world before (saved progress): only blocks that are still there and are scaffold blocks. */
    private void loadSavedTemps() {
        Progress saved = Progress.load(progressFile(), key);
        if (saved == null) return;
        int dropped = 0;
        for (BlockPos p : saved.temps()) {
            if (isScaffold(mc.world.getBlockState(p))) ctx.scaffoldRecovered(p);
            else dropped++;
        }
        for (String entry : saved.pits()) pits.loadSaved(entry, mc.world); // (a hole dug before a restart of the game is filled again at the end of this build)
        if (!saved.pits().isEmpty()) log.info("Saved progress: " + saved.pits().size() + " pit cell(s) were open when the game was left: " + pits.openCells(mc.world).keySet());
        log.info("Saved progress found (" + saved.stepsDone() + " steps done before, status " + saved.status() + "): " + temps.size()
            + " scaffold block(s) of this build still in the world" + (dropped > 0 ? ", " + dropped + " no longer there" : ""));
        if (!temps.isEmpty()) Chat.say(Chat.Level.INFO, "%d scaffold block(s) left from before will be removed as part of the plan.", temps.size());
    }

    private void requestPlan(String why) {
        planRequested = true;
        reason = why;
    }

    /** Classifies every target cell against the world, exports what is left, and starts the planner in the background. */
    private void launchPlanning() {
        scaffoldBudgetPickupTried = false;
        settlePendingBreaks();
        if (awaitBreakConfirmations(true)) return;
        planRequested = false;
        sweepQueued = false;
        finishQueue.clear();
        finalPowerStep = Integer.MAX_VALUE;
        done.clear();
        List<TargetBlock> toPlan = new ArrayList<>();
        List<BlockPos> finish = new ArrayList<>();
        List<BlockPos> installedDry = new ArrayList<>();
        needsManual.clear();
        // Blocks the owner must still place by hand (a block given up after three tries, a water or lava SOURCE - buckets are a later stage) are blocks of the
        // build that stay unbuilt: the planner knows nothing of them (they are not in its input), so a power source it is given could start a machine whose
        // surroundings are not finished (Bone Bottem, found in the game 2026-10-03: the last torch fired a dispenser and a piston with the lava of its push line
        // missing). "Power sources come after every other block" holds for these too: the sources are left to the owner as well, to switch on when he is done.
        int leftForOwner = 0;
        String firstLeft = null;
        BlockPos deferred = null;
        for (TargetBlock tb : targetSet.blocks()) {
            BlockState now = mc.world.getBlockState(tb.pos());
            boolean ownerBlock = givenUp.containsKey(tb.pos());
            if (ownerBlock && !isRight(tb.pos())) {
                leftForOwner++;
                if (firstLeft == null) {
                    firstLeft = PlanReport.stateText(tb.state()) + " at " + tb.pos().toShortString();
                    deferred = tb.pos();
                }
            }
        }
        for (TargetBlock tb : targetSet.blocks()) {
            BlockState now = mc.world.getBlockState(tb.pos());
            BlockMaterials materials = MaterialMapper.forState(tb.state());
            if (mc.world.getDimension().ultrawarm() && !tb.state().getFluidState().isEmpty() && !isRight(tb.pos())) {
                // Yarn BucketItem.placeFluid evaporates water here; LavaFluid has
                // a different spread range. Refuse before consuming any contents.
                needsManual.put(tb.pos(), "DIMENSION_FLUID: this dimension's bucket flow is not supported; place the fluid by hand");
                continue;
            }
            if (NaturalFluids.generated(tb.state())) {
                if (NaturalFluids.matches(tb.state(), now, mc.world, tb.pos())) done.add(tb.pos());
                else if (tb.state().isOf(Blocks.BUBBLE_COLUMN)) toPlan.add(tb); // buckets provide its still-water cells
                continue; // flowing cells never receive a direct placement click
            }
            if (givenUp.containsKey(tb.pos()) && !isRight(tb.pos())) {
                continue; // three strikes include unfinished follow-ups; only the final sweep retries them
            }
            if (leftForOwner > 0 && com.smartbuilder.export.BlockRulesMapper.rulesFor(tb.state()).redstone().isSource() && !StateMatch.acceptsPlacement(tb.state(), now, mc.world, tb.pos())) {
                needsManual.put(tb.pos(), "UNSAFE_REDSTONE: a power source comes after every other block of the build: " + leftForOwner + " block(s) are left for you (first: " + firstLeft
                    + "); switch it on when they are in place");
                continue;
            }
            if (materials.needsManual() && !StateMatch.acceptsPlacement(tb.state(), now, mc.world, tb.pos())) {
                // no survival item builds this (fire, portal, flowing fluid, a creative-only block): the owner places it by hand; nothing is planned for it
                needsManual.put(tb.pos(), materials.manualReason());
                continue;
            }
            if (StateMatch.acceptsPlacement(tb.state(), now, mc.world, tb.pos())) {
                if (tb.state().contains(net.minecraft.state.property.Properties.WATERLOGGED)
                    && tb.state().get(net.minecraft.state.property.Properties.WATERLOGGED)
                    && now == tb.state().with(net.minecraft.state.property.Properties.WATERLOGGED, false)) {
                    toPlan.add(tb); // preserve the fluid target, its dry access and the power-last gate on a replan/relog
                    installedDry.add(tb.pos());
                    continue;
                }
                done.add(tb.pos());
                if (FollowUp.duringConstruction(tb.state(), now) != null) finish.add(tb.pos());
            } else if (regrows(tb.pos(), now)) {
                log.info("not planned: " + PlanReport.stateText(tb.state()) + " at " + tb.pos().toShortString() + " grows back by itself (the plant below is there)");
            } else {
                toPlan.add(tb);
            }
        }
        boolean cleanup = cleanupOnly || partialScaffold != null;
        if (cleanup) {
            // coming down from high up on scaffold: a plan without blocks to place, which only takes the scaffold down (the final check
            // afterwards finds the missing blocks and plans the real build from the ground)
            log.info("Planning the scaffold cleanup only (" + toPlan.size() + " block(s) to place are left for the next plan)");
            if (deferred == null && !toPlan.isEmpty()) deferred = toPlan.getFirst().pos();
            toPlan.clear();
        }
        pitRepairs.clear();
        if (pitRepairRound && !cleanup) {
            // A pit that a re-plan or a relog interrupted stays open (the new plan knows nothing of the dig). At the end of the build, when nothing else
            // needs the hole any more, the holes are targets like any other block: the planner finds the stand and the click, the validator checks it.
            pitRepairRound = false;
            Map<Item, Integer> have = InventoryCounter.count(mc.player);
            for (BlockPos cell : pits.openCells(mc.world).keySet()) {
                if (givenUpOther.containsKey(cell)) continue; // (three strikes already: it is listed for the owner, not tried again)
                BlockState dugState = pits.dugState(cell, null);
                BlockState put = dugState == null ? null : PitLedger.choose(dugState, have, settings.scaffoldBlocks());
                if (put == null) {
                    log.warn("PIT repair: nothing in the inventory fits the hole at " + cell.toShortString() + " (it held " + (dugState == null ? "?" : PlanReport.stateText(dugState)) + ")");
                    continue;
                }
                pitRepairs.put(cell.toImmutable(), put);
                stateByName.put(BlockArgumentParser.stringifyBlockState(put), put);
                pits.chose(cell, put);
                toPlan.add(new TargetBlock(cell.toImmutable(), put));
                log.info("PIT repair: " + PlanReport.stateText(put) + " goes into the hole at " + cell.toShortString());
            }
        }
        if (!cleanup) for (BlockPos p : finish) finishQueue.add(finishAction(p));
        TargetSet filtered = targetSet.withBlocks(toPlan, targetSet.min(), targetSet.max());
        if (!cleanup) for (var seal : outsideSeals.entrySet()) if (!StateMatch.acceptsPlacement(seal.getValue(), mc.world.getBlockState(seal.getKey()), mc.world, seal.getKey()))
            toPlan.add(new TargetBlock(seal.getKey(), seal.getValue()));
        filtered = targetSet.withBlocks(toPlan, targetSet.min(), targetSet.max());
        // every re-plan gets its own plan file (the build log names it; an earlier plan must stay readable)
        String safe = name.replaceAll("[^A-Za-z0-9._-]+", "_") + (replans > 0 ? "-replan" + replans : "");
        // Stage 5: real blocks in the schematic's own AIR cells are cleared per the module's "Clear area" setting; "done" targets (already right,
        // e.g. from an earlier plan of this build) are never touched by clearing, whatever rests on them (PlanInput.keep)
        // the cells the plan keeps its hands off: what is right already, and what was given up (a wrong block that cannot be mined is not "terrain to clear")
        List<BlockPos> keepCells = new ArrayList<>(done);
        keepCells.addAll(givenUp.keySet());
        keepCells.addAll(givenUpOther.keySet());
        // the cells where the schematic wants FLOWING fluid are left for the owner (only a source can be placed), but the planner must know they hold the schematic's own
        // water / lava: a source whose flow runs into them does not escape (Bone Bottem: every source was refused as FLUID_ESCAPE without this)
        List<BlockPos> flowing = new ArrayList<>();
        for (TargetBlock tb : targetSet.blocks()) if (tb.state().getBlock() instanceof net.minecraft.block.FluidBlock && !tb.state().getFluidState().isStill()) flowing.add(tb.pos());
        List<BlockPos> snapshotCells = new ArrayList<>(temps);
        if (refillSite != null) {
            snapshotCells.add(refillSite.stand().floor());
            snapshotCells.add(refillSite.source());
        }
        var plannerConfig = module.plannerConfig().withConfirmTnt(confirmTnt);
        if (cleanup) plannerConfig = plannerConfig.withClearMode(com.smartbuilder.planner.PlannerConfig.ClearMode.OFF);
        var config = plannerConfig;
        BlockPos playerFeet = ctx.planningFeet();
        if (!playerFeet.equals(mc.player.getBlockPos())) {
            log.info("PLAN START: using the tread under the player's footprint at " + playerFeet.down().toShortString());
        }
        PlanExporter.Result exported = PlanExporter.build(safe, filtered, mc.world, playerFeet, snapshotCells, unclickable, breakVetoes,
            config.clearMode(), keepCells, flowing, ctx.fluidTargets);
        List<Pos> tempPos = new ArrayList<>();
        for (BlockPos p : temps) tempPos.add(new Pos(p.getX(), p.getY(), p.getZ()));
        Path outDir;
        try {
            outDir = SmartBuilder.files().dataDir().resolve("plans");
        } catch (IOException e) {
            fail("IO", "could not create the plans folder: " + e.getMessage());
            return;
        }
        log.info("Planning: " + toPlan.size() + " blocks to place, " + done.size() + " already right (" + finish.size() + " need a follow-up click), "
            + temps.size() + " scaffold block(s) to remove, player at " + mc.player.getBlockPos().toShortString()
            + (needsManual.isEmpty() ? "" : ", " + needsManual.size() + " block(s) that cannot be built in survival are left for you"));
        for (Map.Entry<BlockPos, String> e : needsManual.entrySet()) {
            log.warn("NEEDS MANUAL " + e.getKey().toShortString() + " " + PlanReport.stateText(targets.get(e.getKey())) + ": " + e.getValue());
        }
        var sealMode = com.smartbuilder.config.SbConfig.get().sealFluidLeaksOutside.get();
        BlockState sealBlock = ctx.scaffold.getDefaultState();
        String sealState = BlockArgumentParser.stringifyBlockState(sealBlock);
        stateByName.put(sealState, sealBlock);
        var sealRules = com.smartbuilder.export.BlockRulesMapper.rulesFor(sealBlock);
        var box = new com.smartbuilder.planner.FluidSealProposal.Box(
            new Pos(targetSet.min().getX(), targetSet.min().getY(), targetSet.min().getZ()),
            new Pos(targetSet.max().getX(), targetSet.max().getY(), targetSet.max().getZ()));
        // A cleanup-only plan drops pending placement targets, not their already
        // installed solid parts. Slime's dry upper trapdoor still needed water;
        // treating it as terrain mined the only item needed for the final fill.
        var planData = exported.data().withTemps(tempPos).withMoveVetoes(moveVetoes).withProtectedCells(installedDry.stream()
            .map(p -> new Pos(p.getX(), p.getY(), p.getZ())).toList());
        if (deferred != null) planData = planData.withDeferredConstruction(new Pos(deferred.getX(), deferred.getY(), deferred.getZ()));
        if (refillSite != null) {
            BlockPos home = refillSite.stand().floor();
            planData = planData.withRefillHome(new Pos(home.getX(), home.getY(), home.getZ()));
        }
        Set<Pos> access = cleanup && partialScaffold != null ? scaffoldAccess : Set.of();
        int preferredBreaks = cleanup && partialScaffold != null ? partialScaffold.breakLimit() : 0;
        boolean started = PlanJob.start(key, planData, config, outDir, tempPos, data -> {
            if (cleanup || sealMode == com.smartbuilder.config.SbConfig.FluidSealMode.OFF || !sealRules.fullSolid()) return data;
            var proposal = com.smartbuilder.planner.FluidSealProposal.find(data.toPlanInput(config), box);
            return proposal.safe() && !proposal.seals().isEmpty()
                ? data.withAdditionalTargets(proposal.seals(), sealState, sealRules) : data;
        }, (input, ordered) -> ScaffoldRecovery.preferUnused(input, ordered, access, preferredBreaks), r -> {
            if (current != this || !(mode == Mode.PLANNING || mode == Mode.REPLANNING)) return;
            stockCleanupPlan = cleanup && (partialScaffold != null || stockCleanupPlan);
            boolean newSeal = false;
            int[] plannedTargets = r.data().targets();
            for (int i = 0; i < plannedTargets.length; i += 5) {
                Pos pure = new Pos(plannedTargets[i], plannedTargets[i + 1], plannedTargets[i + 2]);
                BlockPos pos = new BlockPos(pure.x(), pure.y(), pure.z());
                if (!box.contains(pure) && r.data().stateName(plannedTargets[i + 3]).equals(sealState) && !pitRepairs.containsKey(pos)) {
                    if (!outsideSeals.containsKey(pos)) newSeal = true;
                    outsideSeals.put(pos, sealBlock);
                }
            }
            if (newSeal && sealMode == com.smartbuilder.config.SbConfig.FluidSealMode.ASK && r.validation().ok()) {
                sealConfirmationPlan = r;
                mode = Mode.PAUSED;
                reason = "Permanent outside seal with " + sealBlock.getBlock().getName().getString() + " at "
                    + outsideSeals.keySet().stream().map(BlockPos::toShortString).collect(java.util.stream.Collectors.joining("; "));
                log.info("FLUID SEAL ASK: " + reason);
                Chat.say(Chat.Level.WARNING, "%s. Confirm in Dashboard or type /sb seal confirm.", reason);
            } else onPlanned(r);
        }, err -> {
            if (current == this) fail("PLAN_ERROR", "planning failed: " + err);
        });
        if (started) cleanupOnly = false;
        else planRequested = true; // another plan (/sb plan) is running: try again next tick
    }

    private Action finishAction(BlockPos pos) {
        return finishAction(pos, targets.get(pos), StepType.PLACE);
    }

    private PlaceAction finishAction(BlockPos pos, BlockState wanted, StepType type) {
        PlanStep st = new PlanStep(type, new Pos(pos.getX(), pos.getY(), pos.getZ()), -1, Phase.STRUCTURE, null, false, false,
            null, null, 0, 0, 0, null, "follow-up clicks only");
        return new PlaceAction(-1, st, pos, wanted, false).withPlacementCheck(ctx);
    }

    private void onPlanned(PlanJob.Result r) {
        if (current != this || !(mode == Mode.PLANNING || mode == Mode.REPLANNING)) return;
        if (mc.world == null || mc.player == null) {
            needsReplan = true;
            mode = Mode.PAUSED;
            reason = "disconnected while planning";
            return;
        }
        Plan.Stats st = r.plan().stats();
        List<String> summary = new ArrayList<>();
        summary.add(String.format(Locale.ROOT, "planned in %.1f s: %d steps, %d placements, %d scaffold steps, %d MANUAL; independent check %s",
            r.millis() / 1000.0, st.steps(), st.placed(), r.plan().count(StepType.PLACE_TEMP) + r.plan().count(StepType.BREAK_TEMP), st.manual(),
            r.validation().ok() ? "OK" : "FAILED"));
        summary.addAll(PlanText.workLines(r.metrics()));
        summary.add("plan file: " + r.summaryFile());
        summary.add("every step: " + r.stepsFile());
        log.section("Plan (" + reason + ")", summary);
        if (stopAfterScaffoldCleanup != null) {
            if (!r.validation().ok() || r.plan().steps().stream().anyMatch(s -> s.type() != StepType.BREAK_TEMP)) {
                pauseAfterWalkFailure("no independently validated removal-only route");
                return;
            }
            plan = r.plan();
            planResult = r;
            stepIndex = 0;
            watchdog.rearm(runningTicks);
            mode = Mode.RUNNING;
            return;
        }
        if (partialScaffold != null && !r.validation().ok()) {
            fullScaffoldCleanup("partial cleanup failed independent validation");
            return;
        }
        boolean continuingStockRecovery = scaffoldContinuation;
        if (continuingStockRecovery) {
            Item item = ctx.scaffold.asItem();
            planResult = r; // resolve the new plan's state ids for its material boundary
            boolean complete = r.plan().manualSteps().isEmpty() && r.deferred().isEmpty();
            int needed = scaffoldBudget(r.plan(), item).before(0);
            if (!ScaffoldRecovery.canContinue(r.validation().ok(), complete, needed, stock().loose(item))) {
                fullScaffoldCleanup("continuation failed independent validation, left targets unplanned, or still needs scaffold");
                return;
            }
            scaffoldContinuation = false;
            log.info("SCAFFOLD STOCK: independently checked continuation with " + temps.size() + " retained supports");
        }
        BlockPos highFloor = ctx.floor();
        boolean high = highFloor != null && highFloor.getY() > groundY() + 3 && descents == 0;
        boolean forcedRejection = testRejectPlanFromHigh && high;
        if (forcedRejection) testRejectPlanFromHigh = false; // once
        // A plan that starts high above the ground can pass the independent check and still be absurd: the way home is far below, so every
        // change of stand is built up and taken down again (Stage 4 farm test: 863 scaffold steps for 75 blocks, 12 minutes; from the ground
        // the same rest of the build is 2 minutes). Coming down first is then better: it costs seconds.
        boolean absurd = r.validation().ok() && !continuingStockRecovery && ScaffoldRecovery.preferGroundPlan(high,
            r.data().targetCount() == 0, r.metrics().placed(), r.metrics().tempSteps());
        if (!r.validation().ok() || forcedRejection || absurd) {
            List<String> errs = r.validation().errors();
            String first = errs.isEmpty() ? "?" : errs.get(0);
            String why = !r.validation().ok() ? "was rejected by the independent check (" + errs.size() + " problem(s), first: " + first + ")"
                : forcedRejection ? "was rejected on purpose (self-test)"
                : "needs " + r.metrics().tempSteps() + " scaffold steps for " + r.metrics().placed() + " blocks (about " + r.metrics().timeText() + ")";
            BlockPos floor = highFloor;
            if (floor != null && floor.getY() > groundY() && descents < 2) {
                // Planned from high up (on the half-built build or on this build's scaffold) and the plan is invalid or absurd. Never ask
                // the player to come down (Stage 4): the walker takes him down by a known safe way, then the build is planned again from
                // the ground.
                descents++;
                log.warn("The plan from up here (feet at " + floor.up().toShortString() + ") " + why + "; plan file " + r.summaryFile() + ": coming down first, then planning again");
                Chat.say(Chat.Level.WARNING, "The plan does not work well from up here: coming down first.");
                startDescent();
                return;
            }
            fail("PLAN_INVALID", "the independent check rejected the plan (" + errs.size() + " problem(s), first: " + first + "). Nothing was built. Please send "
                + r.summaryFile());
            return;
        }
        planResult = r;
        if (!waterSearchAttempted && waterPool == null) waterPool = OwnedWaterPool.load(ctx, poolOwnershipFile(), poolOwnershipKey());
        if (!waterSearchAttempted) {
            waterSearchAttempted = true;
            int waterUses = 0;
            for (PlanStep step : r.plan().steps()) if (step.type().consumesMaterials()) {
                for (var item : MaterialMapper.forStep(state(step), step.type()).items())
                    if (item.item() == net.minecraft.item.Items.WATER_BUCKET) waterUses += item.count();
            }
            if (waterUses > 1) {
                if (waterPool != null) {
                    com.smartbuilder.materials.WaterSupplyPolicy.planPool(mc.world, targetSet.min(), targetSet.max(), ctx.scaffold.asItem(), waterPool.solidItems());
                } else {
                    waterSearch = new WaterRefillSites.Search(mc.player.getBlockPos(), com.smartbuilder.config.SbConfig.get().waterRefillRadius.get(), this::insideBuildBox);
                    waterSearchPlan = r;
                    reason = "Checking reachable water refill sources outside the schematic";
                    return;
                }
            }
        }
        if (refillSite != null && r.data().refillHome() == null) {
            mode = Mode.PLANNING;
            requestPlan("Preserving dry round trips to the certified water supply");
            return;
        }
        descents = 0;
        plan = r.plan();
        if (!r.deferred().isEmpty()) {
            // the independent check found a power chain the planner's own model missed: those sources are not in this plan; the verification sweep at the end
            // of the build finds the empty cells and places them when nothing else is left (SafePlan)
            log.warn("LEFT TO THE END: " + r.deferred() + " - the independent check refused to switch them on earlier; the verification sweep places them once everything else stands");
            Chat.say(Chat.Level.INFO, "%d power source(s) wait until the rest of the build stands.", r.deferred().size());
        }
        stepIndex = 0;
        finalPowerStep = 0;
        for (int i = 0; i < plan.steps().size(); i++) {
            StepType type = plan.steps().get(i).type();
            if (type.consumesMaterials() || type == StepType.RESTORE || type == StepType.BREAK_WORLD) finalPowerStep = i + 1;
        }
        hardLeftFrom = new int[plan.steps().size() + 1];
        for (int i = plan.steps().size() - 1; i >= 0; i--) hardLeftFrom[i] = hardLeftFrom[i + 1] + (isHardStep(plan.steps().get(i)) ? 1 : 0);
        watchdog.rearm(runningTicks);
        remaining.clear();
        clearCells.clear();
        for (Pos c : r.data().clear()) clearCells.add(new BlockPos(c.x(), c.y(), c.z()));
        for (PlanStep s : plan.steps()) {
            if (s.type().finishesTarget()) {
                BlockPos p = new BlockPos(s.pos().x(), s.pos().y(), s.pos().z());
                remaining.put(p, mc.world.getBlockState(p));
            }
            if (s.type() != StepType.MANUAL && s.stateId() != Grid.TEMP && s.type().consumesMaterials() && state(s) == null) {
                fail("UNKNOWN_STATE", "the plan uses a block state the schematic does not have: " + r.data().stateName(s.stateId()));
                return;
            }
        }
        missingItems.clear();
        List<String> missing = partialScaffold == null ? missingMaterials() : List.of();
        boolean midBuild = placed > 0 || brokenWorld > 0 || stepsDone > 0 || !temps.isEmpty() || !done.isEmpty();
        boolean stockBeforeStart = stepsDone == 0 && temps.isEmpty();
        repairBreaks.clear();
        if (!missing.isEmpty() && missing.stream().noneMatch(line -> line.startsWith("scaffold:")) && planRepairRecovery()) {
            log.info("REPAIR STOCK: replacement items are still in wrong-state blocks; break and collect them before consuming replacements. Inventory counts are unchanged.");
            missing = List.of();
        }
        if (!stockBeforeStart && ctx.scaffold != null && !missing.isEmpty() && missing.stream().allMatch(line -> line.startsWith("scaffold:"))
            && scaffoldBudget(plan, ctx.scaffold.asItem()).before(0) <= stock().available(ctx.scaffold.asItem())) {
            log.info("SCAFFOLD STOCK: the next planned recovery is funded by actual inventory and storage; checking stock again after it");
            missing = List.of();
        }
        if (!missing.isEmpty() && missing.stream().allMatch(line -> line.startsWith("scaffold:"))
            && settings.pickupDrops() && !scaffoldBudgetPickupTried && !aboveScaffoldGround() && mc.player.isOnGround()) {
            // The old start check failed cleanup one block short while three reusable drops still lay nearby.
            scaffoldBudgetPickupTried = true;
            scaffoldPreflightPickup = true;
            log.info("SCAFFOLD STOCK: retrieving uncollected drops before checking the new plan's reserve");
            Item scaffoldItem = ctx.scaffold == null ? null : ctx.scaffold.asItem();
            int reserve = stockBeforeStart ? scaffoldStartNeed() : scaffoldItem == null ? 0 : scaffoldBudget(plan, scaffoldItem).before(0);
            action = new PickupAction(mc.player.getBlockPos(), 24, true, settings.scaffoldBlocks()).requireReturn()
                .onGroundAtOrBelow(com.smartbuilder.planner.ScaffoldBudget.highestGroundY(plan))
                .untilStock(() -> scaffoldItem != null && stock().loose(scaffoldItem) >= reserve);
            mode = Mode.RUNNING;
            return;
        }
        // Mid-build reserve checks fund the next real recovery boundary. A
        // future whole-plan peak must not request stock a second time before
        // that recovery, including when the funded stock is inside a shulker.
        restocker.newPlan(plan, this::state, ctx.scaffold, stockBeforeStart ? scaffoldStartNeed() : 0);
        if (stockBeforeStart && missing.isEmpty()) restocker.requireScaffold(scaffoldStartNeed());
        restocker.pendingRepairs(this::hasPendingRepair);
        restocker.setClearCells(clearCells);
        // Stage 7: containers the builder never looked into are looked into BEFORE anything is called "missing everywhere" (at most twice per start)
        boolean recoverFirst = !missing.isEmpty() && ledgerShulkerStands() && startTrips < 2;
        boolean lookFirst = !missing.isEmpty() && restocker.unknownSources() > 0 && startTrips < 2;
        if (recoverFirst || lookFirst) {
            startTrips++;
            log.info("RESTOCK: something is missing (" + String.join("; ", missing) + ") and " + (recoverFirst ? "a shulker box of an earlier run stands in the world (it may hold it): picking it up first"
                : restocker.unknownSources() + " container(s) were never looked into: looking first"));
            if (lookFirst && !recoverFirst) Chat.say(Chat.Level.INFO, "Looking into %d container(s) for the materials first...", restocker.unknownSources());
            missing = List.of();
            tripRequested = true;
            tripReason = recoverFirst ? "picking up a shulker box an earlier run left standing" : "looking into containers never opened";
        } else if (missing.isEmpty() && restocker.anySource()) {
            // everything is somewhere: if the inventory lacks what the next steps place, go and get it at a good moment
            boolean stockBeforeLeaving = stockBeforeStart && ctx.scaffold != null && stock().loose(ctx.scaffold.asItem()) < scaffoldStartNeed();
            Restocker.Decision d = restocker.decide(0, stockBeforeLeaving, "");
            if (d.kind() == Restocker.Kind.TRIP) {
                tripRequested = stockBeforeStart || !midBuild || tripRequested;
                if (tripRequested && tripReason.isEmpty()) tripReason = "the plan needs materials the inventory lacks";
            }
        }
        if (!missing.isEmpty() && restocker.anySource()) {
            // missing even with every container the builder knows: say so before anything is built (the first plan), with what the containers hold
            missing = new ArrayList<>(missing);
            missing.add("(looked into: " + (restocker.describeSources().isEmpty() ? "no container" : String.join(" | ", restocker.describeSources())) + ")");
        }
        if (!missing.isEmpty() && midBuild && !missingItems.isEmpty() && missing.stream().noneMatch(l -> l.startsWith("scaffold:"))) {
            // Something the plan needs is not in the inventory any more (taken, lost, a block broken by somebody else whose item was not picked up). The
            // build STOPS and names exactly what is missing and how many, and goes on BY ITSELF when the inventory has it again - the plan just made is
            // kept (the world has not changed since it was made).
            String text = String.join("; ", missing);
            log.section("MISSING MATERIALS - the build waits for them", new ArrayList<>(missing));
            awaiting = new AwaitingItem(new LinkedHashMap<>(missingItems), text);
            UiBridge.missing(lackingNow(missingItems), text);
            pause("MISSING_ITEM: " + text, false, "Put them in your inventory: the build goes on by itself (or type /sb resume).");
            needsReplan = false;
            return;
        }
        if (!missing.isEmpty()) {
            List<String> lines = new ArrayList<>(missing);
            log.section("MISSING MATERIALS - the build did not start", lines);
            Chat.chatOnly(Chat.Level.ERROR, "Missing materials - nothing was built:");
            for (String l : missing) Chat.chatOnly(Chat.Level.ERROR, "  %s", l);
            Chat.chatOnly(Chat.Level.INFO, "Get them into your inventory, then type /sb resume (or /sb start).");
            mode = Mode.FAILED;
            reason = "missing materials: " + String.join("; ", missing);
            UiBridge.missing(lackingNow(missingItems), String.join("; ", missing));
            saveProgress("missing materials");
            return;
        }
        for (PlanStep m : plan.manualSteps()) {
            log.warn("MANUAL " + m.pos() + " " + m.reason() + ": " + m.note());
        }
        if (!plan.manualSteps().isEmpty()) {
            Chat.say(Chat.Level.WARNING, "%d block(s) cannot be built automatically (MANUAL, see the plan file); they are skipped.", plan.manualSteps().size());
        }
        long tntSkipped = plan.manualSteps().stream().filter(m -> m.reason() == Plan.ManualReason.UNSAFE_REDSTONE && m.note().contains("confirm-tnt")).count();
        if (tntSkipped > 0) {
            Chat.say(Chat.Level.WARNING, "The schematic has %d TNT block(s): they are NOT built. Type /sb start confirm-tnt to build them (last of all, and only where nothing nearby could power them).", tntSkipped);
        }
        for (PlanStep m : plan.manualSteps()) {
            if (m.reason() == Plan.ManualReason.UNSAFE_REDSTONE && !m.note().contains("confirm-tnt")) {
                Chat.say(Chat.Level.WARNING, "Not built for a redstone safety rule at %d, %d, %d: %s", m.pos().x(), m.pos().y(), m.pos().z(), m.note());
            }
        }
        Chat.say(Chat.Level.INFO, "Plan ready: %d steps (%s).", plan.steps().size(), r.metrics().timeText());
        recoveryChecked = false;
        mode = Mode.RUNNING;
        reason = "";
        resetSafetyEdges();
        saveProgress("running");
        if (!uiStarted) {
            uiStarted = true;
            UiBridge.started(name, targets.size());
        }
    }

    /** A missing upper plant segment whose segment below is there: it grows back by itself (see {@link StateMatch#regrowingSegment}). */
    private boolean regrows(BlockPos p, BlockState now) {
        BlockState t = targets.get(p);
        return t != null && (now.isAir() || now.isReplaceable())
            && StateMatch.regrowingSegment(t, targets.get(p.down()), mc.world.getBlockState(p.down()));
    }

    /** Is the target at p right in the world now (the final rule, plus plant segments that grow back)? For the self-test. */
    public boolean isRight(BlockPos p) {
        BlockState t = targets.get(p), now = mc.world.getBlockState(p);
        return t != null && (StateMatch.finalDifference(t, now, mc.world, p) == null || regrows(p, now));
    }

    /** Lever position and orientation count as construction. Its switch setting is checked after activation. */
    public boolean isConstructionRight(BlockPos p) {
        BlockState target = targets.get(p), actual = mc.world.getBlockState(p);
        if (target != null && target.isOf(Blocks.LEVER) && actual.isOf(Blocks.LEVER)) {
            return StateMatch.acceptsPlacement(target, actual, mc.world, p);
        }
        return isRight(p);
    }

    /**
     * Why the block at p is not "right" but is a documented limitation (a later stage, or nothing in survival builds it), or null. For the
     * self-test: these are listed in the report, never counted as a silent success.
     */
    public String documentedLimit(BlockPos p) {
        BlockState t = targets.get(p), now = mc.world.getBlockState(p);
        if (t == null) return null;
        if (needsManual.containsKey(p) && StateMatch.finalDifference(t, now) != null) return "needs manual: " + needsManual.get(p);
        // the fluid safety guard refused this block's water (its flow would escape into cells the schematic keeps free of fluid): a named
        // limit like the blocks survival cannot make - listed in the result, never counted as success
        String planNote = StateMatch.finalDifference(t, now) == null ? null : planManualNote(p);
        if (planNote != null && (planNote.startsWith("FLUID_ESCAPE") || planNote.startsWith("UNSAFE_REDSTONE"))) return "needs manual: " + planNote;
        String later = StateMatch.laterStageReason(t, now);
        return later == null ? null : "later stage: " + later;
    }

    /** Why the latest plan left target cell {@code p} to the player (its MANUAL step: "REASON: words"), or null. */
    private String planManualNote(BlockPos p) {
        if (plan == null) return null;
        for (PlanStep m : plan.manualSteps()) {
            if (m.pos().x() == p.getX() && m.pos().y() == p.getY() && m.pos().z() == p.getZ()) return m.reason() + ": " + m.note();
        }
        return null;
    }

    /** The height of the ground under the build: the lowest target row (its floor is the terrain the build stands on). */
    private int groundY() {
        return targetSet.min().getY() - 1;
    }

    private BlockState state(PlanStep s) {
        if (s.type() == StepType.PREPARE_WATER) return Blocks.WATER.getDefaultState();
        if (s.stateId() == Grid.TEMP) return scaffoldState();
        BlockState state = stateByName.get(planResult.data().stateName(s.stateId()));
        if (s.type() == StepType.PLACE_DRY && state != null && state.contains(net.minecraft.state.property.Properties.WATERLOGGED))
            return state.with(net.minecraft.state.property.Properties.WATERLOGGED, false);
        return state;
    }

    private BlockState scaffoldState() {
        return ctx.scaffold.getDefaultState();
    }

    /** One of the scaffold kinds (a dirt scaffold that grass has grown onto is still our dirt: {@link StateMatch#naturalSwap}). */
    private boolean isScaffold(BlockState s) {
        for (Block b : settings.scaffoldBlocks()) {
            if (s.isOf(b) || StateMatch.naturalSwap(b.getDefaultState(), s)) return true;
        }
        return false;
    }

    /**
     * What the plan needs that the player does not carry: every block to place (by exact state, e.g. 2 slabs for a double slab), one
     * slab for each double slab that only lacks its second half, and the plan's peak number of scaffold blocks of ONE kind - with a
     * tool that gets that kind back when broken (a pickaxe for cobblestone / netherrack). Also picks the scaffold kind.
     */
    private List<String> missingMaterials() {
        Map<Item, Integer> need = new LinkedHashMap<>();
        for (PlanStep s : plan.steps()) {
            if (!s.type().consumesMaterials()) continue;
            BlockMaterials m = MaterialMapper.forStep(state(s), s.type());
            for (BlockMaterials.ItemNeed n : m.items()) need.merge(n.item(), n.count(), Integer::sum);
        }
        for (Action a : finishQueue) {
            if (StateMatch.doubleSlab(a.target) && FollowUp.next(a.target, mc.world.getBlockState(a.pos)) != null) need.merge(a.target.getBlock().asItem(), 1, Integer::sum);
        }
        // Stage 7: what the known containers and the shulker boxes carried hold counts as available (it is fetched when the plan needs it). It is the SAME count the
        // screen, the HUDs and /sb materials show (MaterialStock): items inside shulker boxes in the inventory are read from the item stacks.
        need = com.smartbuilder.materials.WaterSupplyPolicy.carriedRequirements(need, mc.world, targetSet.min(), targetSet.max());
        Map<Item, Integer> have = stock().totals();
        List<String> out = new ArrayList<>();
        missingItems.clear();
        for (Map.Entry<Item, Integer> e : need.entrySet()) {
            int h = have.getOrDefault(e.getKey(), 0);
            if (h < e.getValue()) {
                out.add((e.getValue() - h) + " x " + e.getKey().getName().getString() + " (need " + e.getValue() + ", you have " + h + ")");
                missingItems.put(e.getKey(), e.getValue());
            }
        }
        int peak = scaffoldStartNeed();
        if (peak > 0) {
            // the kind that comes down FASTEST with the tools carried, among the kinds there are enough of (ScaffoldChoice; Part 1, 2026-10-02)
            Map<Item, Integer> spareOf = new HashMap<>();
            for (Block b : settings.scaffoldBlocks()) spareOf.put(b.asItem(), have.getOrDefault(b.asItem(), 0) - need.getOrDefault(b.asItem(), 0));
            List<ScaffoldChoice.Option> options = ScaffoldChoice.options(mc.player, mc.world, settings.scaffoldBlocks(), spareOf);
            ScaffoldChoice.Option chosen = ScaffoldChoice.choose(options, peak);
            if (chosen == null) {
                ScaffoldChoice.Option best = options.stream()
                    .filter(o -> !o.toolNeeded() || o.ticksPerBlock() < BreakMath.NEVER)
                    .max(java.util.Comparator.comparingInt(ScaffoldChoice.Option::spare)).orElse(null);
                List<String> names = new ArrayList<>();
                for (ScaffoldChoice.Option o : options) {
                    names.add(o.block().asItem().getName().getString() + (o.toolNeeded() ? " + a tool that mines it" : "") + " (you have " + o.spare() + " spare"
                        + (o.toolNeeded() && o.ticksPerBlock() >= BreakMath.NEVER ? ", no such tool" : "") + ")");
                }
                if (best != null && best.spare() < peak) {
                    ctx.scaffold = best.block();
                    Item item = best.block().asItem();
                    missingItems.put(item, peak + need.getOrDefault(item, 0));
                    out.add("scaffold: " + scaffoldShortage(item, peak, Math.max(0, best.spare())));
                } else {
                    out.add("scaffold: " + peak + " blocks of ONE of these kinds: " + String.join(", ", names));
                }
            } else {
                ctx.scaffold = chosen.block();
            }
            StringBuilder how = new StringBuilder();
            for (ScaffoldChoice.Option o : options) how.append(how.length() == 0 ? "" : "; ").append(o.block().getName().getString()).append(": ").append(o.spare()).append(" spare, ").append(o.timeText());
            log.info("Scaffold: largest ground-to-ground requirement with reserve " + peak + ", using " + (chosen == null ? "-" : chosen.block().getName().getString() + " (" + chosen.timeText() + ")") + " | " + how);
        }
        return out;
    }

    private int scaffoldStartNeed() {
        return planResult.scaffoldNeeded(module.scaffoldReserve.get());
    }

    private boolean hasToolFor(BlockState s) {
        for (int i = 0; i < mc.player.getInventory().size(); i++) {
            ItemStack st = mc.player.getInventory().getStack(i);
            if (!st.isEmpty() && st.isSuitableFor(s)) return true;
        }
        return false;
    }

    /** Permit only an ordered same-block repair that can supply every shortage.
     * The actual mining/pickup still has to succeed before Hands can place it. */
    private boolean planRepairRecovery() {
        if (missingItems.isEmpty()) return false;
        List<RepairMaterials.Event<Item>> schedule = new ArrayList<>();
        for (PlanStep step : plan.steps()) {
            BlockPos pos = new BlockPos(step.pos().x(), step.pos().y(), step.pos().z());
            if (step.type() == StepType.BREAK_WORLD && step.breakKind() == Plan.BreakKind.WRONG) {
                BlockState current = mc.world.getBlockState(pos), wanted = targets.get(pos);
                if (wanted != null && current.isOf(wanted.getBlock()) && missingItems.containsKey(current.getBlock().asItem())) {
                    repairBreaks.put(pos, current.getBlock());
                    schedule.add(new RepairMaterials.Event<>(current.getBlock().asItem(), 1, true));
                }
            } else if (step.type().consumesMaterials()) {
                BlockState wanted = state(step);
                if (wanted != null) for (var need : MaterialMapper.forStep(wanted, step.type()).items())
                    schedule.add(new RepairMaterials.Event<>(need.item(), need.count(), false));
            }
        }
        if (!repairBreaks.isEmpty() && RepairMaterials.canRecover(missingItems, stock().totals(), schedule)) return true;
        repairBreaks.clear();
        return false;
    }

    private boolean hasPendingRepair(Item item) {
        for (Block block : repairBreaks.values()) if (block.asItem() == item) return true;
        return false;
    }

    // ================================================================== the tick

    /** Nanoseconds at the start of the previous executor tick (for the time between ticks in the trace). */
    private long lastTickNanos;

    private void onTick() {
        if (mc.player == null || mc.world == null) return;
        long t0 = System.nanoTime();
        long cpu0 = MoveTrace.cpuNanos();
        double dtMs = lastTickNanos == 0 ? 0 : (t0 - lastTickNanos) / 1e6;
        lastTickNanos = t0;
        tickInner();
        double ms = (System.nanoTime() - t0) / 1e6;
        long cpu1 = MoveTrace.cpuNanos();
        if (!isBusy()) return;
        if (ms > SLOW_TICK_MS) MoveTrace.slow(ms, activity());
        MoveTrace.tick(this, mc, ctx.tick, ms, dtMs, cpu0 < 0 || cpu1 < 0 ? -1 : (cpu1 - cpu0) / 1e6);
    }

    /** Our part of a tick that takes longer than this is a hitch the player can see (a frame is 16 ms, a tick 50). */
    private static final double SLOW_TICK_MS = 12.0;

    /** The player right after the tick, for the movement trace (yaw and previous yaw after {@code baseTick}). */
    private void onTickPost() {
        if (mc.player == null || !MoveTrace.enabled() || !isBusy()) return;
        MoveTrace.post(this, mc, ctx.tick);
    }

    /** The movement packets the server is sent, for the movement trace (what the server was told about position and look). */
    private void onPacketSent(Packet<?> packet) {
        if (!MoveTrace.enabled() || mc.player == null || !isBusy()) return;
        if (packet instanceof PlayerMoveC2SPacket move) MoveTrace.sent(this, move, ctx.tick);
        else MoveTrace.sentOther(packet, ctx.tick);
    }

    /** What this build listens to while it is alive (see {@link Ev}); {@link #dispose} lets go of all of it. */
    private final List<Runnable> subscriptions = new ArrayList<>();

    private void subscribe() {
        subscriptions.add(Ev.PRE_TICK.add(this::onTick));
        subscriptions.add(Ev.POST_TICK.add(this::onTickPost));
        subscriptions.add(Ev.PACKET_SEND.add(this::onPacketSent));
        subscriptions.add(Ev.PACKET_SEND.add(acks::onSend));
        subscriptions.add(Ev.PACKET_RECEIVE.add(acks::onReceive));
        subscriptions.add(Ev.GAME_LEFT.add(this::onGameLeft));
        subscriptions.add(Ev.WORLD_BOXES.add(this::onBoxes));
    }

    private void tickInner() {
        // First-use class reads took 1.3 seconds on the render thread in the
        // Slime trace. Let background bytecode loading finish before starting
        // movement; it never initializes config or touches the live world.
        if (!com.smartbuilder.runtime.RuntimeClasses.ready()) return;
        ctx.tick++;
        MiningHold.tick(ctx.tick);
        // the builder moves the view while it plans / builds, not when paused / stopped
        ctx.aim.newTick(ctx.tick, mode == Mode.PLANNING || mode == Mode.RUNNING || mode == Mode.REPLANNING ? mc.player : null);
        ctx.keys.tick(mc);
        switch (mode) {
            case PLANNING, REPLANNING -> {
                if (waterSearch != null) {
                    waterSearchTick();
                } else if (readPending) {
                    if (ctx.tick % 10 == 0) readPlacement();
                } else if (approaching) {
                    approachTick();
                } else if (planRequested && !PlanJob.running() && mc.player.isOnGround()) {
                    launchPlanning();
                }
            }
            case RUNNING -> runTick();
            case PAUSED -> {
                if (awaiting != null && ctx.tick % 10 == 0) checkAwaiting();
            }
            default -> {
            }
        }
        if (ctx.tick % 20 == 0 && (mode == Mode.RUNNING || mode == Mode.PAUSED)) refreshProgress();
        // whatever happened this tick, the movement packet carries the view the player really has
        if (mode == Mode.PLANNING || mode == Mode.RUNNING || mode == Mode.REPLANNING) ctx.aim.finishTick(mc.player);
        else ctx.aim.release();
    }

    private void runTick() {
        runningTicks++;
        ClientPlayerEntity p = mc.player;
        closeSignEditor();
        String danger = safety(p);
        if (danger != null) {
            pause(danger, danger.startsWith("you fell"));
            return;
        }
        // The stuck watchdog (Stage 6). Waiting for the OWNER (a screen, eating, a chest that still holds items) is not time spent; and it only counts while
        // the plan still has a block to place or to mine - the clean-up at the end (scaffold down, drops picked up) cannot be "stuck" on a block.
        boolean ownersTurn = mc.currentScreen != null || action instanceof RestockAction || action instanceof WaterRefillAction
            || action instanceof AuxiliaryPlanAction || action instanceof OwnedWaterPool.ReadyAction || p.isUsingItem()
            || (waiting != null && (waiting.contains("holds items") || waiting.contains("hold items")));
        watchdog.hold(ownersTurn);
        watchdog.arm(hardWorkLeft(), runningTicks);
        if (watchdog.tripped(runningTicks) && !ownersTurn) {
            onStuck();
            return;
        }
        if (mc.currentScreen != null && !ctx.ownScreen && ctx.tick > ctx.expectScreenUntil) { // (the container screen the executor opened itself to look inside is not a reason to stop: LESSONS.md S5-18)
            ctx.keys.releaseMovement(mc);
            waiting = "Close the open screen to continue.";
            return;
        }
        if (mc.cameraEntity != p) {
            ctx.keys.releaseMovement(mc);
            waiting = "Turn off Freecam (the camera must be the player) to continue.";
            return;
        }
        if (p.isUsingItem()) { // eating (the player himself, or an auto-eat mod): standing still, nothing swapped, until it is done
            ctx.keys.releaseMovement(mc);
            ctx.aim.hold(p);
            waiting = "Eating: waiting until it is done.";
            return;
        }
        String reverted = checkPendingBreaks();
        if (reverted != null) {
            replan(reverted);
            return;
        }
        if (awaitBreakConfirmations((stockCleanupPlan || stopAfterScaffoldCleanup != null) && action == null)) return;
        if (ctx.tick % 10 == 0) {
            String changed = worldChange();
            if (changed != null) {
                replan(changed);
                return;
            }
        }
        // Two rounds: a step that finishes hands over to the next one in the same tick (a tick between two steps did nothing for anyone).
        for (int round = 0; round < 2; round++) {
            if (action == null) {
                action = nextAction();
                if (mode != Mode.RUNNING) return;
                if (action == null) {
                    if (!ctx.pendingBreaks.isEmpty() || partialScaffold != null) return;
                    if (stopAfterScaffoldCleanup != null) {
                        pauseAfterWalkFailure("cleanup finished");
                        return;
                    }
                    if (stockCleanupPlan) {
                        stockCleanupPlan = false;
                        replan("after full scaffold stock cleanup", false);
                        return;
                    }
                    finishBuild();
                    return;
                }
                lastWaitLogged = "";
            }
            if (testHangAt != null && testHangTrips > 0 && action != null && testHangAt.equals(action.pos)) { // (self-test only: a hung action, frozen from its very first tick)
                ctx.keys.releaseMovement(mc);
                ctx.walker.cancel();
                waiting = "(self-test: this action hangs)";
                return;
            }
            if (ctx.walker.isActive()) {
                if (action != null) action.walkTicks++; // (the cleanup timing table: the walk to the spot belongs to the action it is for)
                // A walk to the next scaffold block / wrong block: the vanilla break cooldown of the block before runs down on the way, like a held mouse button
                if (action instanceof BreakAction || action instanceof BreakWorldAction) MiningFlow.burnCooldown(ctx, mc.player);
                switch (ctx.walker.tick()) {
                    case MOVING -> {
                        waiting = null;
                        hintNow = ctx.walker.goal();
                        return;
                    }
                    case ARRIVED -> {
                        prevFloor = ctx.floor(); // he walked here on purpose: not "displaced"
                        walkFailures = 0;
                        return;
                    }
                    case FAILED -> {
                        walkFailed();
                        return;
                    }
                    default -> {
                    }
                }
            }
            String moved = displaced();
            if (moved != null) {
                replan(moved);
                return;
            }
            handle(action.tick(ctx));
            if (action != null || mode != Mode.RUNNING) return;
        }
    }

    /** The walker could not get the player where the plan wants him. */
    private void walkFailed() {
        String kind = ctx.walker.failKind(), msg = ctx.walker.failMessage();
        if (action != null && action.walkFailed(ctx, kind, msg)) return; // e.g. a dropped block nobody can walk to: forget it
        StandHint failedGoal = ctx.walker.goal();
        boolean newVeto = false;
        if (action != null && action.index >= 0 && failedGoal != null) {
            BlockPos floor = failedGoal.floor();
            var veto = new com.smartbuilder.planner.MoveVeto(action.step.pos(), new Pos(floor.getX(), floor.getY(), floor.getZ()));
            if (!moveVetoes.contains(veto)) {
                moveVetoes.add(veto);
                newVeto = true;
                log.warn("MOVE VETO: " + veto.target() + " from floor " + veto.stand() + " (" + kind + "): " + msg);
            }
        }
        if (stopAfterScaffoldCleanup != null) {
            pauseAfterWalkFailure("cleanup walk failed: " + msg);
            return;
        }
        walkFailures++;
        // Three strikes for the block this walk was for (PATH_BLOCKED): the third gives the block up and the build goes on without it
        if (action != null && strikeAndMaybeGiveUp(action, "MOVE_STUCK", "the walker cannot go there (" + kind + "): " + msg)) return;
        if (walkFailures >= 3 || "MOVE_STUCK".equals(kind) && !newVeto) {
            action = null;
            if (temps.isEmpty() || partialScaffold != null) {
                pause("MOVE_STUCK: " + msg, true);
            } else {
                settlePendingBreaks();
                releaseAll();
                stopAfterScaffoldCleanup = "MOVE_STUCK: " + msg;
                cleanupOnly = true;
                mode = Mode.REPLANNING;
                replans++;
                requestPlan("final scaffold cleanup after a walking failure");
            }
            return;
        }
        // the world is not what the plan expected (something blocks the way, the spot cannot be stood on): plan again from here
        replan("the walker cannot go there (" + kind + "): " + msg);
    }

    private void pauseAfterWalkFailure(String cleanupResult) {
        String failure = stopAfterScaffoldCleanup;
        stopAfterScaffoldCleanup = null;
        action = null;
        pause(failure + " | " + cleanupResult, true);
    }

    /**
     * The player stands where a trip may start: on the ground and not on a scaffold block, no follow-up click pending, not walking, and not in the middle of a
     * run of power sources / observers (a trip there would leave the redstone half done while he is away).
     */
    private boolean goodMomentForTrip() {
        ClientPlayerEntity p = mc.player;
        if (!p.isOnGround() || ctx.walker.isActive() || !finishQueue.isEmpty()) return false;
        BlockPos floor = ctx.floor();
        if (floor == null || temps.contains(floor)) return false;
        if (plan != null && stepIndex > 0 && stepIndex < plan.steps().size()) {
            Phase before = plan.steps().get(stepIndex - 1).phase(), after = plan.steps().get(stepIndex).phase();
            if (redstoneRun(before) && redstoneRun(after)) return false;
        }
        return true;
    }

    private static boolean redstoneRun(Phase ph) {
        return ph == Phase.OBSERVERS || ph == Phase.POWER;
    }

    /** The trip to make now, or null. A problem (nothing to fetch it from, an inventory without room) stops the build with the words. */
    private Action restockBeforeNext() {
        if (plan == null || (!tripRequested && !restocker.anySourceCheap())) return null;
        Restocker.Decision d = restocker.decide(stepIndex, tripRequested, tripReason);
        switch (d.kind()) {
            case NONE -> {
                tripRequested = false;
                return null;
            }
            case PROBLEM -> {
                tripRequested = false;
                log.warn("RESTOCK PROBLEM: " + d.message());
                awaiting = null;
                pause("RESTOCK: " + d.message(), false, "Fix it, then the build goes on with /sb resume.");
                return null;
            }
            default -> {
                if (!goodMomentForTrip()) return null;
                tripRequested = false;
                log.info("RESTOCK TRIP: " + d.message() + " (" + (tripReason.isEmpty() ? "the next steps need it" : tripReason) + ")");
                Chat.chatOnly(Chat.Level.INFO, "Restocking: %s.", d.message());
                UiBridge.restock(d.message());
                tripReason = "";
                return d.action();
            }
        }
    }

    /** Does a shulker box of an earlier run (the ledger) still stand in this dimension? */
    private boolean ledgerShulkerStands() {
        String dim = com.smartbuilder.restock.SourceBook.dimension(mc);
        for (com.smartbuilder.restock.ShulkerLedger.Entry e : com.smartbuilder.restock.ShulkerLedger.get(mc).open(dim)) {
            if (mc.world.getBlockState(new BlockPos(e.x(), e.y(), e.z())).getBlock() instanceof net.minecraft.block.ShulkerBoxBlock) return true;
        }
        return false;
    }

    /** A shulker box an earlier run placed and never picked up (the ledger): a trip that only breaks it and picks it up. Null if there is none. */
    private Action recoveryAction() {
        String dim = com.smartbuilder.restock.SourceBook.dimension(mc);
        List<RestockAction.StopSpec> stops = new ArrayList<>();
        for (com.smartbuilder.restock.ShulkerLedger.Entry e : com.smartbuilder.restock.ShulkerLedger.get(mc).open(dim)) {
            BlockPos pos = new BlockPos(e.x(), e.y(), e.z());
            if (!(mc.world.getBlockState(pos).getBlock() instanceof net.minecraft.block.ShulkerBoxBlock)) {
                if (mc.world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)) {
                    com.smartbuilder.restock.ShulkerLedger.get(mc).recovered(dim, e.x(), e.y(), e.z()); // (it is not there: picked up by hand since)
                    log.info("RESTOCK: the shulker box the ledger had at " + pos.toShortString() + " is not there any more: crossed out");
                }
                continue;
            }
            stops.add(new RestockAction.StopSpec(new com.smartbuilder.restock.RestockMath.Stop("recover:" + pos.toShortString(), "shulker box at " + pos.toShortString(), false,
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, true, Map.of()), com.smartbuilder.restock.ContainerKind.SHULKER_BOX, pos, null, true));
        }
        if (stops.isEmpty()) return null;
        log.warn("RESTOCK: " + stops.size() + " shulker box(es) of an earlier run still stand in the world: picking them up first");
        Chat.say(Chat.Level.WARNING, "A shulker box SmartBuilder put down earlier still stands at %s: picking it up first.", stops.get(0).pos().toShortString());
        return new RestockAction(stops, new LinkedHashMap<>(), com.smartbuilder.restock.SourceBook.get(mc), com.smartbuilder.restock.ShulkerLedger.get(mc), p -> false, settings.restockReserveSlots(), "recover");
    }

    /** Check the actual loose reserve at a safe moment, rather than trusting that every planned break returned its item. */
    private Action ensureScaffoldReserve() {
        if (plan == null || ctx.scaffold == null || stepIndex >= plan.steps().size()) return null;
        Item item = ctx.scaffold.asItem();
        boolean canRestock = goodMomentForTrip();
        BlockPos floor = ctx.floor();
        boolean nearGround = floor != null && floor.getY() <= com.smartbuilder.planner.ScaffoldBudget.highestGroundY(plan)
            && !temps.contains(floor) && mc.player.isOnGround();
        if (!nearGround) scaffoldRecovery.leftGround();
        int needed = scaffoldBudget(plan, item).before(stepIndex);
        if (needed == 0) return null;
        var materialStock = stock();
        int carried = materialStock.loose(item);
        int uncollected = ctx.scaffoldLedger.uncreditedDrops();
        boolean canCollect = settings.pickupDrops() && uncollected > 0 && mc.player.isOnGround();
        if (nearGround && scaffoldRecovery.collectGroundReserve(needed, carried, settings.pickupDrops())) {
            log.info("SCAFFOLD STOCK: topping up the ground reserve to " + needed + " (carried " + carried + ")");
            return new PickupAction(mc.player.getBlockPos(), 24, true, List.of(ctx.scaffold)).requireReturn()
                .onGroundAtOrBelow(com.smartbuilder.planner.ScaffoldBudget.highestGroundY(plan))
                .awaitDropArrival().untilStock(() -> stock().loose(item) >= needed);
        }
        var next = ScaffoldRecovery.stockNext(needed, carried, materialStock.stored(item), restocker.unknownSources(),
            !nearGround && canCollect && !scaffoldBudgetPickupTried);
        if (next == ScaffoldRecovery.StockNext.READY) return null;
        if (next == ScaffoldRecovery.StockNext.COLLECT) {
            scaffoldBudgetPickupTried = true;
            log.info("SCAFFOLD STOCK: need " + (needed - carried) + " more scaffold blocks; retrieving "
                + uncollected + " uncredited drops first");
            return new PickupAction(mc.player.getBlockPos(), 24, true, settings.scaffoldBlocks()).awaitDropArrival()
                .untilStock(() -> stock().loose(item) >= needed).requireReturn();
        }
        if (next == ScaffoldRecovery.StockNext.FETCH) {
            restocker.requireScaffold(needed);
            tripRequested = true;
            tripReason = "need " + (needed - carried) + " more scaffold blocks before the next scaffold work";
            if (nearGround && canRestock) {
                Action trip = restockBeforeNext();
                if (trip != null || mode != Mode.RUNNING) return trip;
            }
            // Storage cannot be fetched while perched on scaffold. Wait for actual carried stock rather than auto-resuming
            // from the unchanged container count; that used to cause repeated plans without a trip.
        }
        boolean elevated = !nearGround;
        boolean recoverable = !temps.isEmpty() || stock().stored(item) > 0 || restocker.unknownSources() > 0
            || settings.pickupDrops() && ctx.scaffoldLedger.uncreditedDrops() > 0;
        if (scaffoldRecovery.descend(needed, carried, elevated, recoverable)) {
            log.warn("SCAFFOLD STOCK: reserve " + needed + ", carried " + carried
                + "; coming down to recover owned scaffold or fetch stored stock before replanning");
            releaseAll();
            action = null;
            if (!temps.isEmpty()) {
                if (settings.pickupDrops() && temps.size() > 1) {
                    partialScaffold = ScaffoldRecovery.Partial.start(needed, carried, temps.size());
                    Set<Pos> access = new HashSet<>();
                    for (PlanStep step : plan.steps().subList(stepIndex, plan.steps().size())) {
                        if (step.stand() != null) access.add(step.stand());
                        if (step.neighbor() != null) access.add(step.neighbor());
                    }
                    scaffoldAccess = Set.copyOf(access);
                }
                stockCleanupPlan = true;
                cleanupOnly = true;
                mode = Mode.REPLANNING;
                requestPlan(partialScaffold != null ? "planning partial scaffold recovery" : "recovering scaffold stock through checked cleanup");
            } else startDescent();
            return null;
        }
        String text = scaffoldShortage(item, needed, carried);
        awaiting = stock().stored(item) >= needed ? null : new AwaitingItem(Map.of(item, needed), text);
        UiBridge.missing(Map.of(item, needed - carried), text);
        needsReplan = false;
        pause("MISSING_ITEM: " + text, false, "Put the scaffold blocks in your inventory, then the build continues.");
        return null;
    }

    private String scaffoldShortage(Item item, int needed, int carried) {
        return "need " + (needed - carried) + " more " + item.getName().getString().toLowerCase(Locale.ROOT)
            + " (need " + needed + " carried; have " + carried + ")";
    }

    private Plan budgetPlan;
    private Item budgetItem;
    private int budgetReserve;
    private com.smartbuilder.planner.ScaffoldBudget activeScaffoldBudget;
    private com.smartbuilder.planner.ScaffoldBudget temporaryOnlyBudget;

    private com.smartbuilder.planner.ScaffoldBudget scaffoldBudget(Plan work, Item item) {
        int reserve = module.scaffoldReserve.get();
        if (budgetPlan != work || budgetItem != item || budgetReserve != reserve) {
            activeScaffoldBudget = com.smartbuilder.planner.ScaffoldBudget.of(work, planResult.data().temps(), reserve,
                step -> scaffoldConsumed(step, item));
            temporaryOnlyBudget = com.smartbuilder.planner.ScaffoldBudget.of(work, planResult.data().temps(), reserve, step -> 0);
            budgetPlan = work;
            budgetItem = item;
            budgetReserve = reserve;
        }
        return activeScaffoldBudget;
    }

    private int scaffoldConsumed(PlanStep step, Item item) {
        if (step.type() == StepType.RESTORE) return 1; // PitLedger may use the scaffold item as the replacement.
        if (!step.type().consumesMaterials()) return 0;
        BlockState target = state(step);
        if (target == null) return 0;
        int count = 0;
        for (var need : MaterialMapper.forStep(target, step.type()).items()) if (need.item() == item) count += need.count();
        return count;
    }

    private void fullScaffoldCleanup(String why) {
        partialScaffold = null;
        scaffoldAccess = Set.of();
        scaffoldRecoveryPickup = false;
        scaffoldContinuation = false;
        stockCleanupPlan = true;
        cleanupOnly = true;
        replan("full scaffold cleanup: " + why, false);
    }

    private Action recoverScaffold() {
        if (!ctx.pendingBreaks.isEmpty() || !mc.player.isOnGround()) return null;
        Item item = ctx.scaffold.asItem();
        int goal = partialScaffold.stockGoal();
        int carried = stock().loose(item);
        if (scaffoldRecoveryPickup) {
            scaffoldRecoveryPickup = false;
            if (carried < goal) return new PickupAction(mc.player.getBlockPos(), 8, true, List.of(ctx.scaffold))
                .awaitDropArrival().untilStock(() -> stock().loose(item) >= goal).requireReturn();
        }
        PlanStep step = stepIndex < plan.steps().size() ? plan.steps().get(stepIndex) : null;
        BlockPos pos = step == null ? null : new BlockPos(step.pos().x(), step.pos().y(), step.pos().z());
        boolean ownedBreak = step != null && step.type() == StepType.BREAK_TEMP && temps.contains(pos);
        switch (partialScaffold.next(carried, stepIndex, ownedBreak)) {
            case CONTINUE -> {
                log.info("SCAFFOLD STOCK: collected enough (" + carried + " carried after " + stepIndex
                    + " breaks), leaving " + temps.size() + " supports standing");
                partialScaffold = null;
                scaffoldAccess = Set.of();
                stockCleanupPlan = false;
                scaffoldContinuation = true;
                replan("continuing after partial scaffold recovery", false);
            }
            case FULL_CLEANUP -> fullScaffoldCleanup("partial recovery left " + carried + " carried, needed " + goal);
            case BREAK -> {
                return new BreakAction(stepIndex, step, pos, mc.world.getBlockState(pos), step.action() == Plan.Action.BREAK_BELOW);
            }
        }
        return null;
    }

    private Action nextAction() {
        if (stopAfterScaffoldCleanup != null) {
            if (stepIndex >= plan.steps().size()) return null;
            PlanStep step = plan.steps().get(stepIndex);
            Pos cell = step.pos();
            BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
            return new BreakAction(stepIndex, step, pos, mc.world.getBlockState(pos), step.action() == Plan.Action.BREAK_BELOW);
        }
        if (partialScaffold != null) return recoverScaffold();
        if (stockCleanupPlan && (!ctx.pendingBreaks.isEmpty() || stepIndex >= plan.steps().size())) return null;
        if (waterPool != null) {
            String changedPool = waterPool.changedOwnedBlock(ctx);
            if (changedPool != null) { fail("WATER_POOL_OWNERSHIP", changedPool); return null; }
            Action prepare = waterPool.prepare(ctx);
            if (prepare != null) return prepare;
        }
        Action refill = refillBeforeNext();
        if (refill != null) return refill;
        if (!finishQueue.isEmpty()) return finishQueue.poll();
        if (!stockCleanupPlan && stepIndex >= finalPowerStep) {
            finalPowerStep = Integer.MAX_VALUE;
            queueFinalLeverUses();
            if (!finishQueue.isEmpty()) return finishQueue.poll();
        }
        while (plan != null && stepIndex < plan.steps().size()) {
            PlanStep s = plan.steps().get(stepIndex);
            if (s.type() == StepType.MANUAL) {
                stepIndex++;
                continue;
            }
            BlockPos pos = new BlockPos(s.pos().x(), s.pos().y(), s.pos().z());
            if (ctx.scaffold != null && aboveScaffoldGround()) {
                Pos ground = scaffoldBudget(plan, ctx.scaffold.asItem()).groundReturnBefore(stepIndex);
                if (ground != null) return new GroundReturn(s, pos);
            }
            // A previously placed shulker can hold the reserve itself. Recover it before checking loose stock.
            if (!recoveryChecked && goodMomentForTrip()) {
                recoveryChecked = true;
                Action recover = recoveryAction();
                if (recover != null) return recover;
            }
            Action scaffoldPickup = ensureScaffoldReserve();
            if (scaffoldPickup != null || mode != Mode.RUNNING) return scaffoldPickup;
            Action trip = restockBeforeNext();
            if (trip != null || mode != Mode.RUNNING) return trip;
            boolean temp = s.type() == StepType.PLACE_TEMP;
            if (s.type() == StepType.RESTORE) { // Stage 6: fill a pit cell again
                Action restore = restoreAction(s, pos);
                if (restore != null) return restore;
                if (mode != Mode.RUNNING) return null; // (it failed with a message)
                stepIndex++;
                continue;
            }
            switch (s.action()) {
                case CLICK -> {
                    return new PlaceAction(stepIndex, s, pos, state(s), temp).withPlacementCheck(ctx);
                }
                case JUMP_PLACE_BELOW -> {
                    return new JumpPlaceAction(stepIndex, s, pos, state(s), temp);
                }
                case BREAK -> {
                    return new BreakAction(stepIndex, s, pos, mc.world.getBlockState(pos), false);
                }
                case BREAK_BELOW -> {
                    return new BreakAction(stepIndex, s, pos, mc.world.getBlockState(pos), true);
                }
                case MINE -> {
                    if (s.breakKind() == Plan.BreakKind.OPEN) { // Stage 6: a pit is only ever dug in plain ground, and what is dug is what goes back
                        BlockState now = mc.world.getBlockState(pos);
                        if (!now.isAir() && !com.smartbuilder.export.BlockRulesMapper.rulesFor(now).diggable()) {
                            replan("the block at " + pos.toShortString() + " is not plain ground any more (" + PlanReport.stateText(now) + "): no pit is dug there");
                            return null;
                        }
                        pits.dug(pos, now);
                    }
                    return new BreakWorldAction(stepIndex, s, pos, mc.world.getBlockState(pos));
                }
                default -> stepIndex++;
            }
        }
        if (waterPool != null && module.cleanupWaterRefillPool.get()) {
            Action cleanupPool = waterPool.cleanup(ctx);
            if (cleanupPool != null) return cleanupPool;
        }
        return null;
    }

    /** Switch the levers only after the parts they can move or power are installed. */
    private void queueFinalLeverUses() {
        List<BlockPos> switches = targets.entrySet().stream()
            .filter(e -> !givenUp.containsKey(e.getKey()) && e.getValue().isOf(Blocks.LEVER)
                && FollowUp.needsLeverUse(e.getValue(), mc.world.getBlockState(e.getKey())))
            .map(Map.Entry::getKey).toList();
        if (switches.isEmpty() || !constructionReadyForPower()) return;
        String refusal = finalPowerRefusal();
        for (BlockPos pos : switches) {
            if (refusal != null) {
                needsManual.put(pos, refusal);
                log.warn("FINAL POWER at " + pos.toShortString() + ": " + refusal);
                continue;
            }
            BlockState target = targets.get(pos);
            finishQueue.add(finishAction(pos, target, StepType.PLACE).withFinalPowerCheck(() -> {
                if (!constructionReadyForPower() || !FollowUp.needsLeverUse(target, mc.world.getBlockState(pos))) {
                    return "the build or lever changed before activation";
                }
                return finalPowerRefusal();
            }, leverPlacementStands.get(pos)));
        }
    }

    private String finalPowerRefusal() {
        var snapshot = PlanExporter.build(name, targetSet, mc.world, ctx.planningFeet(), List.copyOf(temps));
        if (snapshot.unloadedChunks() > 0) return "UNSAFE_REDSTONE: the area around the power circuit is not fully loaded";
        var data = snapshot.data();
        if (data.rules().stream().noneMatch(r -> r.redstone().kind() == com.smartbuilder.planner.Redstone.Kind.TNT)) return null;
        var tnt = com.smartbuilder.planner.validate.PlanValidator.poweredStandingTnt(data.toPlanInput(module.plannerConfig().withRedstoneGuard(true)));
        return tnt == null ? null : "UNSAFE_REDSTONE: activating the circuit could power TNT at " + tnt;
    }

    private boolean constructionReadyForPower() {
        return targets.entrySet().stream().allMatch(e -> e.getValue().isOf(Blocks.PISTON_HEAD) || isConstructionRight(e.getKey()));
    }

    /** The next budget starts only after the player physically walks back to ground. */
    private static final class GroundReturn extends Action {
        GroundReturn(PlanStep step, BlockPos pos) {
            super(-1, step, pos, null);
        }

        @Override Status tick(ExecContext c) {
            BlockPos floor = c.floor();
            if (c.player().isOnGround() && floor != null && floor.getY() <= hint.floor().getY() && !c.temps.contains(floor)) {
                return Status.done("back on the ground");
            }
            return Status.walk(hint, describe());
        }

        @Override String describe() { return "Return to the ground before the next climb"; }
    }

    /**
     * Stage 6: the action that fills pit cell {@code pos} again, or null (the cell is left as it is: nothing is known about it; or the build failed because
     * nothing in the inventory fits). What goes back is chosen NOW, from the inventory ({@link PitLedger#choose}); a drop lying near the pit is walked to first.
     */
    private Action restoreAction(PlanStep s, BlockPos pos) {
        BlockState fromPlan = null;
        try {
            fromPlan = stateByName.get(planResult.data().stateName(s.stateId()));
        } catch (RuntimeException e) {
            // (a state the plan file has no name for: only the ledger knows it)
        }
        BlockState dugState = pits.dugState(pos, fromPlan);
        if (dugState == null) {
            log.warn("PIT: nothing is known about what was dug at " + pos.toShortString() + ": the cell is left as it is");
            return null;
        }
        BlockState put = PitLedger.choose(dugState, InventoryCounter.count(mc.player), settings.scaffoldBlocks());
        if (put == null) {
            Action pickup = pits.pickupFor(ctx, pos, dugState, settings.scaffoldBlocks(), settings.pickupDetour());
            if (pickup != null) return pickup;
            fail("MISSING_ITEM", "Nothing in your inventory fits the pit at " + pos.toShortString() + " (it held " + PlanReport.stateText(dugState) + "; its drop, or a scaffold block, would do). "
                + "Put a block in that hole yourself, get some dirt or cobblestone, then type /sb resume.");
            return null;
        }
        pits.chose(pos, put);
        return new PlaceAction(stepIndex, s, pos, put, false).withPlacementCheck(ctx);
    }

    private void handle(Status s) {
        switch (s.kind()) {
            case RUNNING -> {
                waiting = null;
                hintNow = action.hint;
            }
            case WAITING -> {
                waiting = s.message();
                hintNow = s.hint() != null ? s.hint() : action.hint;
                action.rec.waitingTicks++;
                if (!waiting.equals(lastWaitLogged)) {
                    log.info("step #" + (action.index + 1) + " waiting: " + waiting);
                    lastWaitLogged = waiting;
                }
            }
            case WALK -> {
                waiting = null;
                hintNow = s.hint();
                ctx.walker.goTo(s.hint(), (action.index >= 0 ? "step #" + (action.index + 1) + ": " : "") + s.message(), s.lookYaw(), s.lookPitch());
            }
            case DONE -> stepDone(s.message());
            case REPLAN -> {
                log.warn(action.rec.line(action.index, action.step, action.pos, action.target, "RE-PLAN: " + s.message()));
                if (action.failedNeighbour != null && unclickable.add(action.failedNeighbour.toImmutable())) {
                    log.warn("The next plan will not click " + action.failedNeighbour.toShortString() + " (no click on it worked from the planned spot)");
                }
                if (action.failedBreakStand != null) {
                    com.smartbuilder.planner.BreakVeto veto = new com.smartbuilder.planner.BreakVeto(new Pos(action.pos.getX(), action.pos.getY(), action.pos.getZ()),
                        new Pos(action.failedBreakStand.getX(), action.failedBreakStand.getY(), action.failedBreakStand.getZ()));
                    if (!breakVetoes.contains(veto)) {
                        breakVetoes.add(veto);
                        log.warn("The next plan will not break " + action.pos.toShortString() + " from the stand " + action.failedBreakStand.toShortString()
                            + " (no click on it worked from the planned spot)");
                    }
                }
                if (strikeAndMaybeGiveUp(action, null, s.message())) return; // the third strike: this block is given up and the plan goes on without it
                replanFor(action, s.message());
            }
            case FAIL -> {
                if (action instanceof AuxiliaryPlanAction || action instanceof OwnedWaterPool.ReadyAction || action instanceof WaterRefillAction) {
                    log.error("AUXILIARY STOPPED: " + s.failKind() + ": " + s.message());
                    fail(s.failKind(), s.message());
                    return; // retain the schematic plan; never disguise an auxiliary failure as a replan
                }
                if (action instanceof RestockAction ra) { // the trip cannot go on (a shulker box that cannot be found...): the build stops with the words, never silently
                    log.error("RESTOCK STOPPED: " + s.message());
                    action = null;
                    ra.cancel(ctx);
                    pause("RESTOCK: " + s.message(), true, "Look at the place named, then type /sb resume.");
                    return;
                }
                log.error(action.rec.line(action.index, action.step, action.pos, action.target, "FAILED " + s.failKind() + ": " + s.message()));
                String failKind = s.failKind();
                if ("MISSING_ITEM".equals(failKind) && action.neededItem != null) {
                    waitForItem(action.neededItem, s.message()); // stops with the exact item and count, goes on by itself when it is back
                } else if (recoverable(failKind)) {
                    // Stage 6: a failed action is a strike, not the end of the build. The click the plan tried is forbidden for the next plan, which starts from
                    // the real world; the third strike gives the block up.
                    if (action.step != null && action.step.neighbor() != null && !(action instanceof BreakAction)) {
                        unclickable.add(new BlockPos(action.step.neighbor().x(), action.step.neighbor().y(), action.step.neighbor().z()));
                    }
                    if (strikeAndMaybeGiveUp(action, failKind, s.message())) return;
                    replanFor(action, failKind + ": " + s.message());
                } else {
                    fail(failKind, s.message());
                }
            }
        }
    }

    private void stepDone(String note) {
        Action a = action;
        action = null;
        waiting = null;
        if (a instanceof GroundReturn) return;
        if (a instanceof AuxiliaryPlanAction auxiliary) {
            auxiliary.completed();
            watchdog.rearm(runningTicks);
            return;
        }
        if (a instanceof OwnedWaterPool.ReadyAction) {
            refillSite = WaterRefillSites.locate(ctx, waterPool.sources());
            if (refillSite == null) { fail("WATER_POOL", "The made pool has no reachable dry refill stand"); return; }
            com.smartbuilder.materials.WaterSupplyPolicy.certifyPool(mc.world, targetSet.min(), targetSet.max(), refillSite.source(), ctx.scaffold.asItem(),
                module.cleanupWaterRefillPool.get() ? waterPool.cleanupReserve() : 0);
            log.info("WATER POOL READY: four actual sources; two seed buckets used; refilling from " + refillSite.source().toShortString());
            // Both seed buckets are now empty. Refill one before the new plan's
            // material preflight, so the carried requirement is met by a real bucket.
            if (stock().loose(net.minecraft.item.Items.WATER_BUCKET) == 0) {
                if (!startRefill(null)) { fail("WATER_POOL", "The ready pool could not refill a seed bucket from a dry stand"); return; }
                planAfterPoolRefill = true;
            } else {
                mode = Mode.PLANNING;
                requestPlan("Preserving dry round trips to the owned water pool");
            }
            watchdog.rearm(runningTicks);
            return;
        }
        if (a instanceof WaterRefillAction) {
            log.info("WATER REFILL: " + note);
            action = afterWaterRefill;
            afterWaterRefill = null;
            if (planAfterPoolRefill) {
                planAfterPoolRefill = false;
                mode = Mode.PLANNING;
                requestPlan("Preserving dry round trips to the owned water pool");
            }
            watchdog.rearm(runningTicks);
            return;
        }
        if (a instanceof RestockAction ra) { // a trip is over: walk back (the approach does it) and plan again from where the player really is
            log.info("RESTOCK TRIP done: " + note);
            restocker.tripDone(ra);
            Chat.say(Chat.Level.INFO, "Restocked: %s.", ra.summary());
            watchdog.rearm(runningTicks);
            acks.reset();
            releaseAll();
            mode = Mode.REPLANNING;
            reason = "after restocking";
            approachOrPlan("after the restock trip");
            return;
        }
        if (a instanceof PickupAction pa) {
            log.info("PICKUP: " + note + " | " + a.rec.ticks + " ticks" + (a.walkTicks > 0 ? " + " + a.walkTicks + " walking" : "") + (a.rec.extra.isEmpty() ? "" : " | " + String.join("; ", a.rec.extra)));
            cleanup.pickup(a.rec.ticks + a.walkTicks);
            if (scaffoldPreflightPickup) {
                scaffoldPreflightPickup = false;
                mode = Mode.PLANNING;
                onPlanned(planResult);
            }
            return;
        }
        if (a instanceof BreakAction ba) {
            int[] spent = ba.spentTicks();
            cleanup.block(ba.below(), spent, ba.pos.toShortString());
            a.rec.extra.add("ticks: " + CleanupClock.line(spent));
        }
        log.info(a.rec.line(a.index, a.step, a.pos, a.target, "OK: " + note));
        totalRetries += a.rec.retries;
        activeTicks += a.rec.ticks - a.rec.waitingTicks;
        boolean already = a.rec.extra.contains("already there") || a.rec.extra.contains("already gone");
        // A target cell can contain our helper scaffold when a replan starts.
        // Both kinds of planned removal advance its expected world state; an
        // unanswered or rejected break remains covered by pendingBreaks.
        if ((a instanceof BreakAction || a instanceof BreakWorldAction) && remaining.containsKey(a.pos))
            remaining.put(a.pos, Blocks.AIR.getDefaultState());
        boolean restore = a.step != null && a.step.type() == StepType.RESTORE;
        // Stage 6: the speed is measured over every step; the watchdog's clock starts again only for REAL progress (a block of the build placed, a block of
        // the world mined, a pit cell filled) - scaffold work never resets it (LESSONS.md R7)
        if (a.index >= 0) speed.stepDone(runningTicks);
        boolean realProgress = !already && a.index >= 0 && a.step != null
            && ((a instanceof PlaceAction || a instanceof JumpPlaceAction) && a.step.type() != StepType.PLACE_TEMP || a instanceof BreakWorldAction);
        if (realProgress) {
            scaffoldRecovery.targetProgress();
            watchdog.progress(runningTicks);
            stuck = null;
        }
        if (a instanceof PlaceAction || a instanceof JumpPlaceAction || a instanceof BreakWorldAction) strikes.forgive(blockKey(a));
        if (restore) log.info(pits.restored(a.pos));
        if (a instanceof PlaceAction || a instanceof JumpPlaceAction) {
            boolean temp = a.step.type() == StepType.PLACE_TEMP;
            if (a.index >= 0 && !temp && !already && a.target != null && a.target.isOf(Blocks.LEVER)
                && FollowUp.needsLeverUse(a.target, mc.world.getBlockState(a.pos)) && mc.player.isOnGround()) {
                // Preserve the exact last eye before a different final switch changes where we stand.
                BlockPos floor = ctx.floor();
                if (floor != null) leverPlacementStands.put(a.pos,
                    new StandHint(mc.player.getX(), mc.player.getY(), mc.player.getZ(), floor, false));
            }
            if (!temp && !restore && pitRepairs.containsKey(a.pos)) { // a hole filled again by the sweep's repair plan: no block of the schematic
                remaining.remove(a.pos);
                pitRepairs.remove(a.pos);
                log.info(pits.restored(a.pos));
            } else if (!temp && !restore) { // (a pit cell filled again is not a block of the build)
                if (!outsideSeals.containsKey(a.pos) && a.step.type() != StepType.PREPARE_WATER && a.step.type() != StepType.PLACE_DRY) done.add(a.pos);
                if (a.step.type() == StepType.PREPARE_WATER || a.step.type() == StepType.PLACE_DRY) remaining.put(a.pos, mc.world.getBlockState(a.pos));
                else remaining.remove(a.pos);
            }
            if (!already && !restore) placed++;
            if (a instanceof JumpPlaceAction && !already) jumps++;
            for (String x : a.rec.extra) if (x.endsWith("follow-up click(s)")) followUps += Integer.parseInt(x.substring(0, x.indexOf(' ')));
            // A block pillared under the feet (a repeater, comparator, trapdoor...) still needs its follow-up clicks (delay, mode, open): the
            // jump only placed it (NEW AUTO BREWER: a repeater ended with delay 1 instead of 4). They are made next, from a spot the walker reaches.
            if (a instanceof JumpPlaceAction && !temp && !already && FollowUp.duringConstruction(a.target, mc.world.getBlockState(a.pos)) != null) {
                finishQueue.addFirst(a.step.type() == StepType.PLACE_DRY
                    ? finishAction(a.pos, a.target, StepType.PLACE_DRY) : finishAction(a.pos));
            }
        }
        if (a instanceof BreakAction && !already) {
            broken++;
            scaffoldBudgetPickupTried = false;
            if (partialScaffold != null) scaffoldRecoveryPickup = true;
            // Natural pickup happens while working. A collection route is only
            // requested by ensureScaffoldReserve when real carried stock is short.
        }
        if (a instanceof BreakWorldAction) {
            if (!already) brokenWorld++;
            Block repair = repairBreaks.remove(a.pos);
            if (repair != null && !already) {
                int needed = remainingNeed(repair.asItem());
                if (stock().loose(repair.asItem()) < needed)
                    finishQueue.addFirst(PickupAction.repair(a.pos, repair, () -> stock().loose(repair.asItem()) >= needed));
            }
        }
        if (a.index >= 0) stepIndex = a.index + 1;
        stepsDone++;
        saveProgress("running");
        if (stepMode) pause("one step done (/sb step) - type /sb step for the next one, or /sb resume to go on", false);
    }

    // ================================================================== watching the world and the player

    /** The tick the vanilla sign editor was first seen open (-1: not open). */
    private int signScreenSince = -1;
    /** A hand reads the sign editor for about a third of a second before it presses Escape. */
    private static final int SIGN_SCREEN_TICKS = 6;

    /**
     * Placing a sign makes the server open vanilla's sign EDITOR on the client (Bone Bottem has nineteen signs: the build paused at every one of them, waiting for the owner
     * to close a screen he never asked for). A person presses Escape; so does the builder - after a short moment, and the sign stays without text, as the schematic's signs
     * do (CLAUDE.md: signs, text skipped). Closing the editor sends the (empty) sign update exactly as Escape does. It is not a reason to pause ({@link #safety}).
     */
    private void closeSignEditor() {
        net.minecraft.client.gui.screen.Screen s = mc.currentScreen;
        if (!(s instanceof net.minecraft.client.gui.screen.ingame.AbstractSignEditScreen)) {
            signScreenSince = -1;
            return;
        }
        if (signScreenSince < 0) signScreenSince = ctx.tick;
        if (ctx.tick - signScreenSince >= SIGN_SCREEN_TICKS) {
            s.close();
            signScreenSince = -1;
        }
    }

    /** Damage, a fall, a screen opened, the window lost focus: the reason to pause now, or null. */
    private String safety(ClientPlayerEntity p) {
        String r = null;
        float h = p.getHealth();
        if (lastHealth >= 0 && h < lastHealth - 1e-3) r = String.format(Locale.ROOT, "you took damage (health %.1f -> %.1f)", lastHealth, h);
        lastHealth = h;
        if (r == null && p.fallDistance > 3) r = String.format(Locale.ROOT, "you fell more than 3 blocks (%.1f)", p.fallDistance);
        boolean open = mc.currentScreen != null;
        if (r == null && open && !screenWasOpen && !ctx.ownScreen && ctx.tick > ctx.expectScreenUntil && !(mc.currentScreen instanceof com.smartbuilder.ui.screen.SmartBuilderScreen)
            && !(mc.currentScreen instanceof net.minecraft.client.gui.screen.ingame.AbstractSignEditScreen)) r = ScreenWords.reason(mc.currentScreen); // "game menu open", never a class name
        screenWasOpen = open;
        boolean lost = !mc.isWindowFocused();
        if (r == null && settings.pauseOnFocusLoss() && lost && !focusWasLost) r = "the game window lost focus";
        focusWasLost = lost;
        return r;
    }

    private void resetSafetyEdges() {
        screenWasOpen = mc.currentScreen != null;
        focusWasLost = !mc.isWindowFocused();
        lastHealth = mc.player == null ? -1 : mc.player.getHealth();
        prevFloor = null;
    }

    /**
     * The world compared with what the plan expects: blocks already done must still be right, this build's scaffold must still be
     * there, and cells still to fill must hold what they held when the plan was made. A difference (or null) in words.
     */
    private String worldChange() {
        BlockPos skip = action == null ? null : action.pos;
        // a piston is moving blocks right now (it takes 2 ticks): judge the result at the next look, not the half-moved world
        for (BlockPos d : targets.keySet()) if (mc.world.getBlockState(d).isOf(Blocks.MOVING_PISTON)) return null;
        for (BlockPos d : done) {
            if (d.equals(skip)) continue;
            BlockState t = targets.get(d), now = mc.world.getBlockState(d);
            if (!StateMatch.acceptsPlacement(t, now, mc.world, d) && !regrows(d, now)) {
                return "the block at " + d.toShortString() + " changed: target " + PlanReport.stateText(t) + ", now " + PlanReport.stateText(now);
            }
        }
        for (java.util.Iterator<BlockPos> it = temps.iterator(); it.hasNext(); ) {
            BlockPos t = it.next();
            if (t.equals(skip)) continue;
            BlockState now = mc.world.getBlockState(t);
            if (!isScaffold(now)) {
                it.remove(); // it is not ours any more: forget it, or every following plan would trip over the same ghost
                return "the scaffold block at " + t.toShortString() + " is gone (now " + PlanReport.stateText(now) + ")";
            }
        }
        for (Map.Entry<BlockPos, BlockState> e : remaining.entrySet()) {
            BlockPos p = e.getKey();
            if (p.equals(skip)) continue;
            BlockState now = mc.world.getBlockState(p);
            if (now.getBlock() == e.getValue().getBlock()) continue;
            if (temps.contains(p) && isScaffold(now)) continue; // our own helper block stands in a cell of the build for a moment (a hopper facing another hopper)
            BlockState t = targets.get(p);
            if (t != null && StateMatch.expectedFluidBeforePlacement(t, now)) continue;
            if (t != null && StateMatch.acceptsPlacement(t, now, mc.world, p)) continue; // placed by hand: the step will find it done
            return "something appeared at " + p.toShortString() + ": " + PlanReport.stateText(now) + " (was " + PlanReport.stateText(e.getValue()) + ")";
        }
        return null;
    }

    /**
     * The server's answer to the breaks the executor did not wait for ({@link ExecContext#pendingBreaks}). An answer that arrived (the acknowledgement and one
     * tick) settles it: the cell is empty (fine) or the block is back (the server refused the break: the block is a scaffold block of
     * this build again, so it is in the list and the next plan takes it down). Returns the reason to re-plan, or null.
     */
    private String checkPendingBreaks() {
        String reason = null;
        for (java.util.Iterator<ExecContext.PendingBreak> it = ctx.pendingBreaks.iterator(); it.hasNext(); ) {
            ExecContext.PendingBreak pb = it.next();
            if (!pb.answer().confirmed(acks, ctx.tick)) continue;
            it.remove();
            BlockState now = mc.world.getBlockState(pb.pos());
            if (now.isAir() || now.isReplaceable()) continue;
            // only the block that was broken counts as "put back": the next step may already have placed the right block into a cell it had just mined
            if (!(pb.scaffold() ? isScaffold(now) : now == pb.was())) continue;
            if (pb.scaffold()) ctx.scaffoldRecovered(pb.pos());
            log.warn("The server put the broken block back at " + pb.pos().toShortString() + " (" + PlanReport.stateText(now) + ", " + (pb.answer().acked() ? "answered" : "no answer within " + settings.verifyTicks() + " ticks") + ")");
            if (reason == null) reason = "the server put the block back at " + pb.pos().toShortString() + " (the break was turned down)";
        }
        return reason;
    }

    /** Settles every break that is still waiting for its answer, now (before a plan is made from the world: a block that came back must be in it). */
    private void settlePendingBreaks() {
        for (var it = ctx.pendingBreaks.iterator(); it.hasNext();) {
            ExecContext.PendingBreak pb = it.next();
            if (!pb.answer().confirmed(acks, ctx.tick)) continue;
            BlockState now = mc.world.getBlockState(pb.pos());
            if (!(now.isAir() || now.isReplaceable()) && pb.scaffold() && isScaffold(now)) ctx.scaffoldRecovered(pb.pos());
            it.remove();
        }
    }

    /** Keep normal break pipelining, but stop advancing when the server falls behind. */
    private boolean awaitBreakConfirmations(boolean planning) {
        int oldest = 0;
        for (var pending : ctx.pendingBreaks) oldest = Math.max(oldest, pending.answer().waited(ctx.tick));
        if (ctx.pendingBreaks.isEmpty() || !planning && oldest <= settings.verifyTicks()) return false;
        ctx.walker.cancel();
        ctx.keys.releaseAll(mc);
        ctx.aim.hold(mc.player);
        MiningHold.release();
        if (mc.interactionManager != null) mc.interactionManager.cancelBlockBreaking();
        if (watchdog != null) watchdog.rearm(runningTicks);
        waiting = "Waiting for the server to confirm broken blocks.";
        if (oldest > 400) pause("The server has not confirmed broken blocks for 20 seconds. Resume when it responds.", true);
        return true;
    }

    /** The player left his scaffold pillar (jumped or fell down) without the plan doing it: the plan's next stands may be unreachable. */
    private String displaced() {
        ClientPlayerEntity p = mc.player;
        if (!p.isOnGround()) return null;
        BlockPos floor = ctx.floor();
        if (floor == null) return null;
        String r = null;
        if (!(action != null && action.movingPlayer()) && prevFloor != null && temps.contains(prevFloor) && !floor.equals(prevFloor)
            && floor.getY() < prevFloor.getY()) {
            // walking or dropping down on purpose is fine when the next planned spot is lower anyway (the plan drops up to 3 blocks)
            StandHint next = action == null ? null : action.hint;
            boolean planGoesDown = next != null && next.floor().getY() < prevFloor.getY();
            if (!planGoesDown) {
                r = "you came down from the scaffold at " + prevFloor.toShortString() + " (now on " + floor.toShortString() + "): the plan expected you to stay up there";
            }
        }
        prevFloor = floor;
        return r;
    }

    // ================================================================== Stage 6: the stuck watchdog, three strikes, waiting for an item

    /** Most strikes of kind SERVER_REJECTED over a whole build: past that the build stops instead of hammering a server that turns everything down. */
    private static final int MAX_SERVER_REJECTIONS = 8;

    /** Does the step place a block of the build, mine a block of the world or fill a pit (the work that counts as progress)? */
    private static boolean isHardStep(PlanStep st) {
        return st.type().consumesMaterials() || st.type() == StepType.BREAK_WORLD || st.type() == StepType.RESTORE;
    }

    /** Is there still a block to place, to mine or to fill (the watchdog is only armed then)? */
    private boolean hardWorkLeft() {
        if (plan == null || stopAfterScaffoldCleanup != null) return false;
        if (stepIndex < hardLeftFrom.length && hardLeftFrom[stepIndex] > 0) return true;
        for (Action a : finishQueue) if (a instanceof PlaceAction) return true;
        return false;
    }

    /** What the three-strike rule counts per: the block and what is done to it. The same on every re-plan, pause and relog of this session. */
    private static String blockKey(Action a) {
        return (a instanceof BreakWorldAction ? "mine " : "place ") + a.pos.toShortString() + " " + (a.target == null ? "?" : PlanReport.stateText(a.target));
    }

    private static String placeKey(BlockPos pos, BlockState state) {
        return "place " + pos.toShortString() + " " + PlanReport.stateText(state);
    }

    /** An action whose failure is a strike against a block of the build: three strikes give the block up (scaffold work and pick-ups have other limits). */
    private static boolean givesUpAble(Action a) {
        if (a == null || a.step == null || a.pos == null) return false;
        if (a instanceof BreakWorldAction) return true;
        if (a instanceof PlaceAction || a instanceof JumpPlaceAction) return a.step.type().consumesMaterials() || a.step.type() == StepType.RESTORE;
        return false;
    }

    /** The failures of an action that are a strike, not the end of the build (everything the actions report except a missing item, which is a wait). */
    private static boolean recoverable(String failKind) {
        return switch (failKind == null ? "" : failKind) {
            case "PLACEMENT_FAILED", "ANTICHEAT_REJECTED", "WRONG_STATE", "JUMP_FAILED", "BREAK_FAILED", "UNSUPPORTED", "MISSING_ITEM" -> true;
            default -> false;
        };
    }

    /** A re-plan caused by the failure of {@code a}: strike-driven ones (they end in the block being given up) do not use up the loop guard. */
    private void replanFor(Action a, String why) {
        replan(why, !givesUpAble(a));
    }

    /**
     * One strike against the block of action {@code a}. Returns true when this was the third: the block is given up, the plan goes on without it (a re-plan
     * has been requested), and the caller must do nothing more.
     */
    private boolean strikeAndMaybeGiveUp(Action a, String failKind, String message) {
        // "no tool can mine it" / "not a block item" are the same on every try: three tries would only cost three plans
        return strike(a, StuckKind.classify(failKind, message), message, "UNSUPPORTED".equals(failKind));
    }

    private boolean strike(Action a, StuckKind kind, String message) {
        return strike(a, kind, message, false);
    }

    private boolean strike(Action a, StuckKind kind, String message, boolean certain) {
        if (!givesUpAble(a)) return false;
        String key = blockKey(a);
        int n = strikes.strike(key, kind, message);
        while (certain && n < StrikeLedger.MAX) n = strikes.strike(key, kind, message);
        stuck = new StuckInfo(kind, a.pos.toImmutable(), n, message);
        log.warn("STUCK " + kind + " at " + a.pos.toShortString() + " (" + (a.target == null ? "?" : PlanReport.stateText(a.target)) + "): try " + n + " of "
            + StrikeLedger.MAX + " - " + message);
        UiBridge.problem("Stuck: " + kind.words() + " at " + a.pos.toShortString() + " (try " + n + " of " + StrikeLedger.MAX + ")");
        if (kind == StuckKind.SERVER_REJECTED && ++serverRejected > MAX_SERVER_REJECTIONS) {
            action = null;
            pause("SERVER_REJECTED: the server turned down " + serverRejected + " actions in this build - stopping before the anti-cheat takes notice (see the build log), then /sb resume", true);
            return true;
        }
        if (n >= StrikeLedger.MAX) {
            giveUp(a, kind, message);
            return true;
        }
        return false;
    }

    /** The third strike: this block is left for the owner, with the reason, and the plan goes on without it. */
    private void giveUp(Action a, StuckKind kind, String why) {
        BlockPos pos = a.pos.toImmutable();
        String text = a.target == null ? "?" : PlanReport.stateText(a.target);
        boolean mine = a instanceof BreakWorldAction;
        if (a.step.type() == StepType.RESTORE) {
            givenUpOther.put(pos, new GivenUp(kind, why, "PIT_OPEN"));
        } else if (mine && !(targets.containsKey(pos) && a.step.breakKind() == Plan.BreakKind.WRONG)) {
            givenUpOther.put(pos, new GivenUp(kind, why, "TERRAIN_LEFT"));
        } else if (targets.containsKey(pos)) {
            givenUp.put(pos, new GivenUp(kind, why, kind.name()));
        }
        log.error("GIVING UP on " + text + " at " + pos.toShortString() + " after " + StrikeLedger.MAX + " tries: " + kind + " (" + kind.words() + ") - " + why);
        UiBridge.problem("Left " + text + " at " + pos.toShortString() + " for you: " + kind.words());
        Chat.chatOnly(Chat.Level.WARNING, "Giving up on %s at %d, %d, %d after %d tries (%s). The build goes on without it; it is listed at the end.", text, pos.getX(), pos.getY(),
            pos.getZ(), StrikeLedger.MAX, kind);
        replan("gave up on " + text + " at " + pos.toShortString() + " (" + kind + "): planning the rest", false);
    }

    /** What the watchdog guesses the action is stuck on, from where the action is and what it says it waits for. */
    private StuckKind classifyStuck(Action a) {
        if (ctx.walker.isActive()) return StuckKind.PATH_BLOCKED;
        switch (a.phaseName()) {
            case "ITEM":
                return StuckKind.MISSING_ITEM;
            case "CLICK_WAIT":
            case "VERIFY":
            case "LOOK_WAIT":
                return StuckKind.SERVER_REJECTED;
            default:
                return StuckKind.classify(null, waiting != null ? waiting : a.describe());
        }
    }

    /**
     * The watchdog tripped: no block was placed or mined for the limit. Stop the action, say why (one of the eight kinds), log it, and recover - the same way
     * a failed action does: a strike for the block, the click that was tried forbidden for the next plan, a plan from the real world. The third strike for a
     * block gives it up. Never silent: every step of it is a line in the build log and one in the chat.
     */
    private void onStuck() {
        Action a = action;
        long idle = watchdog.idleTicks(runningTicks);
        watchdog.rearm(runningTicks); // the recovery has a full limit to show progress before the next trip
        if (a != null && testHangAt != null && testHangAt.equals(a.pos) && testHangTrips > 0) testHangTrips--;
        boolean walking = ctx.walker.isActive();
        String doing = a != null ? a.describe() : walking ? ctx.walker.describe() : "nothing";
        StuckKind kind = a != null ? classifyStuck(a) : walking ? StuckKind.PATH_BLOCKED : StuckKind.UNREACHABLE;
        String why = "no block placed or mined for " + idle / 20 + " s while: " + doing + (waiting == null ? "" : " | " + waiting);
        log.warn("STUCK WATCHDOG " + kind + " (" + kind.words() + "): " + why);
        Chat.say(Chat.Level.WARNING, "Stuck for %d s (%s): %s. Stopping this action and planning again.", idle / 20, kind, doing);
        if (a == null) {
            replan("stuck (" + kind + "): " + why);
            return;
        }
        if (a instanceof PickupAction) { // a drop nobody can reach is no reason to hold the build: forget it
            action = null;
            ctx.walker.cancel();
            return;
        }
        if (a.step != null && a.step.neighbor() != null && kind == StuckKind.NO_FACE && !(a instanceof BreakAction)) {
            // the click the plan promised does not work: the next plan must find another way (the same remedy as a refused click)
            unclickable.add(new BlockPos(a.step.neighbor().x(), a.step.neighbor().y(), a.step.neighbor().z()));
        }
        if (strike(a, kind, why)) {
            watchdogAbandonedTarget |= givenUp.containsKey(a.pos);
            return;
        }
        replanFor(a, "stuck (" + kind + "): " + why);
    }

    /**
     * An action ran out of an item: stop with the exact item and count (CLAUDE.md "the builder STOPS and says exactly what is missing and how many"), and
     * go on BY ITSELF when the inventory holds it again ({@link #checkAwaiting}). The count is what the rest of the plan needs minus what the player carries.
     */
    private void waitForItem(net.minecraft.item.Item item, String message) {
        if (item == net.minecraft.item.Items.WATER_BUCKET && startRefill(action)) return;
        if (restocker.anySource() && missingItemTrips < 4 && restocker.sourceCounts().getOrDefault(item, 0) > 0) {
            // Stage 7: it is in a container (or a shulker box he carries): go and get it instead of waiting for the owner. From a pillar he comes down first.
            missingItemTrips++;
            tripRequested = true;
            tripReason = item.getName().getString() + " ran out";
            log.warn("MISSING_ITEM " + item.getName().getString() + ": it is in a container: restocking | " + message);
            BlockPos floor = ctx.floor();
            if (floor != null && temps.contains(floor)) {
                releaseAll();
                action = null;
                startDescent();
            } else {
                replan(item.getName().getString() + " ran out: restocking", false);
            }
            return;
        }
        int have = InventoryCounter.count(mc.player).getOrDefault(item, 0);
        int need = Math.max(remainingNeed(item), have + 1);
        String text = (need - have) + " x " + item.getName().getString() + " (the rest of the build needs " + need + ", you carry " + have + ")";
        awaiting = new AwaitingItem(Map.of(item, need), text);
        log.warn("MISSING_ITEM: " + text + " | " + message);
        UiBridge.missing(Map.of(item, need - have), text); // the toast and the events line (pause() leaves a missing item to this call)
        pause("MISSING_ITEM: " + text, false, "Put them in your inventory: the build goes on by itself (or type /sb resume).");
    }

    private boolean insideBuildBox(BlockPos p) {
        BlockPos min = targetSet.min(), max = targetSet.max();
        return p.getX() >= min.getX() && p.getX() <= max.getX() && p.getY() >= min.getY() && p.getY() <= max.getY()
            && p.getZ() >= min.getZ() && p.getZ() <= max.getZ();
    }

    private void waterSearchTick() {
        List<BlockPos> found = waterSearch.tick(mc.world, 512);
        if (!found.isEmpty()) refillSite = WaterRefillSites.locate(ctx, found);
        if (refillSite == null && !waterSearch.done()) return;
        if (refillSite != null) {
            com.smartbuilder.materials.WaterSupplyPolicy.certify(mc.world, targetSet.min(), targetSet.max(), refillSite.source());
            log.info("WATER SUPPLY: one carried bucket is enough; certified reachable source at " + refillSite.source().toShortString());
        } else if (module.makeWaterRefillPool.get()) {
            var site = RefillPoolSite.find(ctx, this::insideBuildBox, waterSearchPlan.plan());
            if (site != null) {
                waterPool = new OwnedWaterPool(site, ctx.scaffold.getDefaultState(), poolOwnershipFile(), poolOwnershipKey());
                com.smartbuilder.materials.WaterSupplyPolicy.planPool(mc.world, targetSet.min(), targetSet.max(), ctx.scaffold.asItem(), waterPool.solidItems());
                log.info("WATER SUPPLY: planned an owned 2x2 pool outside the schematic; two actual seed buckets and " + waterPool.wallItems() + " wall blocks are needed");
            } else log.info("WATER SUPPLY: no safe outside pool site; every water use requires a filled bucket");
        } else log.info("WATER SUPPLY: no reachable regenerating source outside the schematic; every water use requires a filled bucket");
        PlanJob.Result pending = waterSearchPlan;
        waterSearchPlan = null;
        waterSearch = null;
        onPlanned(pending);
    }

    private boolean startRefill(Action resume) {
        if (refillSite == null || stock().loose(net.minecraft.item.Items.BUCKET) == 0) return false;
        if (!WaterRefillSites.regenerates(mc.world, refillSite.source())) return false;
        // The radius bounds discovery at the start, not every later player
        // position. Crossing the schematic must not invalidate a certified
        // supply and force an avoidable restock/replan halfway through it.
        WaterRefillSites.Site currentSite = WaterRefillSites.locate(ctx, List.of(refillSite.source()));
        if (currentSite == null) return false;
        if (resume != null) resume.cancel(ctx);
        afterWaterRefill = resume;
        action = new WaterRefillAction(currentSite.source(), currentSite.stand(), currentSite.click());
        log.info("WATER REFILL: " + currentSite.source().toShortString() + "; resume the same plan step afterwards");
        int discoveryRadius = module.waterRefillRadius.get();
        if (currentSite.source().getSquaredDistance(mc.player.getBlockPos()) > discoveryRadius * discoveryRadius)
            log.info("WATER REFILL: certified source retained after walking beyond the discovery radius of " + discoveryRadius);
        return true;
    }

    private Action refillBeforeNext() {
        if (stock().loose(net.minecraft.item.Items.WATER_BUCKET) > 0 || remainingNeed(net.minecraft.item.Items.WATER_BUCKET) == 0) return null;
        return startRefill(null) ? action : null;
    }

    /** Paused for an item: is it back (the whole count)? Then go on, exactly like /sb resume. */
    private void checkAwaiting() {
        if (mc.player == null || awaiting == null) return;
        Map<Item, Integer> have = stock().totals(); // (an item put into a shulker box he carries is there too: a restock trip takes it out when the plan needs it)
        for (Map.Entry<Item, Integer> e : awaiting.needs().entrySet()) if (have.getOrDefault(e.getKey(), 0) < e.getValue()) return;
        String names = awaiting.needs().keySet().stream().map(i -> i.getName().getString()).collect(java.util.stream.Collectors.joining(", "));
        log.info("MISSING_ITEM solved: the inventory holds " + names + " again: the build goes on");
        Chat.say(Chat.Level.INFO, "%s is back in your inventory: the build goes on.", names);
        awaiting = null;
        resumeInternal(stepMode);
    }

    /**
     * How many of {@code item} the rest of the plan places (from the current step on), with the double slabs still to finish. For the scaffold item it is the
     * most scaffold blocks standing at one time instead (the others come back when they are broken).
     */
    private int remainingNeed(net.minecraft.item.Item item) {
        if (plan == null) return 1;
        boolean scaffold = ctx.scaffold != null && ctx.scaffold.asItem() == item;
        int sum = 0;
        for (int i = Math.max(0, stepIndex); i < plan.steps().size(); i++) {
            PlanStep st = plan.steps().get(i);
            if (st.type() == StepType.PLACE_TEMP) {
                continue;
            }
            if (st.type() == StepType.BREAK_TEMP) {
                continue;
            }
            if (!st.type().consumesMaterials()) continue;
            BlockState state = state(st);
            if (state == null) continue;
            for (BlockMaterials.ItemNeed n : MaterialMapper.forStep(state, st.type()).items()) if (n.item() == item) sum += n.count();
        }
        for (Action a : finishQueue) if (a.target != null && StateMatch.doubleSlab(a.target) && a.target.getBlock().asItem() == item) sum++;
        int poolReserve = scaffold && waterPool != null && module.cleanupWaterRefillPool.get() ? waterPool.cleanupReserve() : 0;
        return sum + (scaffold ? PlanMetrics.remainingScaffold(plan.steps(), stepIndex) : 0) + poolReserve;
    }

    // ================================================================== pause, resume, re-plan, stop, fail

    private void pause(String why, boolean replanOnResume) {
        pause(why, replanOnResume, "Type /sb resume to continue.");
    }

    private void pause(String why, boolean replanOnResume, String how) {
        if (mode != Mode.RUNNING && mode != Mode.PLANNING && mode != Mode.REPLANNING) return;
        if (stopAfterScaffoldCleanup != null) {
            why = stopAfterScaffoldCleanup + " | cleanup interrupted: " + why;
            stopAfterScaffoldCleanup = null;
            replanOnResume = true;
        }
        menuPaused = false; // whatever paused it now, the menu no longer owns the pause
        boolean wasPlanning = mode != Mode.RUNNING;
        approaching = false;
        descending = false;
        mode = Mode.PAUSED;
        reason = why;
        if (replanOnResume || wasPlanning) needsReplan = true;
        releaseAll();
        log.warn("PAUSED: " + why);
        logScaffoldLeft();
        if (!quiet) {
            Chat.chatOnly(Chat.Level.WARNING, "Paused: %s. %s", why, how);
            if (!why.startsWith("MISSING_ITEM")) UiBridge.paused(why); // (a missing item has its own toast)
        }
        saveProgress("paused: " + why);
    }

    private void resumeInternal(boolean stepMode) {
        if (sealConfirmationPlan != null) {
            Chat.say(Chat.Level.INFO, "Confirm the permanent outside blocks in Dashboard or with /sb seal confirm first.");
            return;
        }
        if (mc.world == null || mc.player == null) {
            Chat.say(Chat.Level.ERROR, "You are not in a world.");
            return;
        }
        // what went wrong with a restock trip before (no room, a container that held nothing) is tried again: the owner has done something about it
        restocker.forgetProblems();
        startTrips = 0;
        missingItemTrips = 0;
        this.stepMode = stepMode;
        if (mode == Mode.RUNNING) {
            if (stepMode) Chat.say(Chat.Level.INFO, "Will pause after the current step.");
            return;
        }
        if (mode == Mode.PLANNING || mode == Mode.REPLANNING) {
            Chat.say(Chat.Level.INFO, "Still planning; it continues by itself.");
            return;
        }
        resetSafetyEdges();
        if (mode == Mode.PAUSED && !needsReplan) {
            String changed = worldChange();
            if (changed == null) {
                mode = Mode.RUNNING;
                reason = "";
                menuPaused = false;
                log.info("RESUMED (world unchanged since the pause)");
                if (!quiet) {
                    Chat.chatOnly(Chat.Level.INFO, "Resumed%s.", stepMode ? " for one step" : "");
                    UiBridge.resumed();
                }
                return;
            }
            log.info("resume: " + changed);
        }
        // after a relog / disconnect / a fall / a failure / a change: re-read the world and plan again - never trust the old step index
        if (mode == Mode.STOPPED) { // stopped = forgotten: start afresh (the saved scaffold list is read again)
            start(stepMode);
            return;
        }
        awaiting = null; // (the owner typed it himself: the item wait is over, whatever the inventory holds)
        if (mode == Mode.DONE || mode == Mode.FAILED) {
            // the owner decided to go on: the sweep, the tries and the given-up blocks start again
            watchdog.clearReplans();
            sweepControl.reset();
            strikes.clear();
            givenUp.clear();
            givenUpOther.clear();
            givenUpRetried = false;
            serverRejected = 0;
            stuck = null;
        }
        watchdog.rearm(runningTicks);
        acks.reset();
        needsReplan = false;
        action = null;
        mode = Mode.REPLANNING;
        replans++;
        log.info("RESUME: re-reading the world and planning again");
        menuPaused = false;
        if (!quiet) {
            Chat.say(Chat.Level.INFO, "Resuming: re-reading the world and planning again...");
            UiBridge.resumed();
        }
        approachOrPlan("resume: re-reading the world");
    }

    private void replan(String why) {
        replan(why, true);
    }

    /**
     * @param countsAsLoop false for a re-plan that is paid for by the three-strike rule (a block that fails is tried three times, then given up): those cannot
     *                     go on for ever, so they must not use up the loop guard that the endless ones need
     */
    private void replan(String why, boolean countsAsLoop) {
        if (stopAfterScaffoldCleanup != null) {
            pauseAfterWalkFailure("cleanup interrupted: " + why);
            return;
        }
        if (partialScaffold != null) {
            fullScaffoldCleanup(why);
            return;
        }
        settlePendingBreaks();
        replans++;
        if (countsAsLoop) watchdog.replanned();
        releaseAll();
        action = null;
        if (watchdog.replansWithoutProgress() > MAX_REPLANS_WITHOUT_PROGRESS) {
            fail("REPLAN_LOOP", "re-planned " + (watchdog.replansWithoutProgress() - 1)
                + " times without verified schematic or repair progress; last reason: " + why);
            return;
        }
        log.warn("RE-PLAN (" + watchdog.replansWithoutProgress() + "): " + why);
        Chat.say(Chat.Level.WARNING, "Re-planning: %s", why);
        watchdog.rearm(runningTicks);
        mode = Mode.REPLANNING;
        requestPlan(why);
    }

    private void stopInternal(String why) {
        releaseAll();
        mode = Mode.STOPPED;
        reason = why;
        log.warn("STOPPED: " + why);
        logScaffoldLeft();
        menuPaused = false;
        UiBridge.stopped();
        saveProgress("stopped");
        Chat.chatOnly(Chat.Level.INFO, "Stopped.%s", temps.isEmpty() ? "" : " " + temps.size() + " scaffold block(s) of this build are still in the world; /sb start removes them.");
        dispose();
    }

    private void fail(String kind, String message) {
        releaseAll();
        mode = Mode.FAILED;
        reason = kind + ": " + message;
        log.error("BUILD STOPPED - " + kind + ": " + message);
        logScaffoldLeft();
        Chat.chatOnly(Chat.Level.ERROR, "Stopped (%s): %s", kind, message);
        UiBridge.problem("Build stopped: " + UiBridge.friendly(kind + ": " + message));
        Path f = log.currentFile();
        if (f != null) Chat.chatOnly(Chat.Level.INFO, "Details in the build log: %s", f);
        saveProgress("failed: " + kind);
        // The test game can exit this tick. Flush the buffered final frames and
        // packets now; waiting for another build/dispose loses the last break.
        MoveTrace.event("BUILD_END", "failed: " + kind);
    }

    private void logScaffoldLeft() {
        log.info("Scaffold left in the world: " + temps.size() + (temps.isEmpty() ? "" : " at "
            + temps.stream().map(BlockPos::toShortString).sorted().collect(java.util.stream.Collectors.joining("; "))));
    }

    private void releaseAll() {
        ctx.walker.cancel();
        if (action != null) action.cancel(ctx);
        ctx.aim.release();
        ctx.keys.releaseAll(mc);
        MiningHold.release();
        if (mc.interactionManager != null) mc.interactionManager.cancelBlockBreaking();
    }

    private void dispose() {
        MoveTrace.close();
        for (Runnable unsubscribe : subscriptions) unsubscribe.run();
        subscriptions.clear();
    }

    private void onGameLeft() {
        if (mode == Mode.RUNNING || mode == Mode.PLANNING || mode == Mode.REPLANNING) {
            action = null;
            ctx.keys.releaseAll(mc);
            mode = Mode.PAUSED;
            needsReplan = true;
            reason = "disconnected";
            log.warn("PAUSED: disconnected (the next /sb resume re-reads the world and plans again)");
            saveProgress("paused: disconnected");
        }
        acks.reset();
    }

    // ================================================================== the end

    /**
     * The plan is done: the VERIFICATION SWEEP (Stage 6, CLAUDE.md "THE #1 RULE" point 7). Every position of the schematic is compared with the world - the
     * block and its full state - and the ones that differ are planned again, and only those, until the world matches or only documented limits remain
     * ({@link SweepControl}: a round that would change nothing is not made). A block that was given up after three strikes gets one more try at the very
     * end. What cannot be fixed is the report: coordinates, block, reason, what to do ({@link LeftItem}).
     */
    private void finishBuild() {
        List<String> missing = new ArrayList<>(), wrong = new ArrayList<>(), settled = new ArrayList<>(), later = new ArrayList<>(), manualList = new ArrayList<>();
        List<LeftItem> left = new ArrayList<>();
        // the positions that differ and are NOT a documented limit: what another round can fix
        Set<String> fixable = new java.util.TreeSet<>();
        Set<BlockPos> manual = new HashSet<>(needsManual.keySet());
        if (plan != null) for (PlanStep m : plan.manualSteps()) manual.add(new BlockPos(m.pos().x(), m.pos().y(), m.pos().z()));
        int right = 0;
        for (Map.Entry<BlockPos, BlockState> e : targets.entrySet()) {
            BlockPos pos = e.getKey();
            BlockState want = e.getValue(), now = mc.world.getBlockState(pos);
            String block = PlanReport.stateText(want);
            String diff = StateMatch.finalDifference(want, now, mc.world, pos);
            String planNote = diff == null ? null : planManualNote(pos);
            GivenUp gu = diff == null ? null : givenUp.get(pos);
            if (diff != null && (needsManual.containsKey(pos) || planNote != null || gu != null)) {
                boolean illegal = needsManual.containsKey(pos);
                String why = illegal ? needsManual.get(pos) : gu != null ? gu.kind() + ": " + gu.why() : planNote;
                manualList.add(pos.toShortString() + " " + block + ": " + why);
                String code = illegal ? (why.startsWith("illegal in survival") ? "CREATIVE_ONLY" : "NEEDS_MANUAL") : gu != null ? gu.code() : codeOfPlanNote(planNote);
                String detail = illegal ? why : gu != null ? gu.why() : planNote.substring(planNote.indexOf(':') + 1).trim();
                left.add(new LeftItem(pos.getX(), pos.getY(), pos.getZ(), block, code, detail, LeftItem.todoFor(block, code, detail)));
                // A refusal that is a verdict on the FINISHED build (fluid escape, TNT without confirmation), a block survival cannot make and a block given
                // up three times are documented limits. Every other block the plan left to the owner gets one more look, from the finished world.
                if (!illegal && gu == null && !isLimit(planNote)) fixable.add(pos.toShortString() + " " + diff);
                continue;
            }
            if (diff != null) {
                String laterReason = StateMatch.laterStageReason(want, now);
                if (laterReason != null) {
                    later.add(pos.toShortString() + " " + block + ": " + laterReason);
                    continue;
                }
            }
            if (diff != null && regrows(pos, now)) {
                right++;
                settled.add(pos.toShortString() + " is empty (target " + block + "): an upper plant segment, it grows back by itself");
                continue;
            }
            if (diff == null) {
                right++;
                if (NaturalFluids.generated(want)) settled.add(pos.toShortString() + " NATURAL: generated fluid is fed by an actual source");
                if (StateMatch.naturalSwap(want, now)) settled.add(pos.toShortString() + " is " + PlanReport.stateText(now) + " (target "
                    + block + "): the game changes these into each other by itself");
                continue;
            }
            String line = pos.toShortString() + " " + diff + ": target " + block + ", actual " + PlanReport.stateText(now)
                + (manual.contains(pos) ? " (MANUAL in the plan)" : "");
            boolean air = now.isAir() || now.isReplaceable();
            if (air && !manual.contains(pos)) missing.add(line);
            else wrong.add(line);
            fixable.add(pos.toShortString() + " " + diff);
            String code = air ? "NOT_BUILT" : StuckKind.WRONG_BLOCK.name();
            String detail = air ? "nothing stands there (target " + block + ")" : "target " + block + ", actual " + PlanReport.stateText(now) + " (" + diff + " differs)";
            left.add(new LeftItem(pos.getX(), pos.getY(), pos.getZ(), block, code, detail, LeftItem.todoFor(block, air ? StuckKind.NO_FACE.name() : code, detail)));
        }
        Set<String> scaffoldKeys = new java.util.TreeSet<>();
        for (BlockPos t : temps) scaffoldKeys.add(t.toShortString());
        Map<BlockPos, String> openPits = pits.openCells(mc.world);
        for (BlockPos c : openPits.keySet()) if (!givenUpOther.containsKey(c)) fixable.add("pit hole " + c.toShortString());
        SweepControl.Verdict verdict = sweepControl.next(fixable, scaffoldKeys);
        if (verdict == SweepControl.Verdict.ANOTHER_ROUND) {
            pitRepairRound = !openPits.isEmpty();
            String first = fixable.isEmpty() ? "scaffold at " + scaffoldKeys.iterator().next() : fixable.iterator().next();
            String what = fixable.size() + " position(s) differ from the schematic, " + temps.size() + " scaffold block(s) left (first: " + first + ")";
            log.info("VERIFICATION SWEEP round " + sweepControl.rounds() + ": " + what + " - planning only those");
            Chat.say(Chat.Level.INFO, "Verification sweep, round %d: %d block(s) differ from the schematic - planning only those.", sweepControl.rounds(), fixable.size());
            BlockPos inPit = pitRepairRound && openPits.containsKey(mc.player.getBlockPos()) ? standBesideThePit(mc.player.getBlockPos()) : null;
            if (inPit != null) {
                // He stands IN the hole that is to be filled (the plan before used it): the floor he started on would be buried, so the repair plan could not
                // bring him back to it. He walks out first (a step up onto the ground), then the repair is planned from there.
                log.info("VERIFICATION SWEEP: the player stands in the pit cell " + mc.player.getBlockPos().toShortString() + ": walking out to " + inPit.toShortString() + " first");
                releaseAll();
                action = null;
                approaching = true;
                descending = true; // (the walk out ends in a new plan, exactly like the walk down from a scaffold)
                mode = Mode.REPLANNING;
                reason = "leaving the pit";
                ctx.walker.goTo(new StandHint(inPit.getX() + 0.5, StandHint.feetOn(inPit), inPit.getZ() + 0.5, inPit, false), "leave the pit before it is filled");
                return;
            }
            replan("verification sweep round " + sweepControl.rounds() + ": " + what, false);
            return;
        }
        if (!givenUp.isEmpty() && !givenUpRetried) {
            // one more try for every block given up after three strikes, now that everything else stands (a neighbour may be there that was not before)
            givenUpRetried = true;
            List<String> names = new ArrayList<>();
            for (BlockPos g : givenUp.keySet()) {
                BlockState want = targets.get(g);
                if (want != null) strikes.leaveOneTry(placeKey(g, want));
                names.add(g.toShortString());
            }
            log.info("VERIFICATION SWEEP: one more try for " + givenUp.size() + " block(s) given up after three tries: " + names);
            Chat.say(Chat.Level.INFO, "Verification sweep: one more try for %d block(s) that were given up.", givenUp.size());
            givenUp.clear();
            replan("verification sweep: one more try for " + names.size() + " block(s) given up earlier", false);
            return;
        }
        // Watchdog recovery can skip normal pickup while it replans or retries a target.
        if (watchdogAbandonedTarget && givenUpRetried && settings.pickupDrops() && !sweepQueued) {
            sweepQueued = true;
            finishQueue.add(new PickupAction(mc.player.getBlockPos(), Math.max(24, 3 * settings.pickupDetour()),
                true, settings.scaffoldBlocks()));
            return;
        }
        releaseAll();
        mode = Mode.DONE;
        ClientPlayerEntity p = mc.player;
        BlockPos floor = ctx.floor();
        boolean onGround = p.isOnGround() && (floor == null || !temps.contains(floor));
        double seconds = (System.currentTimeMillis() - startMillis) / 1000.0;
        List<String> report = new ArrayList<>();
        report.add(String.format(Locale.ROOT, "%d of %d blocks exactly right (full state, see PLANNER.md 'Exact states')%s", right, targets.size(),
            later.isEmpty() && manualList.isEmpty() ? "" : "; " + later.size() + " more are placed but lack a later-stage detail, " + manualList.size() + " need manual work"));
        report.add(String.format(Locale.ROOT, "placed %d, broke %d scaffold, mined %d wrong/terrain block(s), %d pillar jumps, %d follow-up clicks, %d retries, %d re-plans, %d steps",
            placed, broken, brokenWorld, jumps, followUps, totalRetries, replans, stepsDone));
        report.add("verification sweep: " + sweepControl.rounds() + " round(s) of re-planning only the positions that differed; "
            + (verdict == SweepControl.Verdict.DONE ? "the world matches the schematic except for documented limits" : fixable.size() + " position(s) could not be fixed (see below)"));
        report.add("failed actions counted: " + strikes.total() + "; blocks given up after " + StrikeLedger.MAX + " tries: " + (givenUp.size() + givenUpOther.size()) + (givenUpRetried ? " (each got one more try in the sweep)" : ""));
        List<String> stillThere = new ArrayList<>();
        for (BlockPos c : clearCells) if (!mc.world.getBlockState(c).isAir()) stillThere.add(c.toShortString() + " " + PlanReport.stateText(mc.world.getBlockState(c)));
        report.add("Clear area: " + clearCells.size() + " cell(s) had to be emptied, " + stillThere.size() + " still hold a block"
            + (stillThere.isEmpty() ? "" : " (" + stillThere + ": see the MANUAL list above for why)"));
        // WHY each cell that was left alone was left alone (verification pass: "left alone, reported"): one line per reason, with the planner's own words
        if (plan != null && !stillThere.isEmpty()) {
            java.util.Set<com.smartbuilder.planner.Pos> clearSet = new java.util.HashSet<>();
            for (BlockPos c : clearCells) clearSet.add(new com.smartbuilder.planner.Pos(c.getX(), c.getY(), c.getZ()));
            java.util.Map<com.smartbuilder.planner.Plan.ManualReason, List<PlanStep>> byReason = new java.util.LinkedHashMap<>();
            for (PlanStep m : plan.manualSteps()) if (clearSet.contains(m.pos())) byReason.computeIfAbsent(m.reason(), k -> new ArrayList<>()).add(m);
            for (java.util.Map.Entry<com.smartbuilder.planner.Plan.ManualReason, List<PlanStep>> e : byReason.entrySet()) {
                report.add("Clear area left alone: " + e.getValue().size() + " cell(s), " + e.getKey() + " - " + e.getValue().get(0).note());
            }
        }
        report.add(String.format(Locale.ROOT, "time %.1f s (%d ticks building = %.1f ticks per placed block; %d ticks of work without waiting for you = %.1f per block)",
            seconds, runningTicks, placed == 0 ? 0.0 : (double) runningTicks / placed, activeTicks, placed == 0 ? 0.0 : (double) activeTicks / placed));
        report.addAll(cleanup.summary());
        report.addAll(restocker.report());
        report.add("movement: " + MoveTrace.jumpSummary());
        report.add("server position corrections during the build: " + Corrections.countDuringBuild()
            + (Corrections.countDuringBuild() == 0 ? " (none: the server never disagreed with where the player was)" : " (each one is a bug, see the WARN lines 'SERVER CORRECTION' in this log)"));
        report.add("scaffold left in the world: " + temps.size() + (temps.isEmpty() ? "" : " " + temps));
        for (BlockPos t : temps) left.add(new LeftItem(t.getX(), t.getY(), t.getZ(), PlanReport.stateText(mc.world.getBlockState(t)), "SCAFFOLD_LEFT", "a scaffold block of this build is still standing",
            LeftItem.todoFor("", "SCAFFOLD_LEFT", "")));
        String pitLine = pits.summary();
        if (pitLine != null) report.add(pitLine);
        Set<BlockPos> listedOpen = new HashSet<>();
        for (Map.Entry<BlockPos, String> o : pits.openCells(mc.world).entrySet()) {
            report.add("PIT NOT FILLED AGAIN " + o.getKey().toShortString() + " (" + o.getValue() + "): put a block in it yourself");
            listedOpen.add(o.getKey());
            left.add(new LeftItem(o.getKey().getX(), o.getKey().getY(), o.getKey().getZ(), o.getValue(), "PIT_OPEN", "dug for the build and not filled again",
                LeftItem.todoFor("", "PIT_OPEN", "")));
        }
        if (!listedOpen.isEmpty()) Chat.say(Chat.Level.WARNING, "%d pit cell(s) dug for the build are still open, e.g. %s: fill them by hand.", listedOpen.size(), listedOpen.iterator().next().toShortString());
        for (Map.Entry<BlockPos, GivenUp> g : givenUpOther.entrySet()) {
            if (listedOpen.contains(g.getKey())) continue;
            BlockPos c = g.getKey();
            left.add(new LeftItem(c.getX(), c.getY(), c.getZ(), PlanReport.stateText(mc.world.getBlockState(c)), g.getValue().code(), g.getValue().kind() + ": " + g.getValue().why(),
                LeftItem.todoFor("", g.getValue().code(), g.getValue().why())));
        }
        for (net.minecraft.entity.ItemEntity ie : strayScaffoldEntities()) {
            String text = String.format(Locale.ROOT, "%d x %s at %.1f %.1f %.1f", ie.getStack().getCount(), ie.getStack().getName().getString(), ie.getX(), ie.getY(), ie.getZ());
            report.add("LEFT LYING (not picked up): " + text);
            log.warn("dropped scaffold block left behind: " + text);
            left.add(new LeftItem((int) Math.floor(ie.getX()), (int) Math.floor(ie.getY()), (int) Math.floor(ie.getZ()), ie.getStack().getName().getString(), "LEFT_LYING",
                ie.getStack().getCount() + " dropped scaffold block(s) the builder did not pick up", LeftItem.todoFor("", "LEFT_LYING", "")));
        }
        report.add("player on the ground at the end: " + (onGround ? "yes" : "NO"));
        for (String t : settled) report.add("NATURAL " + t);
        for (String l : later) report.add("LATER STAGE " + l);
        for (String m : manualList) report.add("NEEDS MANUAL " + m);
        for (String m : missing) report.add("MISSING " + m);
        for (String w : wrong) report.add("WRONG " + w);
        if (!later.isEmpty() || !manualList.isEmpty()) report.add("NOT BUILT: " + later.size() + " block(s) placed without a later-stage detail, " + manualList.size()
            + " block(s) left for you (cannot be built in survival, or refused by a safety rule such as FLUID_ESCAPE: see NEEDS MANUAL); " + StateMatch.CONTENT_NOTE);
        leftItems = left;
        writeLeftReport(report, left);
        if (leftReportFile != null) report.add("left-for-you report: " + leftReportFile);
        finalReport = report;
        log.section("BUILD FINISHED", report);
        Chat.chatOnly(Chat.Level.INFO, "Build finished: %d of %d blocks exactly right.", right, targets.size());
        UiBridge.finished(right, targets.size(), seconds, left.size());
        if (!later.isEmpty()) Chat.say(Chat.Level.WARNING, "%d block(s) are placed but still need water (fluids are a later stage), e.g. %s", later.size(), later.get(0));
        sayLeft(left);
        Path f = log.currentFile();
        if (f != null) Chat.chatOnly(Chat.Level.INFO, "Build log: %s", f);
        saveProgress("done");
        MoveTrace.event("BUILD_END", "done: " + right + "/" + targets.size());
    }

    /** The block next to pit cell {@code cell} that he can step up onto (solid, with two free cells above it), or null. */
    private BlockPos standBesideThePit(BlockPos cell) {
        for (net.minecraft.util.math.Direction d : net.minecraft.util.math.Direction.Type.HORIZONTAL) {
            BlockPos n = cell.offset(d);
            BlockState floor = mc.world.getBlockState(n);
            if (floor.getCollisionShape(mc.world, n).isEmpty() || floor.getCollisionShape(mc.world, n).getMax(net.minecraft.util.math.Direction.Axis.Y) < 1.0 - 1e-6) continue;
            if (!mc.world.getBlockState(n.up()).getCollisionShape(mc.world, n.up()).isEmpty() || !mc.world.getBlockState(n.up(2)).getCollisionShape(mc.world, n.up(2)).isEmpty()) continue;
            return n;
        }
        return null;
    }

    /** A plan's refusal that nothing built later can change: the owner must act (fluid escape; TNT the owner did not confirm). */
    private static boolean isLimit(String planNote) {
        return planNote != null && (planNote.startsWith("FLUID_ESCAPE") || (planNote.startsWith("UNSAFE_REDSTONE") && planNote.contains("confirm-tnt")));
    }

    /** "NO_FACE: the planner's words" -> NO_FACE as one of the eight (the planner's reason name is the text before the colon). */
    private static String codeOfPlanNote(String planNote) {
        int colon = planNote.indexOf(':');
        try {
            return StuckKind.of(Plan.ManualReason.valueOf(planNote.substring(0, colon < 0 ? planNote.length() : colon).trim())).name();
        } catch (IllegalArgumentException e) {
            return StuckKind.UNREACHABLE.name();
        }
    }

    /** Writes {@code smartbuilder/reports/left-for-you-<name>-<time>.txt}: every item with coordinates, reason and what to do. */
    private void writeLeftReport(List<String> summary, List<LeftItem> left) {
        try {
            Path dir = SmartBuilder.files().dataDir().resolve("reports");
            String safe = name.replaceAll("[^A-Za-z0-9._-]+", "_");
            leftReportFile = com.smartbuilder.log.SmartBuilderFiles.uniqueFile(dir, "left-for-you-" + safe, ".txt");
            LeftReport.write(leftReportFile, name, summary, left);
        } catch (IOException e) {
            leftReportFile = null;
            log.warn("Could not write the left-for-you report: " + e.getMessage());
        }
    }

    /**
     * The chat part of the end report: what is left for the owner, one line each, the coordinates clickable (a click copies "x y z" to the clipboard; Minecraft's
     * own click event). At most ten lines; the file has them all. Chat only: the toast of the finished build says how many things are left, and {@code /sb left}
     * (a typed command: always answered) shows this list again.
     */
    private void sayLeft(List<LeftItem> items) {
        if (items.isEmpty()) {
            Chat.chatOnly(Chat.Level.INFO, "Nothing is left for you: every block is in its place.");
            return;
        }
        Chat.chatOnly(Chat.Level.WARNING, "%d thing(s) are left for you (click the coordinates to copy them):", items.size());
        int shown = 0;
        for (LeftItem it : items) {
            if (shown++ >= 10) {
                Chat.chatOnly(Chat.Level.INFO, "... and %d more - all of them are in the report file.", items.size() - 10);
                break;
            }
            Chat.chatText(leftLine(it));
        }
        if (leftReportFile != null) Chat.chatOnly(Chat.Level.INFO, "Report file: %s", leftReportFile);
    }

    /** One chat line: "  x y z  block [CODE] what to do", with the coordinates as a click-to-copy link. */
    static net.minecraft.text.Text leftLine(LeftItem it) {
        net.minecraft.text.Style link = net.minecraft.text.Style.EMPTY.withColor(net.minecraft.util.Formatting.AQUA).withUnderline(true)
            .withClickEvent(new net.minecraft.text.ClickEvent(net.minecraft.text.ClickEvent.Action.COPY_TO_CLIPBOARD, it.coords()))
            .withHoverEvent(new net.minecraft.text.HoverEvent(net.minecraft.text.HoverEvent.Action.SHOW_TEXT, net.minecraft.text.Text.literal("Click to copy " + it.coords())));
        return net.minecraft.text.Text.literal("  ").append(net.minecraft.text.Text.literal(it.coords()).setStyle(link))
            .append(net.minecraft.text.Text.literal("  " + it.block() + " [" + it.code() + "] " + it.todo()).formatted(net.minecraft.util.Formatting.GRAY));
    }

    /** {@code /sb left}: the list of the last finished build again. */
    public static void showLeft() {
        if (current == null || current.mode != Mode.DONE) {
            Chat.say(Chat.Level.INFO, "No build has finished yet in this game session.");
            return;
        }
        current.sayLeft(current.leftItems);
    }

    public List<LeftItem> leftItems() {
        return leftItems;
    }

    public Path leftReportFile() {
        return leftReportFile;
    }

    /** Blocks given up after three tries and not retried or still failing (for the self-test). */
    public int givenUpCount() {
        return givenUp.size() + givenUpOther.size();
    }

    public int sweepRounds() {
        return sweepControl.rounds();
    }

    public int failedActions() {
        return strikes.total();
    }

    /** Pit cells that were dug for the build and are open (air) right now. For the self-test. */
    public int openPitCells() {
        return mc.world == null ? 0 : pits.openCells(mc.world).size();
    }

    /** Is a block click / dig packet sent by the builder still unanswered by the server? For the self-test (a world must not be left with a click on its way). */
    public boolean clickInFlight() {
        int last = ctx.acks.lastSent();
        return last >= 0 && !ctx.acks.acked(last);
    }

    /** The item the build is waiting for (null: none), as the pause message says it. For the self-test. */
    public String awaitingItemText() {
        return awaiting == null ? null : awaiting.text();
    }

    // ================================================================== progress file, HUD, render

    private Path progressFile() {
        try {
            return Progress.file(SmartBuilder.files().dataDir(), key, name);
        } catch (IOException e) {
            return Path.of("smartbuilder", "progress", "unsaved.json");
        }
    }

    private String poolOwnershipKey() {
        // Exact Yarn MinecraftClient.getServer/getCurrentServerEntry and
        // MinecraftServer.getSavePath: pool ownership is scoped to its real world.
        String realm = mc.getServer() != null
            ? mc.getServer().getSavePath(net.minecraft.util.WorldSavePath.ROOT).toAbsolutePath().normalize().toString()
            : mc.getCurrentServerEntry() == null ? "unknown-server" : mc.getCurrentServerEntry().address;
        StringBuilder value = new StringBuilder(realm).append('|').append(mc.world.getRegistryKey().getValue());
        targetSet.blocks().stream().sorted(java.util.Comparator.comparingInt((TargetBlock t) -> t.pos().getX())
            .thenComparingInt(t -> t.pos().getY()).thenComparingInt(t -> t.pos().getZ())).forEach(t -> value.append('|')
                .append(t.pos().toShortString()).append('=').append(BlockArgumentParser.stringifyBlockState(t.state())));
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(value.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private Path poolOwnershipFile() {
        return progressFile().resolveSibling("water-pool-" + poolOwnershipKey() + ".json");
    }

    private void saveProgress(String status) {
        if (key.isEmpty()) return;
        try {
            var owned = new java.util.LinkedHashSet<>(temps);
            for (var pending : ctx.pendingBreaks) if (pending.scaffold()) owned.add(pending.pos());
            progressCheckpoint.save(new Progress(key, name, new ArrayList<>(owned), stepsDone, status,
                mc.world == null ? List.of() : pits.savedEntries(mc.world)), progressFile());
        } catch (IOException e) {
            log.warn("Could not save the progress file: " + e.getMessage());
        }
    }

    /** Scaffold-kind items still lying around the build (within 12 blocks of its box). */
    private List<net.minecraft.entity.ItemEntity> strayScaffoldEntities() {
        List<net.minecraft.entity.ItemEntity> out = new ArrayList<>();
        if (mc.world == null || targetSet == null || targetSet.isEmpty()) return out;
        BlockPos min = targetSet.min(), max = targetSet.max();
        net.minecraft.util.math.Box area = new net.minecraft.util.math.Box(min.getX() - 12, min.getY() - 4, min.getZ() - 12, max.getX() + 13, max.getY() + 20, max.getZ() + 13);
        Set<Item> kinds = new HashSet<>();
        for (Block b : settings.scaffoldBlocks()) kinds.add(b.asItem());
        out.addAll(mc.world.getEntitiesByClass(net.minecraft.entity.ItemEntity.class, area, x -> x.isAlive() && kinds.contains(x.getStack().getItem())));
        return out;
    }

    /** The movement profile this build runs with (CAREFUL / NORMAL / FAST), as chosen at the start. For the self-test's report. */
    public String profileName() {
        return settings.profile().name();
    }

    /**
     * How many scaffold-kind items lie near the build where the player COULD still walk to from where he stands. An item on a ledge that
     * no walking route leads to is not counted (it is only reported: LEFT LYING). For the self-test.
     */
    public int reachableStrayItems() {
        if (mc.world == null || targetSet == null || targetSet.isEmpty()) return 0;
        BlockPos min = targetSet.min(), max = targetSet.max();
        net.minecraft.util.math.Box area = new net.minecraft.util.math.Box(min.getX() - 12, min.getY() - 4, min.getZ() - 12, max.getX() + 13, max.getY() + 20, max.getZ() + 13);
        Set<Item> kinds = new HashSet<>();
        for (Block b : settings.scaffoldBlocks()) kinds.add(b.asItem());
        int n = 0;
        for (net.minecraft.entity.ItemEntity e : mc.world.getEntitiesByClass(net.minecraft.entity.ItemEntity.class, area, x -> x.isAlive() && kinds.contains(x.getStack().getItem()))) {
            StandHint h = PickupAction.hintFor(ctx, e);
            if (h != null && ctx.walker.canWalkTo(h)) n++;
        }
        return n;
    }

    private void refreshProgress() {
        int right = 0;
        for (Map.Entry<BlockPos, BlockState> e : targets.entrySet()) {
            if (StateMatch.acceptsPlacement(e.getValue(), mc.world.getBlockState(e.getKey()), mc.world, e.getKey())) right++;
        }
        progressRight = right;
        progressTotal = targets.size();
    }

    private List<String> hud() {
        List<String> out = new ArrayList<>();
        int pct = progressTotal == 0 ? 0 : (int) Math.floor(100.0 * progressRight / progressTotal);
        String steps = plan == null ? "" : String.format(Locale.ROOT, ", step %d/%d", Math.min(stepIndex + 1, plan.steps().size()), plan.steps().size());
        out.add(String.format(Locale.ROOT, "SmartBuilder: %s %d%% (%d/%d blocks%s) | phase %s | ETA %s", mode.name(), pct, progressRight, progressTotal, steps, phaseText(), etaText()));
        switch (mode) {
            case PLANNING, REPLANNING -> {
                if (approaching && ctx.walker.isActive()) out.add("Now: " + ctx.walker.describe());
                else out.add("Planning" + (reason.isEmpty() ? "" : ": " + reason) + "...");
            }
            case PAUSED -> out.add("Paused: " + reason + " (/sb resume)");
            case FAILED -> out.add("Stopped: " + reason);
            case DONE -> out.add("Done." + (leftItems.isEmpty() ? "" : " " + leftItems.size() + " thing(s) left for you (/sb left)"));
            default -> {
            }
        }
        if (mode == Mode.RUNNING || mode == Mode.PAUSED) {
            if (ctx.walker.isActive()) out.add("Now: " + ctx.walker.describe());
            else if (action != null) out.add("Now: " + action.describe());
            if (waiting != null) out.add(waiting);
            else if (hintNow != null) out.add("Next spot: " + hintNow.text());
        }
        if (stuck != null && (mode == Mode.RUNNING || mode == Mode.PAUSED || mode == Mode.REPLANNING)) {
            String why = stuck.why().length() > 90 ? stuck.why().substring(0, 90) + "..." : stuck.why();
            out.add(String.format(Locale.ROOT, "STUCK %s at %d,%d,%d (try %d of %d): %s", stuck.kind(), stuck.pos().getX(), stuck.pos().getY(), stuck.pos().getZ(),
                stuck.strike(), StrikeLedger.MAX, why));
        }
        if (ctx.scaffold != null && mc.player != null) {
            int left = InventoryCounter.count(mc.player).getOrDefault(ctx.scaffold.asItem(), 0);
            out.add("Scaffold blocks left: " + left + " " + ctx.scaffold.getName().getString() + (temps.isEmpty() ? "" : ", " + temps.size() + " placed"));
        }
        return out;
    }

    /** The phase of the step being worked on: structure / components / observers / power / fluids / tnt, or clearing, pit, scaffold, the sweep. */
    private String phaseText() {
        switch (mode) {
            case PLANNING, REPLANNING:
                return "planning";
            case DONE:
                return "done";
            case FAILED, STOPPED:
                return "-";
            default:
                break;
        }
        if (plan == null || stepIndex >= plan.steps().size()) return sweepControl.rounds() > 0 ? "verification sweep, round " + sweepControl.rounds() : "finishing";
        PlanStep st = plan.steps().get(stepIndex);
        return switch (st.type()) {
            case BREAK_WORLD -> "clearing";
            case RESTORE -> "filling a pit";
            case PLACE_TEMP, BREAK_TEMP -> "scaffold";
            default -> st.phase() == null ? "?" : st.phase().name().toLowerCase(Locale.ROOT);
        };
    }

    /** Time left at the MEASURED speed of the last steps; "measuring" until enough steps are done. */
    private String etaText() {
        if (plan == null || (mode != Mode.RUNNING && mode != Mode.PAUSED)) return "-";
        int left = 0;
        for (int i = Math.max(0, stepIndex); i < plan.steps().size(); i++) if (plan.steps().get(i).type() != StepType.MANUAL) left++;
        double sec = speed.secondsLeft(left);
        return sec < 0 ? "measuring" : SpeedMeter.text(sec);
    }

    // ================================================================== the interface (screens, HUD, toasts) reads these

    /**
     * What the interface shows about this build right now, in plain words. Cheap: called every tick by {@link com.smartbuilder.ui.model.UiModel}.
     *
     * @param etaSeconds seconds left at the measured speed, negative while it is not known
     */
    /** Read-only view for the Problems tab; never used to make executor decisions. */
    public record UiProblem(BlockPos pos, BlockState state, String reason) { }
    public List<UiProblem> uiProblems() {
        Map<BlockPos,String> reasons = new LinkedHashMap<>(needsManual);
        if(plan != null) for(PlanStep m : plan.manualSteps()) reasons.putIfAbsent(new BlockPos(m.pos().x(),m.pos().y(),m.pos().z()), m.reason()+": "+m.note());
        givenUp.forEach((p,g)->reasons.put(p,g.kind()+": "+g.why()));
        givenUpOther.forEach((p,g)->reasons.put(p,g.kind()+": "+g.why()));
        if(stuck!=null) reasons.put(stuck.pos(),stuck.kind()+": "+stuck.why());
        List<UiProblem> out = new ArrayList<>();
        reasons.forEach((p,r)-> { BlockState state=targets.get(p); if(mc.world!=null && (state==null || StateMatch.finalDifference(state,mc.world.getBlockState(p))!=null)) out.add(new UiProblem(p,state,r)); });
        outsideSeals.forEach((p,state)-> { if(sealConfirmationPlan!=null) out.add(new UiProblem(p,state,"SEAL_CONFIRM: approve this permanent outside seal, or change the schematic")); });
        return List.copyOf(out);
    }

    public record UiInfo(Mode mode, String phase, String action, String note, boolean problem, double etaSeconds, long elapsedMs, String profile, String scaffold) {
    }

    public UiInfo uiInfo() {
        String note = "";
        boolean problem = false;
        switch (mode) {
            case PAUSED -> note = UiBridge.friendly(reason);
            case FAILED -> {
                note = UiBridge.friendly(reason);
                problem = true;
            }
            default -> {
            }
        }
        if (mode == Mode.RUNNING && waiting != null) note = waiting;
        if (stuck != null && (mode == Mode.RUNNING || mode == Mode.PAUSED || mode == Mode.REPLANNING)) {
            note = "Stuck: " + stuck.kind().words() + " at " + stuck.pos().toShortString() + " (try " + stuck.strike() + " of " + StrikeLedger.MAX + ")";
            problem = true;
        }
        double eta = -1;
        if (plan != null && (mode == Mode.RUNNING || mode == Mode.PAUSED)) {
            int left = 0;
            for (int i = Math.max(0, stepIndex); i < plan.steps().size(); i++) if (plan.steps().get(i).type() != StepType.MANUAL) left++;
            eta = speed.secondsLeft(left);
        }
        String scaffold = ctx.scaffold == null ? "" : ctx.scaffold.getName().getString();
        return new UiInfo(mode, friendlyPhase(), friendlyAction(), note, problem, eta, System.currentTimeMillis() - startMillis, profileName(), scaffold);
    }

    private String friendlyPhase() {
        String p = phaseText();
        return switch (p) {
            case "structure" -> "Structure";
            case "components" -> "Components";
            case "observers" -> "Observers";
            case "power" -> "Power and redstone";
            case "fluids" -> "Water and lava";
            case "tnt" -> "TNT";
            case "clearing" -> "Clearing the area";
            case "filling a pit" -> "Filling a pit";
            case "scaffold" -> "Scaffolding";
            case "planning" -> "Planning";
            case "finishing" -> "Finishing up";
            case "done" -> "Finished";
            case "-" -> "";
            default -> p.startsWith("verification") ? "Checking the build" : p;
        };
    }

    /** The last thing the builder really did while it was working: a paused or stopped build shows it instead of saying "Paused" a second time. */
    private String lastRealAction = "";

    /**
     * What the builder is doing, in plain words. The STATE (paused, stopped, finished) is the state's own word everywhere in the interface, so it is never given as the
     * action too (the Dashboard used to say "Doing: Paused" under "Paused"): a paused or stopped build gives the last real action, a finished one none.
     */
    private String friendlyAction() {
        String now = currentAction();
        if (!now.isEmpty() && (mode == Mode.RUNNING || mode == Mode.PLANNING || mode == Mode.REPLANNING)) lastRealAction = now;
        return switch (mode) {
            case PAUSED, FAILED -> lastRealAction;
            case DONE, STOPPED -> "";
            default -> now;
        };
    }

    private String currentAction() {
        switch (mode) {
            case PLANNING, REPLANNING -> {
                if (approaching) return "Walking to the build";
                return mode == Mode.REPLANNING ? "Planning again" : "Planning the build";
            }
            case PAUSED, DONE, FAILED, STOPPED -> {
                return "";
            }
            default -> {
            }
        }
        if (ctx.walker.isActive()) return "Walking to the next spot";
        if (action == null) return "Getting ready";
        if (action instanceof PlaceAction) {
            boolean scaffold = action.step != null && action.step.type() == StepType.PLACE_TEMP;
            return scaffold ? "Placing scaffold" : "Placing " + (action.target == null ? "a block" : action.target.getBlock().getName().getString());
        }
        if (action instanceof JumpPlaceAction) return "Building up a pillar";
        if (action instanceof BreakAction) return "Taking down scaffold";
        if (action instanceof BreakWorldAction) return "Clearing a block";
        if (action instanceof RestockAction) return "Restocking";
        if (action instanceof PickupAction) return "Picking up scaffold blocks";
        return "Working";
    }

    /** The one count of what there is to build with: loose items, items inside the shulker boxes carried, the known containers ({@link MaterialStock}). */
    private com.smartbuilder.materials.MaterialStock.Counts stock() {
        return com.smartbuilder.materials.MaterialStock.read(mc, restocker);
    }

    /** What is still lacking now (inventory, shulker boxes carried and known containers counted) of what the plan needs: item -> how many. */
    private Map<Item, Integer> lackingNow(Map<Item, Integer> needs) {
        Map<Item, Integer> have = stock().totals();
        Map<Item, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<Item, Integer> e : needs.entrySet()) {
            int lack = e.getValue() - have.getOrDefault(e.getKey(), 0);
            if (lack > 0) out.put(e.getKey(), lack);
        }
        return out;
    }

    /**
     * The SmartBuilder screen opened: a RUNNING build is paused (quietly: no chat line, no toast) and remembered, so closing the screen can carry on.
     * A build that is only planning or walking to the build waits by itself while a screen is open. Returns true when it paused one.
     */
    public static boolean pauseForMenu() {
        BuildSession s = current;
        if (s == null || s.mode != Mode.RUNNING) return false;
        s.quiet = true;
        try {
            s.pause(MENU_REASON, false, "It continues when you close the screen.");
        } finally {
            s.quiet = false;
        }
        s.menuPaused = s.mode == Mode.PAUSED;
        if (s.menuPaused) UiBridge.note(com.smartbuilder.ui.core.EventFeed.Mood.INFO, "Paused while the menu is open");
        return s.menuPaused;
    }

    /** Is there a build that the menu paused and that is still waiting for the menu to close? */
    public static boolean menuHoldsBuild() {
        BuildSession s = current;
        return s != null && s.menuPaused && s.mode == Mode.PAUSED && MENU_REASON.equals(s.reason);
    }

    /** The menu closed: carry on with the build it paused (quietly), unless the player took over meanwhile. */
    public static void resumeAfterMenu() {
        BuildSession s = current;
        if (s == null || !s.menuHoldsBuild_()) return;
        s.quiet = true;
        try {
            s.resumeInternal(false);
        } finally {
            s.quiet = false;
        }
        UiBridge.note(com.smartbuilder.ui.core.EventFeed.Mood.INFO, "Continued after the menu closed");
    }

    private boolean menuHoldsBuild_() {
        return menuPaused && mode == Mode.PAUSED && MENU_REASON.equals(reason);
    }

    /** The block this build uses as scaffold right now (null before the first plan). */
    public net.minecraft.block.Block scaffoldBlock() {
        return ctx.scaffold;
    }

    public int scaffoldNeeded() {
        if (plan == null || ctx.scaffold == null || stepIndex >= plan.steps().size()) return 0;
        scaffoldBudget(plan, ctx.scaffold.asItem());
        return mode == Mode.FAILED && stepsDone == 0 ? temporaryOnlyBudget.peak() : temporaryOnlyBudget.before(stepIndex);
    }

    /** A certified ground floor is distinct from being on the top of a pillar. */
    public boolean aboveScaffoldGround() {
        if (plan == null || plan.groundStand() == null) return false;
        BlockPos floor = ctx.floor();
        return floor != null && (floor.getY() > com.smartbuilder.planner.ScaffoldBudget.highestGroundY(plan) || temps.contains(floor));
    }

    private static final Rgba SPOT_LINE = new Rgba(0, 255, 120, 255), SPOT_SIDE = new Rgba(0, 255, 120, 40);
    private static final Rgba POINT = new Rgba(255, 230, 0, 255), TARGET = new Rgba(255, 255, 255, 200), TARGET_SIDE = new Rgba(255, 255, 255, 20);

    /** The next standing spot (a green box on the floor and a yellow dot at the exact point) and the block being worked on (a white outline). */
    private void onBoxes(Boxes boxes) {
        if (!(mode == Mode.RUNNING || mode == Mode.PAUSED) || !module.renderNextSpot.get()) return;
        StandHint h = hintNow;
        if (h != null) {
            boxes.box(h.floor(), SPOT_SIDE, SPOT_LINE, ShapeMode.BOTH);
            double r = 0.08;
            boxes.box(h.x() - r, h.y(), h.z() - r, h.x() + r, h.y() + 0.16, h.z() + r, POINT, POINT, ShapeMode.BOTH);
        }
        BlockPos t = actionPos();
        if (t != null) boxes.box(t, TARGET_SIDE, TARGET, ShapeMode.LINES);
    }
}
