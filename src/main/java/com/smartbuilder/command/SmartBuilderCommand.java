package com.smartbuilder.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.smartbuilder.SmartBuilder;
import com.smartbuilder.compare.WorldComparison;
import com.smartbuilder.execute.BuildSession;
import com.smartbuilder.execute.ScaffoldChoice;
import com.smartbuilder.export.PlanExporter;
import com.smartbuilder.filter.FilteredTargets;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.io.PlanText;
import com.smartbuilder.log.BuildLog;
import com.smartbuilder.materials.MaterialReport;
import com.smartbuilder.materials.MaterialReport.Line;
import com.smartbuilder.materials.MaterialReport.ManualEntry;
import com.smartbuilder.materials.MaterialStock;
import com.smartbuilder.config.SbConfig;
import com.smartbuilder.ui.Chat;
import com.smartbuilder.report.MaterialsText;
import com.smartbuilder.report.PlanReport;
import com.smartbuilder.schematic.LitematicaReader;
import com.smartbuilder.schematic.PlacementChoice;
import com.smartbuilder.schematic.SchematicReadException;
import com.smartbuilder.schematic.TargetSet;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.item.Item;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code /sb ...} - the client command (Fabric API {@code fabric-command-api-v2}: the line is handled on the client and never sent to the server; tab completion
 * comes from the Brigadier tree below).
 *
 * {@code plan} (read the placement and plan the whole build in the background), {@code materials} (with the scaffold blocks the
 * plan needs), {@code export}, {@code status}, and the build itself: {@code start}, {@code pause}, {@code resume}, {@code stop} and
 * {@code step} (one step, then pause) - see {@link BuildSession}.
 */
public class SmartBuilderCommand extends CommandOut {
    private static final int MAX_CHAT_MATERIAL_LINES = 40;
    private static final int MAX_CHAT_MANUAL_LINES = 10;

    /** Registers {@code /sb} (called when the game builds the client command dispatcher). */
    public static void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        LiteralArgumentBuilder<FabricClientCommandSource> root = literal("sb");
        new SmartBuilderCommand().build(root);
        dispatcher.register(root);
    }

    private void build(LiteralArgumentBuilder<FabricClientCommandSource> builder) {
        builder.executes(context -> {
            Chat.asReply(this::help);
            return SINGLE_SUCCESS;
        });
        builder.then(literal("plan").executes(context -> {
            Chat.asReply(this::plan);
            return SINGLE_SUCCESS;
        }));
        builder.then(literal("materials").executes(context -> {
            Chat.asReply(this::materials);
            return SINGLE_SUCCESS;
        }));
        builder.then(literal("export").executes(context -> {
            Chat.asReply(this::export);
            return SINGLE_SUCCESS;
        }));
        builder.then(literal("status").executes(context -> {
            Chat.asReply(this::status);
            return SINGLE_SUCCESS;
        }));
        builder.then(literal("left").executes(context -> {
            // Stage 6: what the last finished build left for you (the coordinates are clickable); the same list is in smartbuilder/reports/
            Chat.asReply(BuildSession::showLeft);
            return SINGLE_SUCCESS;
        }));
        builder.then(literal("start").executes(context -> {
            Chat.asReply(() -> BuildSession.start(false));
            return SINGLE_SUCCESS;
        }).then(literal("confirm-tnt").executes(context -> {
            // Stage 6, redstone rule 4: TNT is only placed when the owner says so (last of all, and only where nothing nearby could power it)
            Chat.asReply(() -> BuildSession.start(false, true));
            return SINGLE_SUCCESS;
        })));
        builder.then(literal("pause").executes(context -> {
            Chat.asReply(BuildSession::pauseCommand);
            return SINGLE_SUCCESS;
        }));
        builder.then(literal("seal").then(literal("confirm").executes(context -> {
            Chat.asReply(BuildSession::confirmFluidSeal);
            return SINGLE_SUCCESS;
        })));
        builder.then(literal("resume").executes(context -> {
            Chat.asReply(() -> BuildSession.resume(false));
            return SINGLE_SUCCESS;
        }));
        builder.then(literal("stop").executes(context -> {
            Chat.asReply(BuildSession::stop);
            return SINGLE_SUCCESS;
        }));
        builder.then(literal("gui").executes(context -> {
            // the SmartBuilder screen (the same one the key opens): later, because the chat screen closes itself right after a command was sent
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            mc.execute(() -> com.smartbuilder.ui.UiHooks.open(mc));
            return SINGLE_SUCCESS;
        }));
        builder.then(literal("step").executes(context -> {
            // one step, then pause: starts the build if nothing is running, else resumes it for one step
            Chat.asReply(() -> {
                if (BuildSession.current() == null || !BuildSession.current().isBusy()) BuildSession.start(true);
                else BuildSession.resume(true);
            });
            return SINGLE_SUCCESS;
        }));
        FilterCommands.attach(builder, this); // /sb ignore ... and /sb replace ...
        SourceCommands.attach(builder, this); // /sb source ... (Stage 7)
    }

    // ------------------------------------------------------------------------------------------------ /sb

    private void help() {
        info("Lipri: press the key set in Controls (default J) or type /sb gui to open the screen - everything below can be done there with clicks.");
        info("/sb start - plan from the real world, check materials, then build (/sb pause / /sb resume / /sb stop / /sb step = one step)");
        info("/sb start confirm-tnt - the same, and TNT blocks of the schematic are built too (last of all, and only where nothing could power them)");
        info("/sb plan - read the Litematica placement, plan the whole build (in the background) and show how much work it is");
        info("/sb materials - blocks needed vs what you carry vs what is missing");
        info("/sb status - versions, Litematica placements");
        info("/sb left - what the last finished build left for you: coordinates (click to copy), block, reason, what to do (also written to smartbuilder/reports/)");
        info("/sb export - write the placement + the real world around it as a planner file (then: gradlew planFile)");
        info("/sb ignore add <block> | here | remove | list | clear - blocks the build must leave alone (see /sb ignore)");
        info("/sb replace <from> <to> [confirm] | remove | list | clear - build another block instead (see /sb replace)");
        info("/sb source add | remove | list | clear - containers (chest, barrel, ender chest, shulker box) the build takes materials from (see /sb source)");
        info("Switch on debug-render (SETTINGS tab, Debug render) to see outlines of missing / wrong blocks.");
    }

    // ------------------------------------------------------------------------------------------------ /sb status

    private void status() {
        for (String line : SmartBuilder.environmentLines()) info("%s", line);
        SbConfig module = module();
        info("Debug render: %s, placements setting: %s", module != null && module.debugRender.get() ? "on" : "off",
            module == null ? "?" : module.placementChoice().name());
        try {
            TargetSet targets = readTargets(null);
            info("Litematica: %d placement(s) read, %d target blocks (after the filters).", targets.placements().size(), targets.size());
        } catch (SchematicReadException e) {
            warning("%s", e.getMessage());
        }
        for (String line : BuildSession.statusLines()) info("%s", line);
    }

    // ------------------------------------------------------------------------------------------------ /sb plan

    private void plan() {
        BuildLog log = SmartBuilder.buildLog();
        log.beginSession("sb plan", SmartBuilder.environmentLines());

        TargetSet targets;
        try {
            targets = readTargets(log);
        } catch (SchematicReadException e) {
            error("%s", e.getMessage());
            log.warn("sb plan: " + e.getMessage());
            return;
        }

        WorldComparison comparison = mc.world == null ? null : WorldComparison.compare(targets, mc.world);
        List<String> lines = PlanReport.summary(targets, comparison);
        show(lines);
        log.section("Plan summary", lines);

        if (targets.isEmpty()) {
            warning("The placement contains no blocks (only air?). Nothing written.");
            return;
        }
        try {
            Path file = PlanReport.writeTargetsFile(SmartBuilder.files().dataDir(), targets);
            info("Wrote the full target list to: %s", file);
            log.info("Targets file written: " + file);
        } catch (IOException e) {
            error("Could not write the targets file: %s", e.getMessage());
            log.error("Could not write the targets file", e);
        }
        startPlanning(targets, true);
    }

    /**
     * Plans the placement in the background (see {@link PlanJob}). {@code full}: print the whole result (/sb plan); otherwise only the
     * scaffold line (/sb materials).
     */
    private boolean startPlanning(TargetSet targets, boolean full) {
        if (mc.world == null || mc.player == null) return false;
        if (PlanJob.running()) {
            warning("A plan is already being made. Wait for it to finish, then try again.");
            return false;
        }
        SbConfig module = module();
        PlannerConfig config = module == null ? PlannerConfig.defaults() : module.plannerConfig();
        String name = targets.placements().isEmpty() ? "build" : targets.placements().get(0).name();
        String safe = name == null || name.isBlank() ? "build" : name.replaceAll("[^A-Za-z0-9._-]+", "_");
        PlanExporter.Result exported = PlanExporter.build(safe, targets, mc.world, mc.player.getBlockPos(), List.of(), Set.of(), List.of(), config.clearMode(), List.of());
        Path outDir;
        try {
            outDir = SmartBuilder.files().dataDir().resolve("plans");
        } catch (IOException e) {
            error("Could not create the plans folder: %s", e.getMessage());
            return false;
        }
        String key = PlanJob.key(targets);
        BuildLog log = SmartBuilder.buildLog();
        boolean started = PlanJob.start(key, exported.data(), config, outDir, r -> {
            if (full) showPlan(r);
            else showScaffold(r);
            List<String> lines = new ArrayList<>(List.of("plan file: " + r.summaryFile()));
            lines.addAll(PlanText.workLines(r.metrics()));
            log.section("Plan (" + r.plan().stats().placed() + " placed, " + r.plan().stats().manual() + " MANUAL, independent check "
                + (r.validation().ok() ? "OK" : "FAILED") + ")", lines);
        }, err -> {
            error("Planning failed: %s", err);
            log.warn("Planning failed: " + err);
        });
        if (started && full) {
            info("Planning %d blocks in the background (at most %d s). You can keep playing; the result appears here.",
                exported.data().targetCount(), config.maxMillis() / 1000);
        }
        return started;
    }

    private void showPlan(PlanJob.Result r) {
        Plan.Stats st = r.plan().stats();
        boolean ok = r.validation().ok();
        info("Plan ready (%.1f s): %d blocks placed, %d MANUAL, %d steps. Independent check: %s.", r.millis() / 1000.0, st.placed(), st.manual(),
            st.steps(), ok ? "OK" : "FAILED");
        if (!ok) warning("The independent check found %d problem(s) - please send the plan file below.", r.validation().errors().size());
        info("How much work it is for you:");
        for (String line : PlanText.workLines(r.metrics())) info("  %s", line);
        int shown = 0;
        for (Plan.PlanStep m : r.plan().manualSteps()) {
            if (shown++ >= MAX_CHAT_MANUAL_LINES) {
                warning("... and %d more MANUAL blocks (see the file).", r.plan().manualSteps().size() - MAX_CHAT_MANUAL_LINES);
                break;
            }
            warning("MANUAL %s %s: %s", m.pos(), m.reason(), m.note());
        }
        info("Full plan: %s", r.summaryFile());
        info("Every step: %s", r.stepsFile());
    }

    /** "Scaffold blocks: need 24 at the same time ..." for /sb materials. */
    private void showScaffold(PlanJob.Result r) {
        SbConfig config = module();
        var restocker = config == null ? null : new com.smartbuilder.execute.Restocker(mc, config.execSettings());
        showScaffold(scaffoldReport(r, Map.of(), MaterialStock.read(mc, restocker)).lines());
    }

    private void showScaffold(List<String> lines) {
        for (String line : lines) {
            if (line.startsWith("MISSING")) warning("%s", line);
            else info("%s", line);
        }
    }

    private record ScaffoldReport(List<String> lines, Map<Item, Integer> additional) {
    }

    /**
     * "Scaffold blocks: need 24 at the same time ..." plus WHICH kind is used and how fast it comes down (Part 1, 2026-10-02): the kind with the fewest
     * ticks per block with the tools in the inventory, among those there are enough of ({@link ScaffoldChoice}). {@code needed}: what the schematic itself
     * places (a kind the build uses up is not spare).
     */
    private ScaffoldReport scaffoldReport(PlanJob.Result r, Map<Item, Integer> needed, MaterialStock.Counts stock) {
        List<String> out = new ArrayList<>();
        if (r.largestClimb() == 0) {
            out.add("Scaffold blocks: none needed (the plan uses no temporary blocks).");
            return new ScaffoldReport(out, Map.of());
        }
        SbConfig module = module();
        List<net.minecraft.block.Block> kindsList = module == null ? List.of(net.minecraft.block.Blocks.DIRT, net.minecraft.block.Blocks.COBBLESTONE, net.minecraft.block.Blocks.NETHERRACK)
            : module.scaffoldBlocks.get();
        // loose items AND what the shulker boxes carried / containers hold: the build fetches scaffold blocks from them like any other material
        Map<Item, Integer> carried = stock.totals();
        Map<Item, Integer> spare = new java.util.HashMap<>();
        int have = 0;
        List<String> names = new ArrayList<>();
        for (net.minecraft.block.Block b : kindsList) {
            int c = carried.getOrDefault(b.asItem(), 0);
            have += c;
            spare.put(b.asItem(), c - needed.getOrDefault(b.asItem(), 0));
            names.add(b.getName().getString());
        }
        String kinds = names.isEmpty() ? "dirt / cobblestone / netherrack" : String.join(" / ", names);
        int reserve = module == null ? 0 : module.scaffoldReserve.get();
        int need = r.scaffoldNeeded(reserve);
        List<ScaffoldChoice.Option> options = mc.player == null ? List.of() : ScaffoldChoice.options(mc.player, mc.world, kindsList, spare);
        ScaffoldChoice.Option chosen = ScaffoldChoice.choose(options, need);
        out.add("Scaffold blocks (" + kinds + "): need " + need + " of one kind for the largest climb, including "
            + Math.max(1, reserve) + " reserve. You have " + have + " across all kinds" + (chosen != null ? ", ok" : ""));
        if (chosen != null) {
            out.add("Scaffold block used: " + chosen.block().getName().getString() + " - " + chosen.timeText() + " (vanilla: 5 ticks of break cooldown + 1 start + the progress)");
        }
        for (ScaffoldChoice.Option o : options) {
            if (chosen != null && o.block() == chosen.block()) continue;
            out.add("  other kind: " + o.block().getName().getString() + " - " + o.spare() + " spare, " + o.timeText());
        }
        if (chosen == null) {
            int bestSpare = spare.values().stream().mapToInt(Integer::intValue).max().orElse(0);
            if (bestSpare >= need) out.add("A suitable tool is needed for the scaffold you carry.");
            else out.add("MISSING " + (need - Math.max(0, bestSpare)) + " scaffold blocks of one kind (any of: " + kinds + ")");
        }
        return new ScaffoldReport(out, chosen == null ? Map.of() : Map.of(chosen.block().asItem(), need));
    }

    // ------------------------------------------------------------------------------------------------ /sb export

    /**
     * Stage 2 bridge: writes what the planner needs (schematic blocks with rules from real Minecraft data, plus the real blocks around
     * the build) to a JSON file. The planning itself then runs on the PC without the game: {@code gradlew planFile -Pfile=<path>}.
     */
    private void export() {
        BuildLog log = SmartBuilder.buildLog();
        log.beginSession("sb export", SmartBuilder.environmentLines());
        if (mc.world == null || mc.player == null) {
            error("You are not in a world.");
            return;
        }
        TargetSet targets;
        try {
            targets = readTargets(log);
        } catch (SchematicReadException e) {
            error("%s", e.getMessage());
            log.warn("sb export: " + e.getMessage());
            return;
        }
        if (targets.isEmpty()) {
            warning("The placement contains no blocks (only air?). Nothing exported.");
            return;
        }
        show(PlanReport.completenessWarnings(targets));

        String name = targets.placements().isEmpty() ? "build" : targets.placements().get(0).name();
        String safe = name == null || name.isBlank() ? "build" : name.replaceAll("[^A-Za-z0-9._-]+", "_");
        SbConfig exportModule = module();
        PlannerConfig.ClearMode exportClearMode = exportModule == null ? PlannerConfig.ClearMode.FULL : exportModule.plannerConfig().clearMode();
        PlanExporter.Result result = PlanExporter.build(safe, targets, mc.world, mc.player.getBlockPos(), List.of(), Set.of(), List.of(), exportClearMode, List.of());
        PlanInputFile.Data data = result.data();
        try {
            Path dir = SmartBuilder.files().dataDir().resolve("export");
            java.nio.file.Files.createDirectories(dir);
            Path file = dir.resolve(safe + ".json");
            java.nio.file.Files.writeString(file, PlanInputFile.write(data), java.nio.charset.StandardCharsets.UTF_8);
            info("Exported %d blocks (%d existing blocks around them, %d block kinds) to:", data.targetCount(), data.worldCount(), data.states().size());
            info("%s", file);
            log.info("Planner file written: " + file + " (" + data.targetCount() + " targets, " + data.worldCount() + " world cells)");
            if (result.skipped() > 0) {
                info("Left out %d block parts that the game creates together with another block:", result.skipped());
                result.skippedByReason().forEach((reason, count) -> info("  %d x %s", count, reason));
            }
            if (!result.unmodeledFacing().isEmpty()) {
                warning("Facing not modelled yet for: %s (the planner treats them as facing-free; Stage 3 handles them).", result.unmodeledFacing());
                log.warn("Facing not modelled: " + result.unmodeledFacing());
            }
            if (result.unloadedChunks() > 0) {
                warning("%d chunk(s) around the build are not loaded, so the terrain there is missing from the file. Walk around and export again.", result.unloadedChunks());
            }
            info("Now plan it on your PC (no game needed). In PowerShell, in the project folder:");
            info("  .\\gradlew.bat planFile \"-Pfile=%s\"", file);
        } catch (IOException e) {
            error("Could not write the planner file: %s", e.getMessage());
            log.error("Could not write the planner file", e);
        }
    }

    // ------------------------------------------------------------------------------------------------ /sb materials

    private void materials() {
        BuildLog log = SmartBuilder.buildLog();
        if (log.currentFile() == null) log.beginSession("sb materials", SmartBuilder.environmentLines());

        if (mc.player == null) {
            error("You are not in a world.");
            return;
        }
        TargetSet targets;
        try {
            targets = readTargets(log);
        } catch (SchematicReadException e) {
            error("%s", e.getMessage());
            log.warn("sb materials: " + e.getMessage());
            return;
        }

        MaterialReport report = MaterialReport.build(targets.blocks());
        // Stage 7: what the marked / nearby containers and the shulker boxes carried held when last looked into (the client cannot see inside a container)
        SbConfig moduleNow = module();
        com.smartbuilder.execute.Restocker restocker = moduleNow == null ? null : new com.smartbuilder.execute.Restocker(mc, moduleNow.execSettings());
        Set<net.minecraft.util.math.BlockPos> schematicCells = new java.util.HashSet<>();
        for (com.smartbuilder.schematic.TargetBlock tb : targets.blocks()) schematicCells.add(tb.pos());
        if (restocker != null) restocker.setSchematic(schematicCells, targets.min(), targets.max());
        // the ONE count (MaterialStock) the screen, the HUDs and the builder's start check read as well: loose items, shulker boxes carried, containers
        MaterialStock.Counts stock = MaterialStock.read(mc, restocker);
        PlanJob.Result planned = PlanJob.lastFor(PlanJob.key(targets));
        ScaffoldReport scaffold = planned == null ? new ScaffoldReport(List.of(), Map.of()) : scaffoldReport(planned, report.needed(), stock);
        List<Line> lines = report.compare(stock, scaffold.additional());

        List<String> summary = MaterialsText.summaryLines(report, lines, restocker == null ? 0 : restocker.unknownSources());
        show(summary);
        show(PlanReport.completenessWarnings(targets));

        int shown = 0;
        for (Line line : lines) {
            if (shown++ >= MAX_CHAT_MATERIAL_LINES) break;
            if (line.missing() > 0) warning("%s", MaterialsText.lineText(line));
            else info("%s", MaterialsText.lineText(line));
        }
        if (lines.size() > MAX_CHAT_MATERIAL_LINES) {
            info("... and %d more item kinds (see the file below).", lines.size() - MAX_CHAT_MATERIAL_LINES);
        }
        if (restocker != null) {
            List<String> sources = restocker.describeSources();
            if (sources.isEmpty()) info("Containers: none used (mark one with /sb source add, turn on use-nearby-containers, or carry a shulker box).");
            else {
                info("Containers the build takes from:");
                for (String s : sources) info("  %s", s);
            }
        }

        int manualShown = 0;
        for (ManualEntry entry : report.manualEntries()) {
            if (manualShown++ >= MAX_CHAT_MANUAL_LINES) break;
            warning("Needs manual: %s", MaterialsText.manualText(entry));
        }
        for (ManualEntry entry : report.laterStageEntries()) info("Later stage: %s", MaterialsText.manualText(entry));

        // the scaffold blocks the plan needs (from the last plan of this placement, or planned now in the background)
        if (planned != null) showScaffold(scaffold.lines());
        else if (PlanJob.running()) info("Scaffold blocks: a plan is being made right now; run /sb materials again when it is done.");
        else if (startPlanning(targets, false)) info("Scaffold blocks: planning the build to count them (appears here in a moment)...");

        List<String> logLines = new java.util.ArrayList<>(summary);
        logLines.addAll(scaffold.lines());
        for (Line line : lines) logLines.add(MaterialsText.lineText(line));
        for (ManualEntry entry : report.manualEntries()) logLines.add("Needs manual: " + MaterialsText.manualText(entry));
        for (ManualEntry entry : report.laterStageEntries()) logLines.add("Later stage: " + MaterialsText.manualText(entry));
        log.section("Materials", logLines);

        try {
            Path file = MaterialsText.writeMaterialsFile(SmartBuilder.files().dataDir(), report, lines, scaffold.lines());
            info("Wrote the full material list to: %s", file);
            log.info("Materials file written: " + file);
        } catch (IOException e) {
            error("Could not write the materials file: %s", e.getMessage());
            log.error("Could not write the materials file", e);
        }
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static SbConfig module() {
        return SbConfig.get();
    }

    static PlacementChoice choice() {
        SbConfig module = module();
        return module == null ? PlacementChoice.SELECTED_OR_ALL : module.placementChoice();
    }

    /**
     * The placement with the player's filters applied (/sb ignore / /sb replace). The active filters and how many blocks each one touches
     * are printed first, so a plan or a material list is never a surprise.
     */
    private TargetSet readTargets(BuildLog log) throws SchematicReadException {
        FilteredTargets.Result r = FilteredTargets.read(choice());
        FilterCommands.printActive(this, r.lines(), r.schematic());
        if (log != null && !r.lines().isEmpty()) log.section("Filters active for \"" + r.schematic() + "\"", r.lines());
        return r.targets();
    }

    /** Prints lines to chat; lines that start with WARNING (or are their "Fix:" follow-up) are shown as warnings. */
    private void show(List<String> lines) {
        for (String line : lines) {
            if (line.startsWith("WARNING") || line.startsWith("  Fix") || line.startsWith("MISSING") || line.startsWith("NEEDS MANUAL")) {
                warning("%s", line);
            } else {
                info("%s", line);
            }
        }
    }
}
