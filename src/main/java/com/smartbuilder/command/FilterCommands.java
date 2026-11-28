package com.smartbuilder.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.smartbuilder.filter.FilterApplier;
import com.smartbuilder.filter.FilterRules;
import com.smartbuilder.filter.FilteredTargets;
import com.smartbuilder.filter.ReplaceSafety;
import com.smartbuilder.schematic.LitematicaReader;
import com.smartbuilder.schematic.SchematicReadException;
import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import com.smartbuilder.report.PlanReport;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.block.Block;
import net.minecraft.client.MinecraftClient;
import net.minecraft.command.CommandSource;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.util.List;

/**
 * {@code /sb ignore ...} and {@code /sb replace ...}: the player's own filters on what gets built.
 *
 * <pre>
 * /sb ignore add &lt;block&gt; [global]     never build this block type (nothing placed, broken, counted or drawn)
 * /sb ignore remove &lt;block&gt;           stop ignoring it (here and in the global list)
 * /sb ignore here                     ignore the one schematic block you are looking at (its exact position)
 * /sb ignore list | clear [global]
 * /sb replace &lt;from&gt; &lt;to&gt;             show what replacing would change and warn about redstone / physics effects
 * /sb replace &lt;from&gt; &lt;to&gt; confirm [global]   apply it (only after that does the rule exist)
 * /sb replace remove &lt;from&gt; | list | clear [global]
 * </pre>
 * The rules are saved per schematic in {@code smartbuilder/filters/<schematic>.json}; {@code global} puts a rule in the module's
 * settings instead, where it applies to every schematic. Block ids complete with the Tab key.
 *
 * <p>Minecraft / Litematica classes used: {@code BlockIdArgument} (the game's identifier syntax) with
 * {@code CommandSource.suggestIdentifiers(Registries.BLOCK.getIds(), builder)} for the completion, and Litematica's
 * {@code fi.dy.masa.litematica.util.RayTraceUtils.traceToSchematicWorld(entity, range, respectRenderRange, targetFluids)} (LTS/1.21
 * 0.19.61) for "the schematic block you are looking at".
 */
final class FilterCommands {
    private static final double LOOK_RANGE = 64;

    private final CommandOut out;

    private FilterCommands(SmartBuilderCommand owner) {
        this.out = owner;
    }

    static void attach(LiteralArgumentBuilder<FabricClientCommandSource> root, SmartBuilderCommand owner) {
        new FilterCommands(owner).build(root);
    }

    // ------------------------------------------------------------------------------------------------ the command tree

    private static RequiredArgumentBuilder<FabricClientCommandSource, Identifier> blockArg(String name) {
        RequiredArgumentBuilder<FabricClientCommandSource, Identifier> a = RequiredArgumentBuilder.argument(name, BlockIdArgument.block());
        a.suggests((context, builder) -> CommandSource.suggestIdentifiers(Registries.BLOCK.getIds(), builder));
        return a;
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> lit(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private static final int OK = com.mojang.brigadier.Command.SINGLE_SUCCESS;

    private void build(LiteralArgumentBuilder<FabricClientCommandSource> root) {
        // ---- ignore
        LiteralArgumentBuilder<FabricClientCommandSource> ignore = lit("ignore");
        ignore.executes(c -> {
            ignoreHelp();
            return OK;
        });
        ignore.then(lit("add").then(blockArg("block")
            .executes(c -> {
                addIgnore(id(c, "block"), false);
                return OK;
            })
            .then(lit("global").executes(c -> {
                addIgnore(id(c, "block"), true);
                return OK;
            }))));
        ignore.then(lit("remove").then(blockArg("block").executes(c -> {
            removeIgnore(id(c, "block"));
            return OK;
        })));
        ignore.then(lit("here").executes(c -> {
            ignoreHere();
            return OK;
        }));
        ignore.then(lit("list").executes(c -> {
            list(true, false);
            return OK;
        }));
        ignore.then(lit("clear").executes(c -> {
            clearIgnores(false);
            return OK;
        }).then(lit("global").executes(c -> {
            clearIgnores(true);
            return OK;
        })));
        root.then(ignore);

        // ---- replace
        LiteralArgumentBuilder<FabricClientCommandSource> replace = lit("replace");
        replace.executes(c -> {
            replaceHelp();
            return OK;
        });
        replace.then(lit("remove").then(blockArg("from").executes(c -> {
            removeReplace(id(c, "from"));
            return OK;
        })));
        replace.then(lit("list").executes(c -> {
            list(false, true);
            return OK;
        }));
        replace.then(lit("clear").executes(c -> {
            clearReplacements(false);
            return OK;
        }).then(lit("global").executes(c -> {
            clearReplacements(true);
            return OK;
        })));
        replace.then(blockArg("from").then(blockArg("to")
            .executes(c -> {
                previewReplace(id(c, "from"), id(c, "to"));
                return OK;
            })
            .then(lit("confirm").executes(c -> {
                confirmReplace(id(c, "from"), id(c, "to"), false);
                return OK;
            }).then(lit("global").executes(c -> {
                confirmReplace(id(c, "from"), id(c, "to"), true);
                return OK;
            })))));
        root.then(replace);
    }

    private static String id(CommandContext<FabricClientCommandSource> c, String arg) {
        return c.getArgument(arg, Identifier.class).toString(); // (IdentifierArgumentType.getIdentifier is typed for server commands, ours are client commands)
    }

    private void ignoreHelp() {
        out.info("/sb ignore add <block> [global] - never build this block type (nothing placed, broken, counted or drawn)");
        out.info("/sb ignore here - ignore the one schematic block you are looking at");
        out.info("/sb ignore remove <block> | list | clear [global]");
        out.info("Blocks survival cannot make (light, barrier, command blocks, bedrock, spawners ...) are ignored by themselves: /sb ignore list shows them (setting ignore-illegal-blocks).");
    }

    private void replaceHelp() {
        out.info("/sb replace <from> <to> - shows what would change and warns about redstone / physics effects");
        out.info("/sb replace <from> <to> confirm [global] - applies it");
        out.info("/sb replace remove <from> | list | clear [global]");
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private static Block blockOrNull(String id) {
        return FilterApplier.block(id);
    }

    /** What Litematica has now, or null after telling the player why not. */
    private TargetSet raw() {
        try {
            return LitematicaReader.read(SmartBuilderCommand.choice());
        } catch (SchematicReadException e) {
            out.error("%s", e.getMessage());
            out.info("(Rules belong to a schematic: load and place it in Litematica first, or add \"global\" to make the rule apply to every schematic.)");
            return null;
        }
    }

    private static int count(TargetSet set, String blockId) {
        int n = 0;
        for (TargetBlock tb : set.blocks()) if (Registries.BLOCK.getId(tb.state().getBlock()).toString().equals(blockId)) n++;
        return n;
    }

    private boolean save(String schematic, FilterRules rules) {
        try {
            FilteredTargets.saveSchematic(schematic, rules);
            return true;
        } catch (IOException e) {
            out.error("Could not save the filters file: %s", e.getMessage());
            return false;
        }
    }

    private void showActive(TargetSet raw) {
        FilteredTargets.Result r = FilteredTargets.filter(raw);
        if (r.lines().isEmpty()) {
            out.info("No filters are active for \"%s\".", r.schematic());
            return;
        }
        out.info("Active filters for \"%s\":", r.schematic());
        for (String l : r.lines()) out.info("  %s", l);
    }

    // ------------------------------------------------------------------------------------------------ ignore

    private void addIgnore(String id, boolean global) {
        if (blockOrNull(id) == null) {
            out.error("There is no block called %s.", id);
            return;
        }
        if (global) {
            FilterRules g = FilteredTargets.globalRules();
            boolean added = g.addIgnoredBlock(id);
            FilteredTargets.saveGlobal(g);
            out.info(added ? "Ignoring %s in every schematic (module setting ignore-blocks)." : "%s was already ignored in every schematic.", id);
            TargetSet raw = rawQuiet();
            if (raw != null) out.info("It is %d block(s) of the current schematic.", count(raw, id));
            return;
        }
        TargetSet raw = raw();
        if (raw == null) return;
        String name = FilteredTargets.schematicName(raw);
        try {
            FilterRules mine = FilteredTargets.loadSchematic(name);
            boolean added = mine.addIgnoredBlock(id);
            if (!save(name, mine)) return;
            out.info(added ? "Ignoring %s in \"%s\": %d block(s) will not be built, broken, counted or drawn." : "%s was already ignored in \"%s\" (%d block(s)).",
                id, name, count(raw, id));
        } catch (IOException e) {
            out.error("%s", e.getMessage());
        }
    }

    private TargetSet rawQuiet() {
        try {
            return LitematicaReader.read(SmartBuilderCommand.choice());
        } catch (SchematicReadException e) {
            return null;
        }
    }

    private void removeIgnore(String id) {
        boolean removed = false;
        TargetSet raw = rawQuiet();
        if (raw != null) {
            String name = FilteredTargets.schematicName(raw);
            try {
                FilterRules mine = FilteredTargets.loadSchematic(name);
                if (mine.removeIgnoredBlock(id)) {
                    removed = save(name, mine);
                    out.info("%s is no longer ignored in \"%s\".", id, name);
                }
            } catch (IOException e) {
                out.error("%s", e.getMessage());
            }
        }
        FilterRules g = FilteredTargets.globalRules();
        if (g.removeIgnoredBlock(id)) {
            FilteredTargets.saveGlobal(g);
            out.info("%s is no longer ignored in the global list.", id);
            removed = true;
        }
        if (!removed) out.warning("%s was not ignored.", id);
    }

    /** {@code /sb ignore here}: the exact schematic block under the crosshair. */
    private void ignoreHere() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) {
            out.error("You are not in a world.");
            return;
        }
        TargetSet raw = raw();
        if (raw == null) return;
        BlockHitResult hit = fi.dy.masa.litematica.util.RayTraceUtils.traceToSchematicWorld(mc.player, LOOK_RANGE, true, false);
        if (hit == null) {
            out.error("You are not looking at a block of the schematic. Look at one of the blocks Litematica draws (within %d blocks) and try again.", (int) LOOK_RANGE);
            return;
        }
        BlockPos pos = hit.getBlockPos();
        TargetBlock found = null;
        for (TargetBlock tb : raw.blocks()) {
            if (tb.pos().equals(pos)) {
                found = tb;
                break;
            }
        }
        if (found == null) {
            out.error("There is no block of the schematic at %s.", pos.toShortString());
            return;
        }
        BlockPos origin = FilteredTargets.origin(raw);
        String name = FilteredTargets.schematicName(raw);
        int dx = pos.getX() - origin.getX(), dy = pos.getY() - origin.getY(), dz = pos.getZ() - origin.getZ();
        try {
            FilterRules mine = FilteredTargets.loadSchematic(name);
            boolean added = mine.addIgnoredCell(dx, dy, dz);
            if (!save(name, mine)) return;
            out.info(added ? "Ignoring the %s at %s (%d,%d,%d from the placement's origin) in \"%s\"." : "That position (%s, %s, %d,%d,%d) was already ignored in \"%s\".",
                PlanReport.stateText(found.state()), pos.toShortString(), dx, dy, dz, name);
        } catch (IOException e) {
            out.error("%s", e.getMessage());
        }
    }

    private void clearIgnores(boolean global) {
        if (global) {
            FilterRules g = FilteredTargets.globalRules();
            g.clearIgnores();
            FilteredTargets.saveGlobal(g);
            out.info("The global ignore list is empty now.");
        }
        TargetSet raw = rawQuiet();
        if (raw == null) return;
        String name = FilteredTargets.schematicName(raw);
        try {
            FilterRules mine = FilteredTargets.loadSchematic(name);
            mine.clearIgnores();
            if (save(name, mine)) out.info("\"%s\" ignores nothing now.", name);
        } catch (IOException e) {
            out.error("%s", e.getMessage());
        }
    }

    // ------------------------------------------------------------------------------------------------ replace

    /** Looks up both blocks; prints the error and returns null when one is unknown or they are the same. */
    private Block[] pair(String from, String to) {
        Block a = blockOrNull(from), b = blockOrNull(to);
        if (a == null) {
            out.error("There is no block called %s.", from);
            return null;
        }
        if (b == null) {
            out.error("There is no block called %s.", to);
            return null;
        }
        if (a == b) {
            out.error("%s and %s are the same block.", from, to);
            return null;
        }
        return new Block[]{a, b};
    }

    private void previewReplace(String from, String to) {
        Block[] p = pair(from, to);
        if (p == null) return;
        TargetSet raw = raw();
        if (raw == null) return;
        ReplaceSafety.Report r = ReplaceSafety.check(p[0], p[1], raw);
        out.info("Replacing %s with %s would change %d block(s) of \"%s\". The new blocks keep every property both have (facing, half, axis, type, waterlogged...).",
            from, to, r.affected(), FilteredTargets.schematicName(raw));
        if (r.warnings().isEmpty()) out.info("No redstone or physics differences found.");
        else for (String w : r.warnings()) out.warning("%s", w);
        out.info("Nothing is changed yet. To apply it: /sb replace %s %s confirm   (add \"global\" for every schematic)", from, to);
    }

    private void confirmReplace(String from, String to, boolean global) {
        Block[] p = pair(from, to);
        if (p == null) return;
        TargetSet raw = raw();
        if (raw == null) return;
        ReplaceSafety.Report r = ReplaceSafety.check(p[0], p[1], raw);
        for (String w : r.warnings()) out.warning("Confirmed with this warning: %s", w);
        if (global) {
            FilterRules g = FilteredTargets.globalRules();
            g.putReplacement(from, to);
            FilteredTargets.saveGlobal(g);
            out.info("Every %s becomes %s in every schematic (module setting replace-rules); %d block(s) in the current one.", from, to, r.affected());
            return;
        }
        String name = FilteredTargets.schematicName(raw);
        try {
            FilterRules mine = FilteredTargets.loadSchematic(name);
            String old = mine.putReplacement(from, to);
            if (!save(name, mine)) return;
            out.info("Every %s becomes %s in \"%s\": %d block(s)%s.", from, to, name, r.affected(), old == null ? "" : " (it was " + old + ")");
        } catch (IOException e) {
            out.error("%s", e.getMessage());
        }
    }

    private void removeReplace(String from) {
        boolean removed = false;
        TargetSet raw = rawQuiet();
        if (raw != null) {
            String name = FilteredTargets.schematicName(raw);
            try {
                FilterRules mine = FilteredTargets.loadSchematic(name);
                if (mine.removeReplacement(from)) {
                    removed = save(name, mine);
                    out.info("%s is no longer replaced in \"%s\".", from, name);
                }
            } catch (IOException e) {
                out.error("%s", e.getMessage());
            }
        }
        FilterRules g = FilteredTargets.globalRules();
        if (g.removeReplacement(from)) {
            FilteredTargets.saveGlobal(g);
            out.info("%s is no longer replaced in the global list.", from);
            removed = true;
        }
        if (!removed) out.warning("%s was not being replaced.", from);
    }

    private void clearReplacements(boolean global) {
        if (global) {
            FilterRules g = FilteredTargets.globalRules();
            g.clearReplacements();
            FilteredTargets.saveGlobal(g);
            out.info("The global replace list is empty now.");
        }
        TargetSet raw = rawQuiet();
        if (raw == null) return;
        String name = FilteredTargets.schematicName(raw);
        try {
            FilterRules mine = FilteredTargets.loadSchematic(name);
            mine.clearReplacements();
            if (save(name, mine)) out.info("\"%s\" replaces nothing now.", name);
        } catch (IOException e) {
            out.error("%s", e.getMessage());
        }
    }

    // ------------------------------------------------------------------------------------------------ list

    private void list(boolean ignores, boolean replaces) {
        TargetSet raw = rawQuiet();
        FilterRules global = FilteredTargets.globalRules();
        FilterRules mine = new FilterRules();
        String name = "(no schematic loaded)";
        if (raw != null) {
            name = FilteredTargets.schematicName(raw);
            try {
                mine = FilteredTargets.loadSchematic(name);
            } catch (IOException e) {
                out.error("%s", e.getMessage());
            }
        }
        boolean any = false;
        if (ignores) {
            for (String id : mine.ignoredBlocks()) {
                out.info("ignore %s  [\"%s\"]%s", id, name, raw == null ? "" : ": " + count(raw, id) + " block(s)");
                any = true;
            }
            for (String c : mine.ignoredCells()) {
                out.info("ignore position %s  [\"%s\"]", c, name);
                any = true;
            }
            for (String id : global.ignoredBlocks()) {
                out.info("ignore %s  [all schematics]%s", id, raw == null ? "" : ": " + count(raw, id) + " block(s)");
                any = true;
            }
            // the built-in list of blocks survival cannot make (Stage 5): what it removes from THIS schematic, with the reason for each
            boolean illegalOn = FilteredTargets.ignoreIllegal();
            if (raw != null && illegalOn) {
                java.util.Map<String, Integer> illegal = FilterApplier.apply(raw, new FilterRules(), FilteredTargets.origin(raw), java.util.Map.of(), true).illegal();
                if (!illegal.isEmpty()) {
                    out.info("%s", FilterApplier.illegalLine(illegal));
                    for (java.util.Map.Entry<String, Integer> e : illegal.entrySet()) {
                        out.info("  %s x%d: %s", e.getKey(), e.getValue(), com.smartbuilder.filter.IllegalBlocks.reason(e.getKey()));
                    }
                    any = true;
                }
            }
            out.info("The built-in list of survival-illegal blocks (%d block types, reasons in FILTERS.md) is %s (module setting ignore-illegal-blocks).",
                com.smartbuilder.filter.IllegalBlocks.ids().size(), illegalOn ? "ON" : "OFF");
            if (!any) out.info("Nothing is ignored.");
        }
        if (replaces) {
            for (var e : mine.replacements().entrySet()) {
                out.info("replace %s -> %s  [\"%s\"]%s", e.getKey(), e.getValue(), name, raw == null ? "" : ": " + count(raw, e.getKey()) + " block(s)");
                any = true;
            }
            for (var e : global.replacements().entrySet()) {
                out.info("replace %s -> %s  [all schematics]%s", e.getKey(), e.getValue(), raw == null ? "" : ": " + count(raw, e.getKey()) + " block(s)");
                any = true;
            }
            if (!any) out.info("Nothing is replaced.");
        }
    }

    /** Used by the plan / materials / export / start commands: the same lines, one place. */
    static void printActive(CommandOut out, List<String> lines, String schematic) {
        if (lines.isEmpty()) return;
        out.info("Filters active for \"%s\":", schematic);
        for (String l : lines) out.info("  %s", l);
    }
}
