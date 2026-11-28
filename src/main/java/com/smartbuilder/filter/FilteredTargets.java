package com.smartbuilder.filter;

import com.smartbuilder.SmartBuilder;
import com.smartbuilder.config.SbConfig;
import com.smartbuilder.schematic.LitematicaReader;
import com.smartbuilder.schematic.PlacementChoice;
import com.smartbuilder.schematic.PlacementInfo;
import com.smartbuilder.schematic.SchematicReadException;
import com.smartbuilder.schematic.TargetSet;
import net.minecraft.block.Block;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The one way the rest of the mod reads the schematic: Litematica's blocks with the player's filters already applied
 * ({@code /sb plan / materials / export / start}, the debug render). Two places hold rules:
 * <ul>
 * <li>THIS schematic: {@code smartbuilder/filters/<schematic>.json} (what {@code /sb ignore} / {@code /sb replace} write);</li>
 * <li>ALL schematics: the two settings "ignore-blocks" and "replace-rules" (a command can make a rule global).</li>
 * </ul>
 * Both are merged (this schematic wins where they disagree) and applied by {@link FilterApplier}.
 */
public final class FilteredTargets {
    private FilteredTargets() {
    }

    private static final java.util.concurrent.atomic.AtomicLong VERSION = new java.util.concurrent.atomic.AtomicLong();

    /** Changes every time a rule is saved: the debug render re-reads the schematic when it does. */
    public static long version() {
        return VERSION.get();
    }

    /** Something a rule depends on changed (a module setting): the render re-reads the schematic. */
    public static void changed() {
        VERSION.incrementAndGet();
    }

    /**
     * @param targets   what to plan, build, count and draw
     * @param lines     the active rules and how many blocks each touches (empty when nothing is active)
     * @param schematic the schematic's name (the key of its filters file)
     * @param raw       what Litematica has, unfiltered
     * @param illegal   what the built-in survival-illegal list removed, by block id (see {@link IllegalBlocks})
     */
    public record Result(TargetSet targets, List<String> lines, String schematic, TargetSet raw, int ignored, int replaced, Map<String, Integer> illegal) {
    }

    public static Result read(PlacementChoice choice) throws SchematicReadException {
        return filter(LitematicaReader.read(choice));
    }

    public static Result filter(TargetSet raw) {
        String name = schematicName(raw);
        List<String> lines = new ArrayList<>();
        FilterRules mine = new FilterRules();
        try {
            mine = FilterStore.load(filtersDir(), name);
        } catch (IOException e) {
            lines.add("WARNING: " + e.getMessage());
        }
        FilterRules global = globalRules();
        FilterRules all = mine.mergedWith(global);
        Map<String, String> source = new LinkedHashMap<>();
        for (String id : global.ignoredBlocks()) source.put("ignore:" + id, "all schematics");
        for (String id : global.replacements().keySet()) source.put("replace:" + id, "all schematics");
        for (String id : mine.ignoredBlocks()) source.put("ignore:" + id, "this schematic");
        for (String id : mine.replacements().keySet()) source.put("replace:" + id, "this schematic");
        for (String c : mine.ignoredCells()) source.put("cell:" + c, "this schematic");
        FilterApplier.Applied a = FilterApplier.apply(raw, all, origin(raw), source, ignoreIllegal());
        lines.addAll(a.lines());
        return new Result(a.targets(), lines, name, raw, a.ignored(), a.replaced(), a.illegal());
    }

    /**
     * The setting "ignore-illegal-blocks" (Stage 5, default ON): the blocks survival cannot make are left out like {@code /sb ignore}.
     * Without a config (a unit test) it is on too: it is the safe default.
     */
    public static boolean ignoreIllegal() {
        SbConfig m = module();
        return m == null || m.ignoreIllegalBlocks.get();
    }

    /** The name filters are saved under: the schematic's file name without its extension, else the placement's name. */
    public static String schematicName(TargetSet set) {
        PlacementInfo p = placement(set);
        if (p == null) return "schematic";
        String file = p.fileName();
        if (file != null && !file.isBlank()) {
            int dot = file.lastIndexOf('.');
            return dot > 0 ? file.substring(0, dot) : file;
        }
        return p.name();
    }

    /** The placement the rules are relative to: the selected one, else the first. */
    public static PlacementInfo placement(TargetSet set) {
        for (PlacementInfo p : set.placements()) if (p.selected()) return p;
        return set.placements().isEmpty() ? null : set.placements().get(0);
    }

    public static BlockPos origin(TargetSet set) {
        PlacementInfo p = placement(set);
        return p == null ? null : p.origin();
    }

    // ------------------------------------------------------------------------------------------------ the two places rules live

    public static Path filtersDir() throws IOException {
        return SmartBuilder.files().dataDir().resolve("filters");
    }

    public static FilterRules loadSchematic(String name) throws IOException {
        return FilterStore.load(filtersDir(), name);
    }

    public static void saveSchematic(String name, FilterRules rules) throws IOException {
        FilterStore.save(filtersDir(), name, rules);
        VERSION.incrementAndGet();
    }

    /** The rules of the module's two settings (empty when the module is not there, e.g. in a unit test). */
    public static FilterRules globalRules() {
        FilterRules r = new FilterRules();
        SbConfig m = module();
        if (m == null) return r;
        for (Block b : m.ignoreBlocks.get()) r.addIgnoredBlock(Registries.BLOCK.getId(b).toString());
        for (String text : m.replaceRules.get()) {
            String[] p = FilterRules.parseRuleText(text);
            if (p != null) r.putReplacement(p[0], p[1]);
        }
        return r;
    }

    /** Writes the global rules back into the settings (and saves the config file, so they survive a restart). */
    public static void saveGlobal(FilterRules rules) {
        SbConfig m = module();
        if (m == null) return;
        List<Block> blocks = new ArrayList<>();
        for (String id : rules.ignoredBlocks()) {
            Block b = FilterApplier.block(id);
            if (b != null) blocks.add(b);
        }
        m.ignoreBlocks.set(blocks);
        List<String> texts = new ArrayList<>();
        for (Map.Entry<String, String> e : rules.replacements().entrySet()) texts.add(FilterRules.ruleText(e.getKey(), e.getValue()));
        m.replaceRules.set(texts);
        m.saveNow();
        VERSION.incrementAndGet();
    }

    private static SbConfig module() {
        try {
            return SbConfig.get();
        } catch (Throwable t) { // no game around (a unit test): no config, no global rules
            return null;
        }
    }
}
