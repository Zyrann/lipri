package com.lirpri.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lirpri.Lirpri;
import com.lirpri.execute.ExecSettings;
import com.lirpri.filter.FilteredTargets;
import com.lirpri.planner.PlannerConfig;
import com.lirpri.schematic.PlacementChoice;
import com.lirpri.ui.Chat;
import com.lirpri.ui.core.HudLayout.XAnchor;
import com.lirpri.ui.core.HudLayout.YAnchor;
import com.lirpri.ui.core.HudPlacements;
import com.lirpri.ui.draw.Pal;
import com.lirpri.ui.hud.HudStyle;
import com.lirpri.walk.MovementProfile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every setting of Lirpri, in one place (it was the "Lipri" Meteor module; MIGRATION.md section 2.1), and the place of the HUD panels.
 *
 * <p>Same names, same defaults, same ranges as before. They are stored as JSON in {@code <game dir>/config/lirpri.json} (only what differs from the default),
 * shown and edited in the SETTINGS tab of the Lirpri screen, and changed from the {@code /lipri} commands where those need to (the global filter rules).
 * Read them anywhere with {@code SbConfig.get().xyz.get()}; a value is always valid (see {@link Setting}).
 *
 * <p>Everything here is read on the game's main thread; the planner thread only ever sees a snapshot ({@link #plannerConfig()} builds a new immutable object).
 */
public final class SbConfig {
    // ---------------------------------------------------------------------------------------------- the registry (declared first: the fields below register in it)

    private final List<Setting<?>> all = new ArrayList<>();
    private final Map<String, Setting<?>> byName = new LinkedHashMap<>();
    private final HudPlacements hud = new HudPlacements();

    private <S extends Setting<?>> S reg(S s) {
        if (byName.put(s.name, s) != null) throw new IllegalStateException("two settings called " + s.name);
        all.add(s);
        return s;
    }

    /** Registers a setting whose change has to be noticed by something else (the filters cache the global rules). */
    private <S extends Setting<?>> S reg(S s, Runnable onChanged) {
        s.onChanged(onChanged);
        return reg(s);
    }

    private BoolSetting bool(String group, String name, boolean def, String description) {
        return reg(new BoolSetting(group, name, description, def));
    }

    private IntSetting integer(String group, String name, int def, int min, int max, int sliderMin, int sliderMax, String description) {
        return reg(new IntSetting(group, name, description, def, min, max, sliderMin, sliderMax));
    }

    private DoubleSetting decimal(String group, String name, double def, double min, double max, double sliderMin, double sliderMax, String description) {
        return reg(new DoubleSetting(group, name, description, def, min, max, sliderMin, sliderMax));
    }

    private <E extends Enum<E>> EnumSetting<E> choice(String group, String name, E def, String description) {
        return reg(new EnumSetting<>(group, name, description, def));
    }

    private ColorSetting color(String group, String name, Rgba def, String description) {
        return reg(new ColorSetting(group, name, description, def));
    }

    // ---------------------------------------------------------------------------------------------- General

    public static final String G_GENERAL = "General", G_FILTERS = "Filters", G_RENDER = "Debug render", G_PLANNER = "Planner", G_CLEARING = "Clearing",
        G_BUILD = "Build", G_RESTOCK = "Restocking", G_INTERFACE = "Interface", G_HUD = "HUD";

    public final EnumSetting<PlacementChoice> placements = choice(G_GENERAL, "placements", PlacementChoice.SELECTED_OR_ALL,
        "Which Litematica placements to read: the selected one (if it is enabled), or every enabled one.");

    // ---------------------------------------------------------------------------------------------- Filters (/lipri ignore, /lipri replace)
    // What to leave alone or build differently in EVERY schematic. A rule for ONE schematic is saved by the commands in Lirpri/filters/<schematic>.json. Both kinds
    // are applied before anything else looks at the schematic (com.lirpri.filter): the plan, the material list, the debug render, the verification and the final
    // check all see the result.

    public final BlockListSetting ignoreBlocks = reg(new BlockListSetting(G_FILTERS, "ignore-blocks",
        "Block types that are never built, broken, counted or drawn, in every schematic. (/lipri ignore add <block> global; for one schematic only: /lipri ignore add <block>)",
        List.of()), FilteredTargets::changed);

    public final StringListSetting replaceRules = reg(new StringListSetting(G_FILTERS, "replace-rules",
        "One \"from -> to\" per line, e.g. minecraft:cobblestone -> minecraft:stone: every 'from' is built as 'to' and keeps every property both blocks have "
            + "(facing, half, axis, type, waterlogged...). Applies to every schematic. /lipri replace <from> <to> shows the redstone / physics warnings first; "
            + "a rule written here is applied as it stands.", List.of()), FilteredTargets::changed);

    public final BoolSetting ignoreIllegalBlocks = bool(G_FILTERS, "ignore-illegal-blocks", true,
        "Leave out the blocks survival cannot make (light, barrier, command blocks, bedrock, spawners, infested blocks, ... the full list with a reason for each is in FILTERS.md): "
            + "same effect as /lipri ignore add <block>, reported as \"ignored: illegal in survival (N)\". They are never counted as missing, MANUAL or failed.");

    // ---------------------------------------------------------------------------------------------- Debug render

    /** The one switch for the outlines (it used to be the module's on/off AND this setting, both had to be on; the module was off by default, so this is too). */
    public final BoolSetting debugRender = bool(G_RENDER, "debug-render", false,
        "Outline every target block of the placement that is not correct in the world yet (cyan = empty, red = wrong block, orange = wrong state).");

    public final IntSetting renderDistance = integer(G_RENDER, "render-distance", 64, 8, 512, 8, 256, "Only outline blocks this close to you (in blocks).");

    public final IntSetting maxBoxes = integer(G_RENDER, "max-outlines", 2000, 100, 50000, 100, 10000, "Never draw more than this many outlines (the closest ones are drawn).");

    public final EnumSetting<ShapeMode> shapeMode = choice(G_RENDER, "shape-mode", ShapeMode.LINES, "Lines only, faint sides only, or both.");

    public final ColorSetting emptyColor = color(G_RENDER, "empty-color", new Rgba(0, 200, 255, 255),
        "Colour for a target block where the world has nothing (air) or something that placing simply replaces.");

    public final ColorSetting wrongBlockColor = color(G_RENDER, "wrong-block-color", new Rgba(255, 50, 50, 255), "Colour for a target block where a DIFFERENT block is in the world.");

    public final ColorSetting wrongStateColor = color(G_RENDER, "wrong-state-color", new Rgba(255, 190, 0, 255),
        "Colour for a target block where the right block is there but facing/half/open/etc. is wrong.");

    // ---------------------------------------------------------------------------------------------- Planner (/lipri plan, /lipri materials)
    // How the plan weighs the player's work. Only the ORDER of legal steps changes with these (every step is still checked), so no value can make a plan wrong - only
    // more or less work.

    private final IntSetting planSeconds = integer(G_PLANNER, "plan-time-limit", 120, 10, 1200, 10, 600,
        "Longest time the planner may think (seconds). Big builds need more; the game keeps running meanwhile.");

    private final DoubleSetting costNewScaffold = decimal(G_PLANNER, "cost-new-scaffold", PlannerConfig.Efficiency.defaults().newTemp(), 0, 1000, 0, 100,
        "Cost of every temporary scaffold block that has to be placed (and broken again). High = fewer scaffolds.");

    private final DoubleSetting costBreakUnderFeet = decimal(G_PLANNER, "cost-pillar-down", PlannerConfig.Efficiency.defaults().descend(), 0, 1000, 0, 100,
        "Cost of every scaffold block the player must break under the feet to get down to the next spot. High = stays up while there is work up there.");

    private final DoubleSetting costNewSpot = decimal(G_PLANNER, "cost-new-spot", PlannerConfig.Efficiency.defaults().stand(), 0, 1000, 0, 50,
        "Cost of moving to another standing spot at all. Higher = more blocks placed from one spot.");

    private final DoubleSetting costHeight = decimal(G_PLANNER, "cost-height-change", PlannerConfig.Efficiency.defaults().height(), 0, 1000, 0, 50,
        "Cost per block of going up or down between two spots.");

    private final DoubleSetting costWalk = decimal(G_PLANNER, "cost-walk", PlannerConfig.Efficiency.defaults().walk(), 0, 1000, 0, 10, "Cost per block walked.");

    private final DoubleSetting costOrder = decimal(G_PLANNER, "cost-out-of-order", PlannerConfig.Efficiency.defaults().order(), 0, 1000, 0, 10,
        "Cost per place a block is taken out of the normal order (bottom-up, inside-out, phases). Keeps that order as a tie-breaker.");

    private final DoubleSetting costTurn = decimal(G_PLANNER, "cost-turn", PlannerConfig.Efficiency.defaults().turn(), 0, 10, 0, 0.5,
        "Experimental. Cost per degree the view turns from one click to the next. 0 = off (the default): 0.1 turns the view 18 % less on the "
            + "owner's farm but adds 40 % more standing-spot changes, and some orders it makes are harder to plan.");

    private final IntSetting lookAhead = integer(G_PLANNER, "look-ahead", PlannerConfig.Efficiency.defaults().window(), 1, 64, 1, 32,
        "How many of the next blocks are compared by cost before choosing (1 = no comparing, always the normal order).");

    private final DoubleSetting reachMargin = decimal(G_PLANNER, "reach-margin", PlannerConfig.DEFAULT_REACH_MARGIN, 0.0, 1.5, 0.0, 1.0,
        "How far inside the real 4.5-block reach every click stays (blocks). ONE value for planning, checking and building.");

    // ---------------------------------------------------------------------------------------------- Clearing (Stage 5, CLAUDE.md tasks 1-2)
    // Wrong blocks in the schematic's own cells, and terrain inside its placement boxes.

    public final EnumSetting<PlannerConfig.ClearMode> clearArea = choice(G_CLEARING, "clear-area", PlannerConfig.ClearMode.FULL,
        "What happens to real blocks inside the schematic's own placement boxes that sit where the schematic wants AIR. OFF: left alone. "
            + "IN_THE_WAY: only the cells the plan really needs are cleared - where it stands, walks and looks through, and the target cells; the rest "
            + "of the terrain in the box stays. FULL: every such cell is emptied. Never touches anything "
            + "below the schematic's lowest layer or outside its boxes (a temporary dig to get around something is not affected by this setting).");

    public final BoolSetting allowBreakWrong = bool(G_CLEARING, "allow-break-wrong-blocks", true,
        "A target cell holding a DIFFERENT block than the schematic wants: break it and place the right one. Off: such a cell is left for you "
            + "(MANUAL, reason OCCUPIED) and the build goes on around it.");

    public final BoolSetting allowBreakContainersWithItems = bool(G_CLEARING, "allow-break-containers-with-items", false,
        "A chest, barrel, hopper, furnace, dispenser/dropper or brewing stand that has to be broken (wrong block, or in the way of clearing) "
            + "and still holds items: off (default), the build PAUSES and asks you first, never breaking it by itself. On: it is broken like any other "
            + "block (the items drop).");

    public final BoolSetting allowPits = bool(G_CLEARING, "allow-pits", true,
        "A block that has to be placed while looking UP (an upward observer, a downward piston or dropper) cannot be reached from flat ground: "
            + "the plan then digs a small pit next to it, stands in it, places the block and fills the pit again with what it dug (a grass block comes back "
            + "as dirt, and the difference is listed). Never next to water or lava, under sand or gravel, or in a cell of the schematic. Off: such a block is "
            + "left for you (ORIENTATION_IMPOSSIBLE).");

    public final IntSetting maxClear = integer(G_CLEARING, "max-clear", PlannerConfig.DEFAULT_MAX_CLEAR, 100, 200_000, 100, 20_000,
        "Safety limit: the plan refuses to clear more than this many cells at once (a mountain or an ocean is not something "
            + "to dig out by accident). Lower the Clear area setting to OFF or IN_THE_WAY instead of raising this for a build that needs it.");

    // ---------------------------------------------------------------------------------------------- Build (/lipri start): how the executor acts
    // Every click is still re-checked against the live world before it is made.

    private final IntSetting verifyTicks = integer(G_BUILD, "verify-ticks", 20, 5, 200, 5, 100,
        "How long to wait for the server to confirm a placed or broken block before retrying (ticks).");

    public final IntSetting serverSafetyMargin = integer(G_BUILD, "server-safety-margin", 150, 50, 1000, 50, 300,
        "Extra milliseconds between mining packets on multiplayer servers. The default leaves room for network delays; "
            + "single-player timing is unchanged. At least 50 ms is always kept.");

    private final BoolSetting pauseOnFocusLoss = bool(G_BUILD, "pause-on-focus-loss", true, "Pause the build when the game window loses focus.");

    public final BoolSetting renderNextSpot = bool(G_BUILD, "show-next-spot", true, "Outline where to stand next (and the exact point) while building.");

    public final BlockListSetting scaffoldBlocks = reg(new BlockListSetting(G_BUILD, "scaffold-blocks",
        "Cheap blocks used as temporary scaffolding (the first one you carry enough of is used).", List.of("minecraft:dirt", "minecraft:cobblestone", "minecraft:netherrack")));
    public final IntSetting scaffoldReserve = integer(G_BUILD, "scaffold-reserve", 4, 0, 64, 0, 16,
        "Extra scaffold blocks to carry above the planned peak, in case some drops cannot be collected.");

    public final BoolSetting movementTrace = bool(G_BUILD, "movement-trace", false,
        "Write Lipri/logs/trace-<time>.csv: one row per rendered frame (camera yaw / pitch, position, "
            + "frame time), one per tick (every key pressed, position, velocity, the look, previous look, the waypoint, server corrections) and one "
            + "per movement packet sent, plus every jump with its reason and every server position correction. Turn it on and send the file "
            + "when the movement or the aim looks wrong (twitching while walking, a jerky camera). tools/analyze_trace.py turns it into numbers.");

    private final BoolSetting pickupDrops = bool(G_BUILD, "pickup-drops", true, "Walk over the scaffold blocks that drop when they are broken and pick them up again.");

    private final IntSetting pickupDetour = integer(G_BUILD, "pickup-detour", 3, 0, 12, 0, 8, "Most blocks out of his way the player walks for one dropped scaffold block.");

    public final IntSetting stuckSeconds = integer(G_BUILD, "stuck-seconds", 120, 15, 1800, 15, 600,
        "Stuck watchdog: when no block of the build has been placed or mined for this many seconds, the current action is stopped, "
            + "the reason is worked out (UNREACHABLE / NO_FACE / MISSING_ITEM / PATH_BLOCKED / WRONG_BLOCK / SERVER_REJECTED / UNSAFE_REDSTONE / FLUID_ESCAPE), it is written "
            + "to the build log and the build is planned again. The same block is never tried more than 3 times: then it is left for you, with the reason, and the build goes on. "
            + "Scaffold work does not count as progress. Waiting for you (eating, a chest with items, a missing item) does not count as time.");

    // ---------------------------------------------------------------------------------------------- Restocking (Stage 7): containers and shulker boxes

    public final BoolSetting useNearbyContainers = bool(G_RESTOCK, "use-nearby-containers", false,
        "Also take materials from any chest, barrel, ender chest or shulker box within the radius below (besides the containers you marked with "
            + "/lipri source add). Never from a container that belongs to the schematic or to a cell you ignored, and never from a trapped chest unless you marked it by hand.");

    public final IntSetting nearbyContainerRadius = integer(G_RESTOCK, "nearby-container-radius", 16, 1, 64, 4, 48,
        "How far (blocks, every direction, from where the player stands) use-nearby-containers looks for containers.");

    public final BoolSetting useInventoryShulkers = bool(G_RESTOCK, "use-shulkers-in-inventory", true,
        "Shulker boxes in your inventory are used as a source: one is put down on a safe spot (outside the build, flat, room to open), "
            + "opened, emptied of what the build needs, broken and picked up again. If it cannot be found afterwards the build stops and says where it is.");

    public final IntSetting restockLookahead = integer(G_RESTOCK, "restock-lookahead", 40, 10, 400, 10, 200,
        "How many steps ahead the builder looks: when something the next steps place is not in the inventory, it goes to the containers at the next good "
            + "moment (on the ground, not mid-redstone), takes what is needed soonest plus scaffold blocks, and plans again from where it stands.");

    public final IntSetting restockReserveSlots = integer(G_RESTOCK, "restock-reserve-slots", 1, 0, 8, 0, 4,
        "Inventory slots a trip leaves free (for the drops of the scaffold, and for a shulker box that comes back to the inventory).");

    public final IntSetting waterRefillRadius = integer(G_RESTOCK, "water-refill-radius", 16, 1, 64, 4, 32,
        "Look for a regenerating water source outside the schematic within this many blocks. Every refill uses a real bucket click and waits for the source to return.");
    public final BoolSetting makeWaterRefillPool = bool(G_RESTOCK, "make-water-refill-pool", true,
        "When no reachable source is found, plan a 2x2 pool outside the schematic using two real seed buckets and owned walls.");
    public final BoolSetting cleanupWaterRefillPool = bool(G_RESTOCK, "cleanup-water-refill-pool", true,
        "At the end, plug every pool water cell first, then remove only its owned walls and plugs. Its original ground is kept.");

    public enum FluidSealMode { OFF, ASK, AUTO }
    public final EnumSetting<FluidSealMode> sealFluidLeaksOutside = choice(G_BUILD, "seal-fluid-leaks-outside-the-build", FluidSealMode.ASK,
        "Add permanent blocks outside the schematic to stop a fluid leak: never, ask first, or automatically. Inside leaks are always refused.");

    // ---------------------------------------------------------------------------------------------- Interface (screens, toasts, sounds)
    // Only looks: no setting here changes what the builder does.

    public final ColorSetting accentColor = color(G_INTERFACE, "accent-color", new Rgba(128, 255, 32, 255),
        "The one colour of the Lipri interface: the progress bar and the main button (the game's experience-bar green by default).");

    public final EnumSetting<Chat.Mode> chatMessages = choice(G_INTERFACE, "chat-messages", Chat.Mode.OFF,
        "What Lipri writes to the chat by itself. OFF (the default): nothing - the toasts, the HUD and the events list on the Dashboard say it, and the build log "
            + "has everything. ERRORS: only errors. ALL: everything. Answers to commands you type (/lipri status, /lipri materials ...) are always written, and with OFF a critical "
            + "error is still written when no Lipri panel is visible on your HUD.");

    public final BoolSetting toasts = bool(G_INTERFACE, "toasts", true,
        "Small notices at the top right: build started, paused (and why), resumed, missing items, restock trip, a problem, build finished.");

    public final IntSetting toastSeconds = integer(G_INTERFACE, "toast-seconds", 5, 2, 20, 2, 12, "How long a toast stays on screen.");

    public final BoolSetting sounds = bool(G_INTERFACE, "sounds", true,
        "A soft click when a build starts, a chime when it finishes, a low tone for a problem (vanilla sounds, quiet).");

    public final DoubleSetting soundVolume = decimal(G_INTERFACE, "sound-volume", 0.35, 0, 1, 0, 1,
        "How loud those sounds are (0 = silent, 1 = as loud as the game's own interface sounds).");

    // ---------------------------------------------------------------------------------------------- HUD (where the panels sit is edited with "Edit HUD layout")

    public final EnumSetting<HudStyle> hudStyle = choice(G_HUD, "hud-style", HudStyle.DETAILED,
        "Progress panel. MINIMAL: one line and a bar. DETAILED: name, percentage, bar, blocks and time left.");

    public final BoolSetting hudHideWhenNoBuild = bool(G_HUD, "hud-hide-when-no-build", true, "Hide the progress and info panels while no schematic is loaded in Litematica.");

    public final IntSetting hudMissingItems = integer(G_HUD, "hud-missing-items", 5, 0, 7, 0, 7,
        "Info panel: how many missing or low items it lists as item slots (0 = none).");

    public final IntSetting hudCollectRows = integer(G_HUD, "hud-collect-rows", 6, 1, 12, 1, 12,
        "Collect list: most items listed at once (the rest is summed up as \"+N more\"). The list also never grows taller than the window.");

    // ---------------------------------------------------------------------------------------------- derived values (what the planner and the executor read)

    /** The planner settings as chosen here (planner defaults for everything that has no setting). */
    public PlannerConfig plannerConfig() {
        PlannerConfig.Efficiency e = new PlannerConfig.Efficiency(costNewScaffold.get(), costBreakUnderFeet.get(), costNewSpot.get(),
            costHeight.get(), costWalk.get(), costOrder.get(), lookAhead.get(), costTurn.get());
        return PlannerConfig.defaults().withMaxMillis(planSeconds.get() * 1000L).withEfficiency(e).withReachMargin(reachMargin.get())
            .withClearMode(clearArea.get()).withBreakWrong(allowBreakWrong.get()).withMaxClear(maxClear.get()).withAllowPits(allowPits.get());
    }

    /** The executor settings as chosen here (the one, careful, way of moving: {@link MovementProfile#CAREFUL}). */
    public ExecSettings execSettings() {
        return new ExecSettings(plannerConfig().effectiveReach(), MovementProfile.CAREFUL, verifyTicks.get(), pauseOnFocusLoss.get(),
            List.copyOf(scaffoldBlocks.get()), pickupDrops.get(), pickupDetour.get(), allowBreakContainersWithItems.get(),
            stuckSeconds.get(), useNearbyContainers.get(), nearbyContainerRadius.get(), useInventoryShulkers.get(), restockLookahead.get(), restockReserveSlots.get(),
            serverSafetyMargin.get());
    }

    public PlacementChoice placementChoice() {
        return placements.get();
    }

    // ---------------------------------------------------------------------------------------------- access

    /** Every setting, in the order they are shown. */
    public List<Setting<?>> all() {
        return List.copyOf(all);
    }

    /** The setting called {@code name}, or null. */
    public Setting<?> find(String name) {
        return byName.get(name);
    }

    /** Sets a setting by name from a value of the right kind (the dev harness and the migration); false when there is no such setting or the value does not fit. */
    @SuppressWarnings("unchecked")
    public boolean setValue(String name, Object value) {
        Setting<?> s = find(name);
        if (s == null) return false;
        try {
            return ((Setting<Object>) s).set(value);
        } catch (ClassCastException e) {
            return false;
        }
    }

    /** The sections in the order they are shown, each with its settings. */
    public Map<String, List<Setting<?>>> groups() {
        Map<String, List<Setting<?>>> out = new LinkedHashMap<>();
        for (Setting<?> s : all) out.computeIfAbsent(s.group, k -> new ArrayList<>()).add(s);
        return out;
    }

    /** Where the three HUD panels sit. */
    public HudPlacements hud() {
        return hud;
    }

    /** Every setting back to its default (the HUD layout is separate: {@code hud().reset()}). */
    public void resetAll() {
        for (Setting<?> s : all) s.reset();
    }

    // ---------------------------------------------------------------------------------------------- the file

    private static SbConfig instance;
    private static volatile boolean dirty;
    private static long lastSaveNanos;
    private static java.nio.file.Path fileOverride;

    private SbConfig() {
        // the interface reads the accent colour from here each time it draws, so a change shows at once
        Pal.accentFrom(() -> accentColor.get().argb());
        debugRender.onChanged(com.lirpri.render.DebugRender::switched);
    }

    /** The one config. Loaded from {@code config/lirpri.json} the first time it is asked for (or migrated once from an old Meteor file, see {@link MeteorMigration}). */
    public static synchronized SbConfig get() {
        if (instance == null) {
            instance = new SbConfig();
            instance.load();
        }
        return instance;
    }

    /** Tests: a fresh config that reads and writes {@code file} (or nothing when null). */
    public static synchronized SbConfig forFile(java.nio.file.Path file) {
        fileOverride = file;
        instance = new SbConfig();
        instance.load();
        return instance;
    }

    /** Tests: forget the config (the next {@link #get()} loads again). */
    public static synchronized void forget() {
        instance = null;
        fileOverride = null;
        dirty = false;
    }

    /** True in the unit tests and the dev game runs (runSelftest / runServertest): the config then lives in memory only, so a run always starts from the defaults. */
    static boolean memoryOnly() {
        return fileOverride == null && Boolean.getBoolean("lirpri.config.memory");
    }

    static void markDirty() {
        dirty = true;
    }

    private java.nio.file.Path file() {
        if (fileOverride != null) return fileOverride;
        return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("lirpri.json");
    }

    private void load() {
        if (memoryOnly()) return;
        try {
            java.nio.file.Path f = file();
            String previous = com.lirpri.data.StorageFormat.previousId();
            if (fileOverride == null && !previous.isEmpty() && java.nio.file.Files.notExists(f)) {
                java.nio.file.Path old = f.resolveSibling(previous + ".json");
                if (java.nio.file.Files.isRegularFile(old)) java.nio.file.Files.copy(old, f);
            }
            if (java.nio.file.Files.isRegularFile(f)) {
                applyJson(com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject());
            } else {
                String from = MeteorMigration.run(this);
                if (from != null) {
                    migratedFrom = from;
                    Lirpri.LOG.info("Lipri: copied your settings once from {} into {}", from, f);
                    saveNow();
                }
            }
        } catch (RuntimeException | java.io.IOException e) {
            Lirpri.LOG.warn("Lipri: could not read the settings file, using the defaults: {}", e.toString());
            try {
                java.nio.file.Path f = file();
                if (java.nio.file.Files.isRegularFile(f)) java.nio.file.Files.move(f, f.resolveSibling("lirpri.json.broken"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.io.IOException | RuntimeException ignored) {
                // nothing else to do
            }
        }
        dirty = false;
    }

    /** What the file said about where it came from ("meteor-client/modules.nbt"), kept so it stays in the file. */
    private String migratedFrom;

    void migrated(String from) {
        migratedFrom = from;
    }

    /** Reads the settings and the HUD layout from a parsed config file; whatever is missing or unusable stays as it is. */
    public void applyJson(JsonObject root) {
        if (root.has("migratedFrom") && root.get("migratedFrom").isJsonPrimitive()) migratedFrom = root.get("migratedFrom").getAsString();
        JsonObject s = root.has("settings") && root.get("settings").isJsonObject() ? root.getAsJsonObject("settings") : new JsonObject();
        for (Map.Entry<String, JsonElement> e : s.entrySet()) {
            Setting<?> setting = byName.get(e.getKey());
            if (setting != null && !setting.loadJson(e.getValue())) Lirpri.LOG.warn("Lipri: ignored the unusable value of '{}' in the settings file", e.getKey());
        }
        if (root.has("hud") && root.get("hud").isJsonObject()) {
            JsonObject h = root.getAsJsonObject("hud");
            for (HudPlacements.Id id : HudPlacements.Id.values()) {
                if (!h.has(id.key) || !h.get(id.key).isJsonObject()) continue;
                try {
                    hud.set(id, placementFromJson(h.getAsJsonObject(id.key), HudPlacements.defaultFor(id)));
                } catch (RuntimeException ex) {
                    Lirpri.LOG.warn("Lipri: ignored the unusable layout of the HUD panel '{}'", id.key);
                }
            }
        }
    }

    /** The file's content: only what differs from the defaults. */
    public JsonObject toJson() {
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        if (migratedFrom != null) root.addProperty("migratedFrom", migratedFrom);
        JsonObject s = new JsonObject();
        for (Setting<?> setting : all) if (!setting.isDefault()) s.add(setting.name, setting.toJson());
        root.add("settings", s);
        JsonObject h = new JsonObject();
        for (HudPlacements.Id id : HudPlacements.Id.values()) {
            if (!hud.get(id).equals(HudPlacements.defaultFor(id))) h.add(id.key, placementToJson(hud.get(id)));
        }
        root.add("hud", h);
        return root;
    }

    private static JsonObject placementToJson(HudPlacements.Placement p) {
        JsonObject o = new JsonObject();
        o.addProperty("anchorX", p.ax().name());
        o.addProperty("anchorY", p.ay().name());
        o.addProperty("x", p.ox());
        o.addProperty("y", p.oy());
        o.addProperty("scale", p.scale());
        o.addProperty("visible", p.visible());
        o.addProperty("stackUnderPrevious", p.stack());
        return o;
    }

    private static HudPlacements.Placement placementFromJson(JsonObject o, HudPlacements.Placement base) {
        XAnchor ax = o.has("anchorX") ? XAnchor.valueOf(o.get("anchorX").getAsString().toUpperCase(java.util.Locale.ROOT)) : base.ax();
        YAnchor ay = o.has("anchorY") ? YAnchor.valueOf(o.get("anchorY").getAsString().toUpperCase(java.util.Locale.ROOT)) : base.ay();
        return new HudPlacements.Placement(ax, ay, o.has("x") ? o.get("x").getAsInt() : base.ox(), o.has("y") ? o.get("y").getAsInt() : base.oy(),
            o.has("scale") ? o.get("scale").getAsInt() : base.scale(), o.has("visible") ? o.get("visible").getAsBoolean() : base.visible(),
            o.has("stackUnderPrevious") ? o.get("stackUnderPrevious").getAsBoolean() : base.stack());
    }

    /** The HUD layout changed (the layout mode, a reset): save it soon. */
    public void hudChanged() {
        markDirty();
    }

    /** Called every client tick: writes the file when something changed (at most once a second). */
    public static void tick() {
        if (!dirty || instance == null) return;
        long now = System.nanoTime();
        if (now - lastSaveNanos < 1_000_000_000L) return;
        instance.saveNow();
    }

    /** Writes the file now (when something changed). The screen calls it when it closes; the game calls it when it stops. */
    public static void flush() {
        if (dirty && instance != null) instance.saveNow();
    }

    /** Writes the file now. A failure is logged and never stops the game. */
    public synchronized void saveNow() {
        dirty = false;
        lastSaveNanos = System.nanoTime();
        if (memoryOnly()) return;
        try {
            java.nio.file.Path f = file();
            java.nio.file.Files.createDirectories(f.getParent());
            java.nio.file.Path tmp = f.resolveSibling("lirpri.json.tmp");
            String text = new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(toJson());
            java.nio.file.Files.writeString(tmp, text, java.nio.charset.StandardCharsets.UTF_8);
            try {
                java.nio.file.Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                java.nio.file.Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (java.io.IOException | RuntimeException e) {
            Lirpri.LOG.warn("Lipri: could not write the settings file: {}", e.toString());
        }
    }
}
