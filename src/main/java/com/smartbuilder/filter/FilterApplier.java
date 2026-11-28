package com.smartbuilder.filter;

import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Properties;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Applies the player's filters to what was read from Litematica, BEFORE anything else looks at it: the planner, the material list, the
 * debug render, the verification and the final "exact" check all get the filtered {@link TargetSet}.
 *
 * <ul>
 * <li><b>Ignore</b> (a block type, or one cell): the block is simply not a target. Nothing is placed there, nothing is broken there,
 *     it is not in the materials or the progress, and it is not drawn. The planner therefore never counts it as support, a click face
 *     or a floor - it only sees what the REAL world has in that cell. (A block that must be attached to an ignored block becomes a
 *     "needs manual" block with the reason, unless the real world already has something suitable there.)</li>
 * <li><b>Replace</b> (block A by block B): the target state becomes {@link PropertyMapper#map}; everything downstream (rules,
 *     materials, verification) uses the new state.</li>
 * <li><b>Survival-illegal</b> (Stage 5, {@link IllegalBlocks}, switched by the "ignore-illegal-blocks" setting, ON by default): the
 *     blocks survival cannot make are ignored exactly like {@code /sb ignore add}, and reported separately.</li>
 * </ul>
 * An ignored block is never replaced (ignore wins). Replacements are not chained (A to B and B to C turn an A into a B).
 */
public final class FilterApplier {
    private FilterApplier() {
    }

    /**
     * @param targets  the filtered schematic
     * @param lines    what is active and how many blocks each rule touches, one line each (empty when there are no rules)
     * @param ignored  blocks removed from the targets (by the player's rules AND by the survival-illegal list)
     * @param replaced blocks whose state was changed
     * @param illegal  the blocks the survival-illegal list removed, by block id (in the order found)
     */
    public record Applied(TargetSet targets, List<String> lines, int ignored, int replaced, Map<String, Integer> illegal) {
        public Applied(TargetSet targets, List<String> lines, int ignored, int replaced) {
            this(targets, lines, ignored, replaced, Map.of());
        }

        public int illegalCount() {
            int n = 0;
            for (int v : illegal.values()) n += v;
            return n;
        }
    }

    /** Without the survival-illegal list (the player's own rules only). */
    public static Applied apply(TargetSet set, FilterRules rules, BlockPos origin, Map<String, String> source) {
        return apply(set, rules, origin, source, false);
    }

    /**
     * @param origin        the placement's origin: the cells of {@code rules.ignoredCells()} are relative to it
     * @param source        where each rule comes from, for the lines ("this schematic" / "all schematics"); only text
     * @param ignoreIllegal also ignore the blocks of {@link IllegalBlocks}
     */
    public static Applied apply(TargetSet set, FilterRules rules, BlockPos origin, Map<String, String> source, boolean ignoreIllegal) {
        if (rules.isEmpty() && !ignoreIllegal) return new Applied(set, List.of(), 0, 0);
        Map<String, Integer> ignoredByBlock = new LinkedHashMap<>();
        Map<String, Integer> replacedByBlock = new LinkedHashMap<>();
        Map<String, Integer> illegalByBlock = new LinkedHashMap<>();
        Map<String, String> cellText = new LinkedHashMap<>();
        Set<BlockPos> ignoredCells = new HashSet<>(set.ignoredCells());
        Set<BlockPos> illegalCells = new HashSet<>(set.illegalCells());
        Map<BlockPos, BlockState> at = null;
        if (ignoreIllegal) { // the base of a piston head is looked up here
            at = new java.util.HashMap<>();
            for (TargetBlock tb : set.blocks()) if (tb.state().isOf(Blocks.PISTON_HEAD)) at.put(tb.pos(), tb.state());
            if (!at.isEmpty()) for (TargetBlock tb : set.blocks()) if (tb.state().getBlock() instanceof net.minecraft.block.PistonBlock) at.put(tb.pos(), tb.state());
        }
        List<TargetBlock> out = new ArrayList<>(set.blocks().size());
        int ignored = 0, replaced = 0, outsideSelection = 0;
        for (TargetBlock tb : set.blocks()) {
            Block block = tb.state().getBlock();
            String id = Registries.BLOCK.getId(block).toString();
            if (rules.ignoresBlock(id)) {
                ignored++;
                ignoredByBlock.merge(id, 1, Integer::sum);
                ignoredCells.add(tb.pos());
                continue;
            }
            if (origin != null) {
                String cell = FilterRules.cellKey(tb.pos().getX() - origin.getX(), tb.pos().getY() - origin.getY(), tb.pos().getZ() - origin.getZ());
                boolean outside = rules.outside(tb.pos().getX() - origin.getX(), tb.pos().getY() - origin.getY(), tb.pos().getZ() - origin.getZ());
                if (rules.ignoredCells().contains(cell) || outside) {
                    ignored++;
                    if(outside) outsideSelection++;
                    if(rules.ignoredCells().contains(cell)) cellText.put(cell, tb.pos().toShortString() + " " + id);
                    ignoredCells.add(tb.pos());
                    continue;
                }
            }
            String to = rules.replacementFor(id);
            if (to != null) {
                Block target = block(to);
                if (target != null && target != block) {
                    BlockState state = PropertyMapper.map(tb.state(), target);
                    replaced++;
                    replacedByBlock.merge(id, 1, Integer::sum);
                    tb = new TargetBlock(tb.pos(), state);
                    block = state.getBlock();
                    id = Registries.BLOCK.getId(block).toString();
                }
            }
            if (ignoreIllegal && IllegalBlocks.isIllegal(id) && !isRealPistonHead(tb, at)) {
                ignored++;
                illegalByBlock.merge(id, 1, Integer::sum);
                ignoredCells.add(tb.pos());
                illegalCells.add(tb.pos());
                continue;
            }
            out.add(tb);
        }
        // Selection and categories are ordinary ignore rules: every downstream consumer agrees.
        // the box of what is left
        BlockPos lo = null, hi = null;
        for (TargetBlock tb : out) {
            BlockPos p = tb.pos();
            lo = lo == null ? p : new BlockPos(Math.min(lo.getX(), p.getX()), Math.min(lo.getY(), p.getY()), Math.min(lo.getZ(), p.getZ()));
            hi = hi == null ? p : new BlockPos(Math.max(hi.getX(), p.getX()), Math.max(hi.getY(), p.getY()), Math.max(hi.getZ(), p.getZ()));
        }
        TargetSet filtered = new TargetSet(out, lo, hi, set.placements(), set.touchedChunks(), set.unloadedChunks(), set.loadEntireSchematics(), set.litematicaBusy(),
            set.boxes(), ignoredCells, illegalCells);

        List<String> lines = new ArrayList<>();
        if(rules.selection()!=null) lines.add("build only selected box: "+java.util.Arrays.toString(rules.selection())+"; "+outsideSelection+" cells outside are ignored");
        for(String category:rules.categories()) {
            int count=ignoredByBlock.entrySet().stream().filter(e->TweakFamilies.matches(category,e.getKey())).mapToInt(Map.Entry::getValue).sum();
            lines.add("ignore category "+category+": "+count+" blocks not built");
        }
        for (String id : rules.ignoredBlocks()) {
            int n = ignoredByBlock.getOrDefault(id, 0);
            lines.add("ignore " + id + ": " + n + " block(s) of the schematic are not built" + suffix(source, "ignore:" + id));
        }
        for (Map.Entry<String, String> e : cellText.entrySet()) {
            lines.add("ignore position " + e.getKey() + " (" + e.getValue() + "): not built" + suffix(source, "cell:" + e.getKey()));
        }
        for (String cell : rules.ignoredCells()) {
            if (!cellText.containsKey(cell)) lines.add("ignore position " + cell + ": no block of the schematic is there" + suffix(source, "cell:" + cell));
        }
        for (Map.Entry<String, String> e : rules.replacements().entrySet()) {
            int n = replacedByBlock.getOrDefault(e.getKey(), 0);
            boolean shadowed = rules.ignoresBlock(e.getKey());
            lines.add("replace " + e.getKey() + " -> " + e.getValue() + ": " + n + " block(s) changed"
                + (shadowed ? " (none: " + e.getKey() + " is ignored, and ignoring wins)" : "") + suffix(source, "replace:" + e.getKey()));
        }
        if (!illegalByBlock.isEmpty()) lines.add(illegalLine(illegalByBlock));
        return new Applied(filtered, lines, ignored, replaced, illegalByBlock);
    }

    /** "ignored: illegal in survival (3): barrier x2, light x1" - the one line every report shows (see FILTERS.md). */
    public static String illegalLine(Map<String, Integer> byBlock) {
        int total = 0;
        StringBuilder names = new StringBuilder();
        for (Map.Entry<String, Integer> e : byBlock.entrySet()) {
            total += e.getValue();
            if (names.length() > 0) names.append(", ");
            names.append(e.getKey().startsWith("minecraft:") ? e.getKey().substring("minecraft:".length()) : e.getKey()).append(" x").append(e.getValue());
        }
        return "ignored: illegal in survival (" + total + "): " + names + " [built-in list; setting \"ignore-illegal-blocks\"]";
    }

    /**
     * The head of a REAL piston is created by the piston and is not on the illegal list: a piston head whose base (the piston behind it,
     * extended, facing the same way) is in the schematic. An orphan head cannot be made and is illegal.
     */
    public static boolean isRealPistonHead(TargetBlock tb, Map<BlockPos, BlockState> at) {
        if (at == null || !tb.state().isOf(Blocks.PISTON_HEAD)) return false;
        net.minecraft.util.math.Direction f = tb.state().get(Properties.FACING);
        BlockState base = at.get(tb.pos().offset(f.getOpposite()));
        return base != null && base.getBlock() instanceof net.minecraft.block.PistonBlock && base.get(Properties.EXTENDED) && base.get(Properties.FACING) == f;
    }

    private static String suffix(Map<String, String> source, String key) {
        String s = source == null ? null : source.get(key);
        return s == null ? "" : " [" + s + "]";
    }

    /** The block with this id, or null. */
    public static Block block(String id) {
        Identifier identifier = Identifier.tryParse(id);
        if (identifier == null || !Registries.BLOCK.containsId(identifier)) return null;
        return Registries.BLOCK.get(identifier);
    }
}
