package com.smartbuilder.ui.model;

import com.smartbuilder.SmartBuilder;
import com.smartbuilder.compare.TargetComparator;
import com.smartbuilder.compare.TargetStatus;
import com.smartbuilder.execute.BuildSession;
import com.smartbuilder.execute.ScaffoldChoice;
import com.smartbuilder.filter.FilteredTargets;
import com.smartbuilder.materials.BlockMaterials;
import com.smartbuilder.execute.Restocker;
import com.smartbuilder.materials.MaterialMapper;
import com.smartbuilder.materials.MaterialStock;
import com.smartbuilder.config.SbConfig;
import com.smartbuilder.schematic.LitematicaReader;
import com.smartbuilder.schematic.PlacementChoice;
import com.smartbuilder.schematic.SchematicReadException;
import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import com.smartbuilder.ui.core.CollectList;
import com.smartbuilder.ui.core.MaterialRow;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Item;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The interface's picture of the build: one place that reads the Litematica placement, the world, the inventory, the marked containers and the
 * running {@link BuildSession}, and hands the result out as plain values ({@link BuildView}, {@link MaterialRow}). The dashboard, the
 * HUD panels and the toasts all read from here, so they can never disagree.
 *
 * <p>Cost control: reading the placement only happens when Litematica's fingerprint changes (the same cheap test the debug render uses), and the
 * comparison with the world is throttled and backs off for big schematics ({@code 2 x its own duration}). Nothing is computed unless some
 * part of the interface asked for the model within the last few seconds ({@link #touch}), so a player who never opens the screen and has no
 * HUD pays nothing. Main thread only.
 */
public final class UiModel {
    private static final UiModel INSTANCE = new UiModel();

    public static UiModel get() {
        return INSTANCE;
    }

    private static final int SIGNATURE_CHECK_TICKS = 10, FORCED_REREAD_TICKS = 600, NO_PLACEMENT_RETRY_TICKS = 20, SCAN_MIN_TICKS = 10, SCAN_IDLE_TICKS = 20;
    /** The model keeps itself current for this long after the last {@link #touch}. */
    private static final long TOUCH_GRACE_MS = 4000;

    private final MinecraftClient mc = MinecraftClient.getInstance();

    // ---- placement (read rarely)
    private TargetSet targets;
    private TargetSet rawTargets;
    private List<com.smartbuilder.ui.core.ProblemRow> problems=List.of();
    private List<com.smartbuilder.ui.core.ProblemRow> problemsOverride;
    public void overrideProblems(List<com.smartbuilder.ui.core.ProblemRow> values) { problemsOverride=values; }
    public List<com.smartbuilder.ui.core.ProblemRow> problems() { return problemsOverride!=null?problemsOverride:problems; }
    private TargetSet rawOverride;
    public void overrideRaw(TargetSet raw) { rawOverride=raw; }
    public TargetSet rawTargets() { return rawOverride!=null?rawOverride:rawTargets; }
    private String schematicName = "";
    private long lastSignature;
    private long lastFilterVersion = -1;
    private final Map<BlockState, BlockMaterials> materialCache = new IdentityHashMap<>();

    // ---- scan (the comparison with the world)
    private int done;
    private int total;
    private Map<Item, Integer> needed = new LinkedHashMap<>();
    private List<MaterialRow> rows = List.of();
    /** The schematic's own cells and box (every block of the placement, ignored ones too): the containers the builder may NOT use. Read with the targets. */
    private Set<BlockPos> rawCells = Set.of();
    private BlockPos rawMin = BlockPos.ORIGIN, rawMax = BlockPos.ORIGIN;
    /** The last read of the one shared count (loose items / shulker boxes carried / containers). */
    private MaterialStock.Counts counts = MaterialStock.Counts.EMPTY;

    // ---- scheduling
    private long tick;
    private long nextCheck, nextForcedRead, nextScan, nextRows;
    private long lastTouchMs;
    private String lastReadError;

    private final CollectList collect = new CollectList();

    private BuildView view = BuildView.NONE;
    /** Dev self-test only: shows this instead of the real build (demo data for the screenshots). */
    private volatile BuildView override;
    private volatile List<MaterialRow> rowsOverride;

    private UiModel() {
    }

    /** Some part of the interface is using the model right now: keep it current. Cheap; call it every frame it is shown. */
    public void touch() {
        lastTouchMs = System.currentTimeMillis();
    }

    public BuildView view() {
        return override != null ? override : view;
    }

    public List<MaterialRow> materials() {
        return rowsOverride != null ? rowsOverride : rows;
    }

    /** Dev only: a fixed picture for screenshots. Pass null to go back to the real one. */
    public void override(BuildView v, List<MaterialRow> r) {
        override = v;
        rowsOverride = r;
        if(r==null) problemsOverride=null;
        else {
            List<com.smartbuilder.ui.core.ProblemRow> missing=new ArrayList<>();
            for(MaterialRow row:r) if(row.status()==MaterialRow.Status.MISSING) missing.add(new com.smartbuilder.ui.core.ProblemRow(row.icon(),row.name(),null,null,null,"Missing "+Math.max(0,row.needed()-row.have()-row.inShulkers()-row.inChests())+" items everywhere.","Collect these items or mark a stocked source chest."));
            problemsOverride=List.copyOf(missing);
        }
    }

    public boolean placementLoaded() {
        return targets != null;
    }

    /** Called every client tick (main thread). */
    public void tick() {
        if (mc.world == null || mc.player == null) {
            if (targets != null) reset();
            return;
        }
        tick++;
        boolean wanted = System.currentTimeMillis() - lastTouchMs < TOUCH_GRACE_MS || BuildSession.current() != null && BuildSession.current().isBusy();
        if (wanted) {
            if (tick >= nextCheck) refreshTargets();
            if (targets != null && tick >= nextScan) scan();
            if (targets != null && tick >= nextRows) rebuildRows();
        }
        view = assemble();
        if (pinPending && (rowsFresh || tick - pinRequestedTick > 60)) resolvePin();
        if (collect.pinned()) {
            // follows the live counts (the shared one: inventory, shulker boxes, chests); says so once when everything is collected
            CollectList.Event e = collect.update(materials(), System.currentTimeMillis());
            if (e == CollectList.Event.COMPLETED) UiEvents.post(Toast.Kind.COLLECTED, "Everything the build was short of is collected.");
        }
    }

    private void reset() {
        targets = null;
        rawTargets = null;
        problems=List.of();
        schematicName = "";
        lastSignature = 0;
        lastFilterVersion = -1;
        done = total = 0;
        needed = new LinkedHashMap<>();
        rows = List.of();
        rawCells = Set.of();
        counts = MaterialStock.Counts.EMPTY;
        collect.unpin();
        view = BuildView.NONE;
        materialCache.clear();
    }

    // ------------------------------------------------------------------------------------------------ reading the placement

    private PlacementChoice choice() {
        SbConfig m = SbConfig.get();
        return m == null ? PlacementChoice.SELECTED_OR_ALL : m.placementChoice();
    }

    private void refreshTargets() {
        nextCheck = tick + SIGNATURE_CHECK_TICKS;
        long signature;
        try {
            signature = LitematicaReader.signature(choice());
        } catch (RuntimeException e) {
            return;
        }
        long filterVersion = FilteredTargets.version();
        if (targets != null && signature == lastSignature && filterVersion == lastFilterVersion && tick < nextForcedRead) return;
        try {
            FilteredTargets.Result r = FilteredTargets.read(choice());
            targets = r.targets();
            rawTargets = r.raw();
            Set<BlockPos> cells = new HashSet<>();
            for (TargetBlock tb : r.raw().blocks()) cells.add(tb.pos());
            rawCells = cells;
            if (r.raw().min() != null && r.raw().max() != null) {
                rawMin = r.raw().min();
                rawMax = r.raw().max();
            }
            schematicName = r.schematic() == null || r.schematic().isBlank() ? "Schematic" : r.schematic();
            lastSignature = signature;
            lastFilterVersion = filterVersion;
            lastReadError = null;
            nextForcedRead = tick + FORCED_REREAD_TICKS;
            nextScan = 0;
            materialCache.clear();
        } catch (SchematicReadException e) {
            targets = null;
        rawTargets = null;
        problems=List.of();
            done = total = 0;
            needed = new LinkedHashMap<>();
            rows = List.of();
            nextCheck = tick + NO_PLACEMENT_RETRY_TICKS;
            if (!e.getMessage().equals(lastReadError)) {
                lastReadError = e.getMessage();
                SmartBuilder.LOG.info("Interface: {}", e.getMessage());
            }
        } catch (RuntimeException e) {
            // a placement that cannot be read right now (Litematica busy): try again soon
            nextCheck = tick + NO_PLACEMENT_RETRY_TICKS;
        }
    }

    // ------------------------------------------------------------------------------------------------ comparing with the world

    /** Counts the blocks that are right and what the rest still needs (items). Back-off keeps big schematics cheap. */
    private void scan() {
        var cpuClock = java.lang.management.ManagementFactory.getThreadMXBean();
        boolean cpuTime = cpuClock.isCurrentThreadCpuTimeSupported() && cpuClock.isThreadCpuTimeEnabled();
        long start = cpuTime ? cpuClock.getCurrentThreadCpuTime() : System.nanoTime();
        int right = 0;
        Map<Item, Integer> need = new LinkedHashMap<>();
        LongOpenHashSet loaded = new LongOpenHashSet(), unloaded = new LongOpenHashSet();
        for (TargetBlock tb : targets.blocks()) {
            BlockPos pos = tb.pos();
            long chunk = ChunkPos.toLong(pos.getX() >> 4, pos.getZ() >> 4);
            boolean known;
            if (loaded.contains(chunk)) known = true;
            else if (unloaded.contains(chunk)) known = false;
            else if (mc.world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)) {
                loaded.add(chunk);
                known = true;
            } else {
                unloaded.add(chunk);
                known = false;
            }
            TargetStatus status = known ? TargetComparator.compare(tb.state(), mc.world.getBlockState(pos)) : TargetStatus.UNKNOWN;
            switch (status) {
                case CORRECT, SETTLING_ONLY -> right++;
                case WRONG_STATE -> {
                    // the right block stands there: it needs clicks, not items
                }
                default -> {
                    BlockMaterials m = materialCache.computeIfAbsent(tb.state(), MaterialMapper::forState);
                    for (BlockMaterials.ItemNeed n : m.items()) need.merge(n.item(), n.count(), Integer::sum);
                }
            }
        }
        done = right;
        total = targets.size();
        needed = need;
        nextRows = 0;
        // Back off for CPU work this scan actually did. A scheduling stall on a
        // busy PC must not turn a tiny scan into minutes of stale material rows.
        long end = cpuTime ? cpuClock.getCurrentThreadCpuTime() : System.nanoTime();
        long millis = Math.max(0, end - start) / 1_000_000L;
        BuildSession s = BuildSession.current();
        int base = s != null && s.isBusy() ? SCAN_MIN_TICKS : SCAN_IDLE_TICKS;
        nextScan = tick + Math.max(base, millis * 2);
    }

    private void rebuildRows() {
        nextRows = tick + 5;
        counts = readCounts();
        Map<Item, Integer> requirements = new java.util.LinkedHashMap<>(needed);
        ScaffoldView scaffold = scaffold();
        if (scaffold != null && scaffold.need() > 0) requirements.merge(scaffold.item(), scaffold.need(), Integer::sum);
        List<MaterialRow> out = new ArrayList<>(requirements.size());
        for (Map.Entry<Item, Integer> e : requirements.entrySet()) {
            Item item = e.getKey();
            out.add(new MaterialRow(item, item.getName().getString(), e.getValue(), counts.loose(item), counts.inShulkers(item), counts.inContainers(item)));
        }
        rows = out;
        rowsFresh = true;
        rebuildProblems();
    }

    private void rebuildProblems() {
        List<com.smartbuilder.ui.core.ProblemRow> issues = new ArrayList<>();
        BuildSession session = BuildSession.current();
        // The existing final report also includes dropped items, open pits and terrain.
        // Read it instead of duplicating live manual entries after completion.
        if (session != null && session.mode() == BuildSession.Mode.DONE) {
            for (var item : session.leftItems()) {
                String id = item.block().split("\\[", 2)[0];
                Block block = com.smartbuilder.filter.FilterApplier.block(com.smartbuilder.filter.FilterRules.normalize(id));
                if (block == null && item.code().equals("LEFT_LYING")) block = session.scaffoldBlock();
                issues.add(com.smartbuilder.ui.core.ProblemRow.fromReport(problemIcon(block == null ? null : block.getDefaultState()),
                    block == null ? item.block() : block.getName().getString(), item));
            }
        } else if(session!=null) for(var r:session.uiProblems()) {
            var p=r.pos(); var state=r.state();
            issues.add(new com.smartbuilder.ui.core.ProblemRow(problemIcon(state),state==null?"Blocked action":state.getBlock().getName().getString(),p.getX(),p.getY(),p.getZ(),com.smartbuilder.ui.core.ProblemRow.words(r.reason()),com.smartbuilder.ui.core.ProblemRow.actionFor(r.reason())));
        }
        for(var r:rows) if(r.status()==MaterialRow.Status.MISSING) issues.add(new com.smartbuilder.ui.core.ProblemRow(r.icon(),r.name(),null,null,null,"Missing "+Math.max(0,r.needed()-r.have()-r.inShulkers()-r.inChests())+" items everywhere.","Collect these items or mark a stocked source chest."));
        problems=List.copyOf(issues);

    }

    private Item problemIcon(BlockState state) {
        if (state == null) return net.minecraft.item.Items.BARRIER;
        // Minecraft Block.asItem has no item for fluids/wall variants; use the shared material mapper.
        Item item = state.getBlock().asItem();
        if (item != net.minecraft.item.Items.AIR) return item;
        var required = materialCache.computeIfAbsent(state,MaterialMapper::forState).items();
        return required.isEmpty() ? net.minecraft.item.Items.BARRIER : required.getFirst().item();
    }

    /**
     * The one shared count ({@link MaterialStock}, the same call {@code /sb materials} and the builder's start check make): loose items, items inside the shulker boxes
     * carried (read from the item stacks), what the marked / nearby containers held when last seen. The containers follow the builder's own rules (never the
     * schematic's own, ...), so the same rule set is given: the placement's cells and box.
     */
    private MaterialStock.Counts readCounts() {
        SbConfig m = SbConfig.get();
        Restocker restocker = null;
        if (m != null) {
            restocker = new Restocker(mc, m.execSettings());
            restocker.setSchematic(rawCells, rawMin, rawMax);
        }
        return MaterialStock.read(mc, restocker);
    }

    /** The last read of the shared count (for the screen's tooltips and the scaffold line). */
    public MaterialStock.Counts counts() {
        return counts;
    }

    /** The "collect list": the missing items pinned to the HUD so the owner can go and gather them (see {@link CollectList}). */
    public CollectList collectList() {
        return collect;
    }

    private boolean pinPending;
    private long pinRequestedTick;
    /** The rows were rebuilt since the pin was asked for (a pin from a stale picture would list yesterday's shortage). */
    private boolean rowsFresh;

    /**
     * The "Show on HUD" button and the key: pins the list of what the build is short of (everywhere the builder knows, shulker boxes carried included) to the HUD, or takes
     * it off again. The list is taken from fresh counts: the request waits for the next rebuild of the rows (at most a moment).
     */
    public void toggleCollect() {
        touch();
        if (collect.pinned()) {
            collect.unpin();
            pinPending = false;
            UiEvents.post(Toast.Kind.INFO, "Collect list hidden.");
            return;
        }
        pinPending = true;
        pinRequestedTick = tick;
        rowsFresh = false;
        nextCheck = 0;
        nextScan = 0;
        nextRows = 0;
        if (rowsOverride != null) { // dev screenshots: the sample rows are the picture
            rowsFresh = true;
            resolvePin();
        }
    }

    public boolean collectPinned() {
        return collect.pinned() || pinPending;
    }

    private void resolvePin() {
        pinPending = false;
        if (collect.pin(materials())) {
            com.smartbuilder.ui.hud.HudStack.ensureCollectElement();
            int n = collect.remainingKinds();
            UiEvents.post(Toast.Kind.INFO, "Collect list on the HUD: " + n + " item" + (n == 1 ? "" : "s") + " to get.");
        } else {
            UiEvents.post(Toast.Kind.INFO, targets == null && rowsOverride == null ? "Load a schematic first: nothing to collect yet."
                : "Nothing is missing: there is nothing to collect.");
        }
    }

    /** Forget what the containers held (the screen just changed the list of marked ones). */
    public void sourcesChanged() {
        nextRows = 0;
    }

    // ------------------------------------------------------------------------------------------------ the picture

    private BuildView assemble() {
        sealCells = BuildSession.pendingSealCells();
        BuildSession s = BuildSession.current();
        BuildSession.UiInfo info = s == null ? null : s.uiInfo();
        BuildView.State state;
        if (info == null || info.mode() == BuildSession.Mode.STOPPED) {
            state = targets == null ? BuildView.State.NONE : BuildView.State.READY;
        } else {
            state = switch (info.mode()) {
                case PLANNING, REPLANNING -> BuildView.State.PLANNING;
                case RUNNING -> BuildView.State.RUNNING;
                case PAUSED -> BuildView.State.PAUSED;
                case DONE -> BuildView.State.DONE;
                case FAILED -> BuildView.State.FAILED;
                case STOPPED -> targets == null ? BuildView.State.NONE : BuildView.State.READY;
            };
        }
        if (state == BuildView.State.NONE) return BuildView.NONE;
        String size = targets == null ? "" : targets.sizeText();
        boolean live = info != null && state != BuildView.State.READY;
        return new BuildView(state, schematicName, size, total, state == BuildView.State.DONE && total > 0 ? Math.max(done, 0) : done,
            live ? info.etaSeconds() : -1, live ? info.phase() : "", live ? info.action() : "", live ? info.note() : "",
            live ? info.profile() : "Careful", live && info.problem(), live ? info.elapsedMs() : 0);
    }

    private List<String> sealCells = List.of();
    public List<String> sealCells() { return sealCells; }

    // ------------------------------------------------------------------------------------------------ scaffold

    /** The scaffold block the build uses (or would use) and how fast it comes down, for the materials tab. Null while nothing is loaded. */
    public record ScaffoldView(Item item, String name, int have, int need, String speed, boolean usable) {
    }

    private ScaffoldView scaffoldCache;
    private long scaffoldTick = -100;

    public ScaffoldView scaffold() {
        if (mc.player == null || mc.world == null) return null;
        if (tick - scaffoldTick < 20) return scaffoldCache;
        scaffoldTick = tick;
        SbConfig m = SbConfig.get();
        if (m == null) return scaffoldCache = null;
        List<Block> candidates = List.copyOf(m.scaffoldBlocks.get());
        if (candidates.isEmpty()) return scaffoldCache = null;
        Map<Item, Integer> have = counts.totals(); // the same count as everywhere: loose + shulker boxes carried + containers (the build fetches scaffold like any material)
        Map<Item, Integer> spare = new HashMap<>();
        for (Block b : candidates) spare.put(b.asItem(), Math.max(0, have.getOrDefault(b.asItem(), 0) - needed.getOrDefault(b.asItem(), 0)));
        BuildSession s = BuildSession.current();
        Block inUse = s != null && (s.isBusy() || s.mode() == BuildSession.Mode.FAILED) ? s.scaffoldBlock() : null;
        var last = targets == null || inUse != null ? null
            : com.smartbuilder.command.PlanJob.lastFor(com.smartbuilder.command.PlanJob.key(targets));
        int need = inUse != null ? s.scaffoldNeeded() : last == null ? 0 : last.scaffoldNeeded(m.scaffoldReserve.get());
        List<ScaffoldChoice.Option> options = ScaffoldChoice.options(mc.player, mc.world, candidates, spare);
        ScaffoldChoice.Option pick = ScaffoldChoice.choose(options, Math.max(1, need));
        if (inUse != null) {
            for (ScaffoldChoice.Option o : options) if (o.block() == inUse) pick = o;
        }
        ScaffoldChoice.Option shown = pick != null ? pick : options.stream()
            .max(java.util.Comparator.comparingInt(ScaffoldChoice.Option::spare)).orElseThrow();
        return scaffoldCache = new ScaffoldView(shown.block().asItem(), shown.block().getName().getString(),
            shown.spare(), need, shown.timeText(), shown.spare() >= need);
    }
}
