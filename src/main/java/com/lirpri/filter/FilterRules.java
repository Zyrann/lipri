package com.lirpri.filter;

import com.lirpri.data.StorageFormat;
import com.lirpri.planner.io.Json;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The player's own rules for one schematic, before anything is planned: block types to IGNORE, single cells to ignore, and block types
 * to REPLACE by another. Pure data (zero Minecraft imports): the block ids are plain strings such as {@code minecraft:bamboo}, so the
 * rules can be saved, compared and unit-tested without the game. {@link FilterApplier} applies them to the read schematic.
 *
 * <p>File format ({@code Lirpri/filters/<schematic>.json}):
 * <pre>
 * { "format": "lirpri-filters", "version": 1, "schematic": "NEW AUTO BREWER",
 *   "ignoreBlocks": ["minecraft:bamboo"],
 *   "ignoreCells":  ["3,4,5"],                     // x,y,z relative to the placement's origin
 *   "replace":      [ {"from": "minecraft:cobblestone", "to": "minecraft:stone"} ] }
 * </pre>
 */
public final class FilterRules {
    public static final String FORMAT = "lirpri-filters";
    public static final int VERSION = 1;

    private final LinkedHashSet<String> categories = new LinkedHashSet<>();
    private int[] selection;
    public Set<String> categories() { return Collections.unmodifiableSet(categories); }
    public void toggleCategory(String name) { if (!categories.remove(name)) categories.add(name); }
    /** Inclusive corners relative to placement origin; null means the whole schematic. */
    public void selection(int[] box) {
        if(box!=null) {
            if(box.length!=6) throw new IllegalArgumentException("selection needs six corners");
            for(int i=0;i<3;i++) if(box[i]>box[i+3]) throw new IllegalArgumentException("selection corners reversed");
        }
        selection = box == null ? null : box.clone();
    }
    public int[] selection() { return selection == null ? null : selection.clone(); }
    public boolean outside(int x, int y, int z) {
        return selection != null && (x < selection[0] || y < selection[1] || z < selection[2]
            || x > selection[3] || y > selection[4] || z > selection[5]);
    }
    private final LinkedHashSet<String> ignoredBlocks = new LinkedHashSet<>();
    private final LinkedHashSet<String> ignoredCells = new LinkedHashSet<>();
    private final LinkedHashMap<String, String> replacements = new LinkedHashMap<>();

    /** "bamboo" -> "minecraft:bamboo"; ids are compared lower case with their namespace. */
    public static String normalize(String id) {
        String s = id.trim().toLowerCase(java.util.Locale.ROOT);
        return s.indexOf(':') >= 0 ? s : "minecraft:" + s;
    }

    /** "3,4,5" for the cell dx, dy, dz away from the placement's origin. */
    public static String cellKey(int dx, int dy, int dz) {
        return dx + "," + dy + "," + dz;
    }

    // ------------------------------------------------------------------------------------------------ ignore

    public boolean addIgnoredBlock(String id) {
        return ignoredBlocks.add(normalize(id));
    }

    public boolean removeIgnoredBlock(String id) {
        return ignoredBlocks.remove(normalize(id));
    }

    public Set<String> ignoredBlocks() {
        return Collections.unmodifiableSet(ignoredBlocks);
    }

    public boolean addIgnoredCell(int dx, int dy, int dz) {
        return ignoredCells.add(cellKey(dx, dy, dz));
    }

    public boolean removeIgnoredCell(int dx, int dy, int dz) {
        return ignoredCells.remove(cellKey(dx, dy, dz));
    }

    public Set<String> ignoredCells() {
        return Collections.unmodifiableSet(ignoredCells);
    }

    public boolean ignoresBlock(String id) {
        return ignoredBlocks.contains(normalize(id)) || categories.stream().anyMatch(c -> TweakFamilies.matches(c, normalize(id)));
    }

    public boolean ignoresCell(int dx, int dy, int dz) {
        return ignoredCells.contains(cellKey(dx, dy, dz));
    }

    // ------------------------------------------------------------------------------------------------ replace

    /** Adds (or changes) the replacement of {@code from}; returns the old target, or null. */
    public String putReplacement(String from, String to) {
        return replacements.put(normalize(from), normalize(to));
    }

    public boolean removeReplacement(String from) {
        return replacements.remove(normalize(from)) != null;
    }

    public Map<String, String> replacements() {
        return Collections.unmodifiableMap(replacements);
    }

    public String replacementFor(String from) {
        return replacements.get(normalize(from));
    }

    // ------------------------------------------------------------------------------------------------ whole set

    public boolean isEmpty() {
        return ignoredBlocks.isEmpty() && ignoredCells.isEmpty() && replacements.isEmpty() && categories.isEmpty() && selection == null;
    }

    public void clearIgnores() {
        ignoredBlocks.clear();
        categories.clear();
        selection = null;
        ignoredCells.clear();
    }

    public void clearReplacements() {
        replacements.clear();
    }

    /** Every rule of this set and of {@code other} (this set wins where both replace the same block). */
    public FilterRules mergedWith(FilterRules other) {
        FilterRules out = new FilterRules();
        out.categories.addAll(other.categories);
        out.categories.addAll(categories);
        out.selection = selection != null ? selection.clone() : other.selection();
        out.ignoredBlocks.addAll(other.ignoredBlocks);
        out.ignoredBlocks.addAll(ignoredBlocks);
        out.ignoredCells.addAll(other.ignoredCells);
        out.ignoredCells.addAll(ignoredCells);
        out.replacements.putAll(other.replacements);
        out.replacements.putAll(replacements);
        return out;
    }

    /** A copy of this set (the caller may change it freely). */
    public FilterRules copy() {
        return new FilterRules().mergedWith(this);
    }

    // ------------------------------------------------------------------------------------------------ file

    public String toJson(String schematic) {
        StringBuilder b = new StringBuilder();
        b.append("{\n\"format\": \"").append(FORMAT).append("\",\n\"version\": ").append(VERSION).append(",\n\"schematic\": ");
        Json.quote(b, schematic == null ? "" : schematic);
        b.append(",\n\"ignoreBlocks\": ").append(strings(ignoredBlocks));
        b.append(",\n\"ignoreCells\": ").append(strings(ignoredCells));
        b.append(",\n\"categories\": ").append(strings(categories));
        if (selection != null) b.append(",\n\"selection\": ").append(java.util.Arrays.toString(selection));
        b.append(",\n\"replace\": [");
        boolean first = true;
        for (Map.Entry<String, String> e : replacements.entrySet()) {
            if (!first) b.append(',');
            first = false;
            b.append("\n  {\"from\": ");
            Json.quote(b, e.getKey());
            b.append(", \"to\": ");
            Json.quote(b, e.getValue());
            b.append('}');
        }
        b.append(first ? "]" : "\n]").append("\n}\n");
        return b.toString();
    }

    private static String strings(Set<String> set) {
        StringBuilder b = new StringBuilder("[");
        boolean first = true;
        for (String s : set) {
            if (!first) b.append(", ");
            first = false;
            Json.quote(b, s);
        }
        return b.append(']').toString();
    }

    /** Reads a filters file; throws IllegalArgumentException with a plain message if it is not one. */
    public static FilterRules fromJson(String json) {
        Map<String, Object> root;
        try {
            root = Json.obj(Json.parse(json));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("not a valid filters file (" + e.getMessage() + ")");
        }
        if (!StorageFormat.accepts(FORMAT, root.get("format"))) throw new IllegalArgumentException("not a " + FORMAT + " file");
        FilterRules r = new FilterRules();
        for (Object o : list(root.get("categories"))) if (o instanceof String c && java.util.Arrays.asList(TweakFamilies.CATEGORIES).contains(c)) r.categories.add(c);
        if (root.get("selection") != null) {
            List<Object> b = list(root.get("selection"));
            if (b.size() != 6) throw new IllegalArgumentException("selection needs six corners");
            r.selection = new int[6];
            for (int i = 0; i < 6; i++) r.selection[i] = ((Number)b.get(i)).intValue();
            for (int i = 0; i < 3; i++) if (r.selection[i] > r.selection[i+3]) throw new IllegalArgumentException("selection corners reversed");
        }
        for (Object o : list(root.get("ignoreBlocks"))) r.addIgnoredBlock((String) o);
        for (Object o : list(root.get("ignoreCells"))) {
            String[] p = ((String) o).split(",");
            if (p.length != 3) throw new IllegalArgumentException("bad cell " + o);
            r.ignoredCells.add(cellKey(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim())));
        }
        for (Object o : list(root.get("replace"))) {
            Map<String, Object> m = Json.obj(o);
            r.putReplacement((String) m.get("from"), (String) m.get("to"));
        }
        return r;
    }

    private static List<Object> list(Object o) {
        return o == null ? new ArrayList<>() : Json.arr(o);
    }

    /** "cobblestone -> stone" (the form of the module setting) -> {from, to}, or null when it is not that form. */
    public static String[] parseRuleText(String text) {
        if (text == null) return null;
        String[] p = text.split("->");
        if (p.length != 2 || p[0].isBlank() || p[1].isBlank()) return null;
        return new String[]{normalize(p[0]), normalize(p[1])};
    }

    /** The module-setting form of a rule: {@code minecraft:cobblestone -> minecraft:stone}. */
    public static String ruleText(String from, String to) {
        return normalize(from) + " -> " + normalize(to);
    }
}
