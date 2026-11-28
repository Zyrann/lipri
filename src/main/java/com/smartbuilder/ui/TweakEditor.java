package com.smartbuilder.ui;

import com.smartbuilder.execute.BuildSession;
import com.smartbuilder.filter.*;
import com.smartbuilder.schematic.*;
import com.smartbuilder.ui.model.*;
import net.minecraft.block.Block;
import net.minecraft.registry.Registries;
import java.util.*;
import java.util.function.Consumer;

/** Click actions on a snapshot, never a second source of build targets. */
public final class TweakEditor {
    private TargetSet raw;
    private String name;
    private boolean rulesLoaded;
    private final Map<String, Block> blocks = new HashMap<>();
    private final Map<String, Map<String, String>> families = new HashMap<>();
    private List<String> picker = List.of();
    public Block block(String id) { return blocks.get(id); }
    /** Minecraft Registry.getIds/get are read once when the picker is opened, never while drawing. */
    public List<String> preparePicker() {
        if (picker.isEmpty()) {
            picker = Registries.BLOCK.getIds().stream().map(Object::toString).sorted().toList();
            for (String id : picker) cacheBlock(id);
        }
        return picker;
    }
    private Block cacheBlock(String id) {
        Block block = blocks.computeIfAbsent(id, FilterApplier::block);
        if (block != null) icons.computeIfAbsent(id, k -> {
            if (block.asItem() != net.minecraft.item.Items.AIR) return block.asItem();
            var items = com.smartbuilder.materials.MaterialMapper.forState(block.getDefaultState()).items();
            return items.isEmpty() ? net.minecraft.item.Items.BARRIER : items.getFirst().item();
        });
        return block;
    }
    private Map<String,Integer> counts=Map.of();
    private List<String> palettes=List.of();
    public List<String> paletteOptions() { return palettes; }
    private FilterRules rules = new FilterRules();
    private final Deque<FilterRules> undo = new ArrayDeque<>();
    public String error = "";
    public TargetSet raw() { return raw; }
    public FilterRules rules() { return rules; }
    public void refresh() {
        TargetSet next = UiModel.get().rawTargets();
        if (next == raw) return;
        raw = next;
        Map<String,Integer> count=new TreeMap<>();
        if(raw!=null) for(TargetBlock b:raw.blocks()) count.merge(Registries.BLOCK.getId(b.state().getBlock()).toString(),1,Integer::sum);
        counts=Collections.unmodifiableMap(count);
        counts.keySet().forEach(this::cacheBlock);
        families.clear();
        List<String> options=new ArrayList<>();
        for(String[] group:List.of(
            new String[]{"oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry","bamboo","crimson","warped"},
            new String[]{"white","orange","magenta","light_blue","yellow","lime","pink","gray","light_gray","cyan","purple","blue","brown","green","red","black"})) {
            for(String from:group) {
                boolean present=counts.keySet().stream().anyMatch(id->!TweakFamilies.family(id,from,"candidate").equals(id));
                if(present) for(String to:group) if(!from.equals(to) && !family(from,to).isEmpty()) options.add(from+" > "+to);
            }
        }
        if (!family("cobblestone","cobbled_deepslate").isEmpty()) options.add("cobblestone > cobbled_deepslate");
        if (!family("cobbled_deepslate","cobblestone").isEmpty()) options.add("cobbled_deepslate > cobblestone");
        palettes=List.copyOf(options);
        String key = raw == null ? null : FilteredTargets.schematicName(raw);
        if (!Objects.equals(name, key)) { undo.clear(); rules = new FilterRules(); }
        name = key;
        rulesLoaded = false;
        if (raw != null) try { rules = FilteredTargets.loadSchematic(name); rulesLoaded = true; error = ""; }
        catch (Exception e) { error = "Filters could not be read: " + e.getMessage(); }
    }
    public String disabledReason() {
        if (raw == null) return "Load a schematic first.";
        if (!rulesLoaded) return "Repair this schematic's filters file before editing.";
        if (raw.unloadedChunks() > 0 || raw.litematicaBusy()) return "Wait for the whole schematic to load in Litematica.";
        BuildSession session = BuildSession.current();
        return session != null && session.isBusy() ? "Stop the build before changing its filters." : "";
    }
    public boolean editable() { return disabledReason().isEmpty(); }
    private final Map<String,net.minecraft.item.Item> icons=new HashMap<>();
    /** Reuse the material mapper for wall variants and fluid buckets; technical blocks get a barrier icon. */
    public net.minecraft.item.Item icon(String id) {
        return icons.getOrDefault(id, net.minecraft.item.Items.BARRIER);
    }
    public Map<String, Integer> types() {
        return counts;
    }
    public void edit(Consumer<FilterRules> change) {
        if (!editable()) { error = disabledReason(); return; }
        FilterRules next = rules.copy(); change.accept(next);
        save(next, true);
    }
    private void save(FilterRules next, boolean remember) {
        try {
            FilteredTargets.saveSchematic(name, next);
            if (remember) { undo.push(rules.copy()); while (undo.size() > 30) undo.removeLast(); }
            rules = next; error = "";
            if(rules.selection()==null) WorldHints.clearSelection(); else WorldHints.selection(raw,rules.selection());
        } catch (Exception e) { error = "Could not save filters: " + e.getMessage(); }
    }
    public void undo() { if (editable() && !undo.isEmpty()) save(undo.pop(), false); }
    public void reset() { edit(r -> { r.clearIgnores(); r.clearReplacements(); }); }
    public Map<String, String> family(String from, String to) {
        return families.computeIfAbsent(from + " > " + to, key -> {
            Map<String, String> out = new LinkedHashMap<>();
            for (String id : types().keySet()) {
                String target = TweakFamilies.family(id, from, to);
                if (!id.equals(target) && cacheBlock(target) != null) out.put(id, target);
            }
            return Collections.unmodifiableMap(out);
        });
    }
    public List<String> warnings(Map<String, String> changes) {
        Set<String> out = new LinkedHashSet<>();
        if (raw != null) changes.forEach((a,b) -> {
            Block from = cacheBlock(a), to = cacheBlock(b);
            if (from != null && to != null) out.addAll(ReplaceSafety.check(from, to, raw).warnings());
        });
        return List.copyOf(out);
    }
    public int affected(Map<String, String> changes) { Map<String,Integer> n = types(); return changes.keySet().stream().mapToInt(k -> n.getOrDefault(k,0)).sum(); }
    public int changed(Map<String,String> changes) {
        return ReplacementPreview.changed(raw,rules.mergedWith(FilteredTargets.globalRules()),changes,FilteredTargets.ignoreIllegal());
    }
    public void apply(Map<String, String> changes) { edit(r -> changes.forEach(r::putReplacement)); }
    public TargetSet intended() { return FilteredTargets.filter(raw).targets(); }
}
