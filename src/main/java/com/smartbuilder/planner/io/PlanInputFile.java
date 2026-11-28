package com.smartbuilder.planner.io;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.BreakVeto;
import com.smartbuilder.planner.MoveVeto;
import com.smartbuilder.planner.ClickFaces;
import com.smartbuilder.planner.Fluid;
import com.smartbuilder.planner.ExpectedFluid;
import com.smartbuilder.planner.Outline;
import com.smartbuilder.planner.Traits;
import com.smartbuilder.planner.WaterNeed;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.HitHalf;
import com.smartbuilder.planner.MapWorldView;
import com.smartbuilder.planner.Phase;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.Redstone;
import com.smartbuilder.planner.Target;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The planner-input file written by {@code /sb export} in game and read by {@code gradlew planFile}.
 *
 * Format (all numbers are integers except standableTop):
 * <pre>
 * { "format": "smartbuilder-plan-input", "version": 1, "name": "...", "player": [x,y,z],
 *   "states": ["minecraft:stone", ...],          // block state strings; a state id is an index into this list
 *   "rules":  [ { "fullSolid": true, "standableTop": 1.0, ... }, ... ],   // interned BlockRules
 *   "targets": [x,y,z,stateIdx,ruleIdx, ...],    // the schematic, 5 numbers per block
 *   "world":   [x,y,z,stateIdx,ruleIdx, ...],    // what already exists around the build (non-air cells only)
 *   "temps":   [x,y,z, ...],                      // optional: scaffold blocks a build in progress left in the world (3 numbers each)
 *   "breakVetoes": [tx,ty,tz,sx,sy,sz, ...],     // optional: (target, stand) pairs the game could not click: do not break that target from that stand
 *   "clear":   [x,y,z, ...],                      // optional (Stage 5): cells the schematic marks AIR that the plan must empty ("Clear area FULL")
 *   "clearable": [x,y,z, ...],                    // optional (Stage 5): cells that MAY be cleared if the plan cannot do without it ("IN_THE_WAY")
 *   "keep":    [x,y,z, ...],                      // optional (Stage 5): finished parts of an earlier plan of this build: never broken
 *   "fluid":   [x,y,z, ...] }                     // optional (2026-10-03): cells where the schematic wants FLOWING water / lava (no targets; a source flowing into them is no escape)
 * </pre>
 * State id 0 is reserved for air, so the states list starts with {@code "minecraft:air"}.
 */
public final class PlanInputFile {
    public static final String FORMAT = "smartbuilder-plan-input";
    public static final int VERSION = 1;

    /** The content of a file. {@code targets} / {@code world} hold 5 ints per block: x, y, z, stateIdx, ruleIdx. */
    public record Data(String name, Pos player, List<String> states, List<BlockRules> rules, int[] targets, int[] world, List<Pos> temps,
                       List<BreakVeto> breakVetoes, List<Pos> clear, List<Pos> clearable, List<Pos> keep, List<Pos> fluid,
                       Map<Pos, ExpectedFluid> expectedFluids, Pos refillHome, Pos deferredConstruction, List<MoveVeto> moveVetoes) {
        public Data {
            moveVetoes = moveVetoes == null ? List.of() : List.copyOf(moveVetoes);
            temps = temps == null ? List.of() : temps;
            breakVetoes = breakVetoes == null ? List.of() : breakVetoes;
            clear = clear == null ? List.of() : clear;
            clearable = clearable == null ? List.of() : clearable;
            keep = keep == null ? List.of() : keep;
            fluid = fluid == null ? List.of() : fluid;
            expectedFluids = expectedFluids == null ? Map.of() : Map.copyOf(expectedFluids);
        }

        public Data(String name, Pos player, List<String> states, List<BlockRules> rules, int[] targets, int[] world, List<Pos> temps,
                    List<BreakVeto> breakVetoes, List<Pos> clear, List<Pos> clearable, List<Pos> keep, List<Pos> fluid,
                    Map<Pos, ExpectedFluid> expectedFluids, Pos refillHome, Pos deferredConstruction) {
            this(name, player, states, rules, targets, world, temps, breakVetoes, clear, clearable, keep,
                fluid, expectedFluids, refillHome, deferredConstruction, List.of());
        }

        public Data withMoveVetoes(List<MoveVeto> vetoes) {
            return new Data(name, player, states, rules, targets, world, temps, breakVetoes, clear, clearable, keep,
                fluid, expectedFluids, refillHome, deferredConstruction, vetoes);
        }

        public Data(String name, Pos player, List<String> states, List<BlockRules> rules, int[] targets, int[] world, List<Pos> temps,
                    List<BreakVeto> breakVetoes, List<Pos> clear, List<Pos> clearable, List<Pos> keep, List<Pos> fluid,
                    Map<Pos, ExpectedFluid> expectedFluids, Pos refillHome) {
            this(name, player, states, rules, targets, world, temps, breakVetoes, clear, clearable, keep,
                fluid, expectedFluids, refillHome, null);
        }

        public Data(String name, Pos player, List<String> states, List<BlockRules> rules, int[] targets, int[] world, List<Pos> temps,
                    List<BreakVeto> breakVetoes, List<Pos> clear, List<Pos> clearable, List<Pos> keep, List<Pos> fluid,
                    Map<Pos, ExpectedFluid> expectedFluids) {
            this(name, player, states, rules, targets, world, temps, breakVetoes, clear, clearable, keep, fluid, expectedFluids, null, null);
        }

        public Data withRefillHome(Pos home) {
            return new Data(name, player, states, rules, targets, world, temps, breakVetoes, clear, clearable, keep, fluid, expectedFluids, home, deferredConstruction, moveVetoes);
        }

        public Data(String name, Pos player, List<String> states, List<BlockRules> rules, int[] targets, int[] world, List<Pos> temps,
                    List<BreakVeto> breakVetoes, List<Pos> clear, List<Pos> clearable, List<Pos> keep, List<Pos> fluid) {
            this(name, player, states, rules, targets, world, temps, breakVetoes, clear, clearable, keep, fluid, Map.of());
        }

        /** A file without the cells of flowing fluid (an export from before 2026-10-03). */
        public Data(String name, Pos player, List<String> states, List<BlockRules> rules, int[] targets, int[] world, List<Pos> temps,
                    List<BreakVeto> breakVetoes, List<Pos> clear, List<Pos> clearable, List<Pos> keep) {
            this(name, player, states, rules, targets, world, temps, breakVetoes, clear, clearable, keep, List.of());
        }

        /** A file without Stage 5 clearing data (an old export, or nothing to clear). */
        public Data(String name, Pos player, List<String> states, List<BlockRules> rules, int[] targets, int[] world, List<Pos> temps,
                    List<BreakVeto> breakVetoes) {
            this(name, player, states, rules, targets, world, temps, breakVetoes, List.of(), List.of(), List.of());
        }

        /** A file without break vetoes (nothing failed in the game yet). */
        public Data(String name, Pos player, List<String> states, List<BlockRules> rules, int[] targets, int[] world, List<Pos> temps) {
            this(name, player, states, rules, targets, world, temps, List.of());
        }

        /** A file without scaffold blocks (a build that has not started). */
        public Data(String name, Pos player, List<String> states, List<BlockRules> rules, int[] targets, int[] world) {
            this(name, player, states, rules, targets, world, List.of(), List.of());
        }

        public Data withDeferredConstruction(Pos missing) {
            return new Data(name, player, states, rules, targets, world, temps, breakVetoes, clear, clearable, keep,
                fluid, expectedFluids, refillHome, missing, moveVetoes);
        }

        public Data withTemps(List<Pos> t) {
            return new Data(name, player, states, rules, targets, world, List.copyOf(t), breakVetoes, clear, clearable, keep, fluid, expectedFluids, refillHome, deferredConstruction, moveVetoes);
        }

        public Data withBreakVetoes(List<BreakVeto> v) {
            return new Data(name, player, states, rules, targets, world, temps, List.copyOf(v), clear, clearable, keep, fluid, expectedFluids, refillHome, deferredConstruction, moveVetoes);
        }

        /** Stage 5: the cells to clear/keep this build found in the real world (see {@code PlanExporter}). */
        public Data withClearing(List<Pos> clearCells, List<Pos> clearableCells, List<Pos> keepCells) {
            return new Data(name, player, states, rules, targets, world, temps, breakVetoes, List.copyOf(clearCells), List.copyOf(clearableCells), List.copyOf(keepCells), fluid, expectedFluids, refillHome, deferredConstruction, moveVetoes);
        }

        /** Installed components awaiting a fluid/follow-up are not terrain when
         * a cleanup-only export omits their pending placement targets. */
        public Data withProtectedCells(List<Pos> cells) {
            if (cells.isEmpty()) return this;
            var protectedCells = new java.util.LinkedHashSet<>(keep);
            protectedCells.addAll(cells);
            return withClearing(clear.stream().filter(p -> !protectedCells.contains(p)).toList(),
                clearable.stream().filter(p -> !protectedCells.contains(p)).toList(), List.copyOf(protectedCells));
        }

        /** 2026-10-03: the cells where the schematic wants flowing fluid (see {@link PlanInput#fluid}). */
        public Data withFluid(List<Pos> cells) {
            return new Data(name, player, states, rules, targets, world, temps, breakVetoes, clear, clearable, keep, List.copyOf(cells), expectedFluids, refillHome, deferredConstruction, moveVetoes);
        }

        public Data withExpectedFluids(Map<Pos, ExpectedFluid> cells) {
            return new Data(name, player, states, rules, targets, world, temps, breakVetoes, clear, clearable, keep, fluid, cells, refillHome, deferredConstruction, moveVetoes);
        }

        /** Permanent preflight additions, using the same state/rule table as the schematic. */
        public Data withAdditionalTargets(List<Pos> positions, String state, BlockRules rule) {
            List<String> newStates = new ArrayList<>(states);
            List<BlockRules> newRules = new ArrayList<>(rules);
            int stateId = newStates.indexOf(state);
            if (stateId < 0) { stateId = newStates.size(); newStates.add(state); }
            int ruleId = newRules.indexOf(rule);
            if (ruleId < 0) { ruleId = newRules.size(); newRules.add(rule); }
            int[] added = java.util.Arrays.copyOf(targets, targets.length + positions.size() * 5);
            int at = targets.length;
            for (Pos p : positions) {
                if (hasTarget(p)) throw new IllegalArgumentException("Additional target overlaps schematic at " + p);
                added[at++] = p.x(); added[at++] = p.y(); added[at++] = p.z(); added[at++] = stateId; added[at++] = ruleId;
            }
            return new Data(name, player, List.copyOf(newStates), List.copyOf(newRules), added, world, temps, breakVetoes,
                clear, clearable, keep, fluid, expectedFluids, refillHome, deferredConstruction, moveVetoes);
        }

        public int targetCount() {
            return targets.length / 5;
        }

        /** Is there a target at c? */
        public boolean hasTarget(Pos c) {
            for (int i = 0; i < targets.length; i += 5) if (targets[i] == c.x() && targets[i + 1] == c.y() && targets[i + 2] == c.z()) return true;
            return false;
        }

        /**
         * The same plan input without the targets at {@code cells}: those blocks are not part of this plan (the verification sweep at the end of the build
         * puts them in once everything else stands - {@link SafePlan}).
         */
        public Data withoutTargets(java.util.Collection<Pos> cells) {
            int[] kept = new int[targets.length];
            int n = 0;
            for (int i = 0; i < targets.length; i += 5) {
                if (cells.contains(new Pos(targets[i], targets[i + 1], targets[i + 2]))) continue;
                System.arraycopy(targets, i, kept, n, 5);
                n += 5;
            }
            return new Data(name, player, states, rules, java.util.Arrays.copyOf(kept, n), world, temps, breakVetoes, clear, clearable, keep, fluid, expectedFluids, refillHome, deferredConstruction, moveVetoes);
        }

        public int worldCount() {
            return world.length / 5;
        }

        /** Builds the planner input. The state index doubles as the state id, so "already built" comparisons work. */
        public PlanInput toPlanInput(PlannerConfig config) {
            return toPlanInput(config, temps);
        }

        /**
         * Builds the planner input with the temporary blocks a build in progress has left in the world ({@code temps}): the planner
         * then plans their removal too (re-planning in the middle of a build).
         */
        public PlanInput toPlanInput(PlannerConfig config, List<Pos> temps) {
            MapWorldView view = new MapWorldView();
            for (int i = 0; i < world.length; i += 5) {
                view.put(new Pos(world[i], world[i + 1], world[i + 2]), world[i + 3], rules.get(world[i + 4]));
            }
            List<Target> list = new ArrayList<>(targets.length / 5);
            Map<String, Integer> stateIds = new java.util.HashMap<>();
            for (int i = 0; i < states.size(); i++) stateIds.put(states.get(i), i);
            for (int i = 0; i < targets.length; i += 5) {
                BlockRules rule = rules.get(targets[i + 4]);
                int dry = rule.traits().dryPlacement() == null || !stateName(targets[i + 3]).contains("waterlogged=true") ? 0
                    : stateIds.getOrDefault(stateName(targets[i + 3]).replace("waterlogged=true", "waterlogged=false"), 0);
                list.add(new Target(new Pos(targets[i], targets[i + 1], targets[i + 2]), targets[i + 3], rule, dry));
            }
            return new PlanInput(list, view, player, config, temps, breakVetoes, clear, clearable, keep, fluid, expectedFluids, refillHome, deferredConstruction, moveVetoes);
        }

        public String stateName(int id) {
            return id >= 0 && id < states.size() ? states.get(id) : "state#" + id;
        }
    }

    private PlanInputFile() {
    }

    // ------------------------------------------------------------------ write

    public static String write(Data d) {
        StringBuilder b = new StringBuilder(64 + d.targets().length * 6 + d.world().length * 6);
        b.append("{\n\"format\": \"").append(FORMAT).append("\",\n\"version\": ").append(VERSION).append(",\n\"name\": ");
        Json.quote(b, d.name());
        b.append(",\n\"player\": [").append(d.player().x()).append(',').append(d.player().y()).append(',').append(d.player().z()).append("],\n");
        if (d.refillHome() != null) {
            Pos home = d.refillHome();
            b.append("\"refillHome\": [").append(home.x()).append(',').append(home.y()).append(',').append(home.z()).append("],\n");
        }
        if (d.deferredConstruction() != null) {
            Pos missing = d.deferredConstruction();
            b.append("\"deferredConstruction\": [").append(missing.x()).append(',').append(missing.y()).append(',')
                .append(missing.z()).append("],\n");
        }
        b.append("\"states\": [");
        for (int i = 0; i < d.states().size(); i++) {
            if (i > 0) b.append(",\n");
            Json.quote(b, d.states().get(i));
        }
        b.append("],\n\"rules\": [");
        for (int i = 0; i < d.rules().size(); i++) {
            if (i > 0) b.append(",\n");
            writeRules(b, d.rules().get(i));
        }
        b.append("],\n\"targets\": ");
        writeInts(b, d.targets());
        b.append(",\n\"world\": ");
        writeInts(b, d.world());
        if (!d.temps().isEmpty()) {
            b.append(",\n\"temps\": [");
            for (int i = 0; i < d.temps().size(); i++) {
                Pos t = d.temps().get(i);
                if (i > 0) b.append(',');
                b.append(t.x()).append(',').append(t.y()).append(',').append(t.z());
            }
            b.append(']');
        }
        if (!d.breakVetoes().isEmpty()) {
            b.append(",\n\"breakVetoes\": [");
            for (int i = 0; i < d.breakVetoes().size(); i++) {
                BreakVeto v = d.breakVetoes().get(i);
                if (i > 0) b.append(',');
                b.append(v.target().x()).append(',').append(v.target().y()).append(',').append(v.target().z()).append(',');
                b.append(v.stand().x()).append(',').append(v.stand().y()).append(',').append(v.stand().z());
            }
            b.append(']');
        }
        if (!d.moveVetoes().isEmpty()) {
            List<Pos> pairs = new ArrayList<>();
            for (MoveVeto veto : d.moveVetoes()) {
                pairs.add(veto.target());
                pairs.add(veto.stand());
            }
            writePosList(b, "moveVetoes", pairs);
        }
        writePosList(b, "clear", d.clear());
        writePosList(b, "clearable", d.clearable());
        writePosList(b, "keep", d.keep());
        writePosList(b, "fluid", d.fluid());
        if (!d.expectedFluids().isEmpty()) {
            b.append(",\n\"expectedFluids\":[");
            boolean first = true;
            // Stable exports are important when comparing two independent plans.
            var entries = new ArrayList<>(d.expectedFluids().entrySet());
            entries.sort(java.util.Comparator.comparingInt((Map.Entry<Pos, ExpectedFluid> e) -> e.getKey().x())
                .thenComparingInt(e -> e.getKey().y()).thenComparingInt(e -> e.getKey().z()));
            for (var e : entries) {
                if (!first) b.append(',');
                first = false;
                Pos p = e.getKey();
                b.append('[').append(p.x()).append(',').append(p.y()).append(',').append(p.z()).append(',');
                Json.quote(b, e.getValue().kind().name());
                b.append(',').append(e.getValue().blockLevel()).append(']');
            }
            b.append(']');
        }
        b.append("\n}\n");
        return b.toString();
    }

    private static void writePosList(StringBuilder b, String name, List<Pos> list) {
        if (list.isEmpty()) return;
        b.append(",\n\"").append(name).append("\": [");
        for (int i = 0; i < list.size(); i++) {
            Pos p = list.get(i);
            if (i > 0) b.append(',');
            b.append(p.x()).append(',').append(p.y()).append(',').append(p.z());
        }
        b.append(']');
    }

    private static void writeInts(StringBuilder b, int[] a) {
        b.append('[');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) b.append(i % 5 == 0 ? ",\n" : ",");
            b.append(a[i]);
        }
        b.append(']');
    }

    private static void writeRules(StringBuilder b, BlockRules r) {
        b.append("{\"fullSolid\":").append(r.fullSolid());
        b.append(",\"standableTop\":").append(r.standableTop());
        b.append(",\"passable\":").append(r.passable());
        b.append(",\"clickable\":").append(r.clickable());
        b.append(",\"needsSupport\":").append(r.needsSupport());
        b.append(",\"attachTo\":").append(r.attachTo() == null ? "null" : "\"" + r.attachTo() + "\"");
        b.append(",\"allowedClickFaces\":").append(faces(r.allowedClickFaces()));
        b.append(",\"dependsOnNeighbors\":").append(faces(r.dependsOnNeighbors()));
        b.append(",\"phase\":\"").append(r.phase()).append('"');
        b.append(",\"hitHalf\":\"").append(r.hitHalf()).append('"');
        b.append(",\"requiredLook\":").append(r.requiredLook() == null ? "null" : "\"" + r.requiredLook() + "\"");
        b.append(",\"requiredYaw\":").append(r.requiredYaw() == null ? "null" : "\"" + r.requiredYaw() + "\"");
        b.append(",\"interactive\":").append(r.interactive());
        if (r.faces() != null) { // the clickable surfaces of a block that is not a cube: 6 lists (Face order), 5 numbers per rectangle
            b.append(",\"faces\":[");
            for (Face f : Face.ALL) {
                if (f != Face.DOWN) b.append(',');
                b.append('[');
                double[] rects = r.faces().rects(f);
                for (int i = 0; i < rects.length; i++) {
                    if (i > 0) b.append(',');
                    b.append(rects[i]);
                }
                b.append(']');
            }
            b.append(']');
        }
        if (!r.traits().isDefault()) writeTraits(b, r.traits());
        b.append('}');
    }

    /** {@code "traits": {...}}: only the fields that differ from {@link Traits#NONE}. The outline is a flat list of boxes (six numbers each). */
    private static void writeTraits(StringBuilder b, Traits t) {
        b.append(",\"traits\":{");
        boolean first = true;
        if (t.dryPlacement() != null) {
            b.append("\"dryPlacement\":");
            writeRules(b, t.dryPlacement());
            first = false;
        }
        if (t.outline() != null) {
            first = sep(b, first);
            b.append("\"outline\":[");
            double[] raw = t.outline().raw();
            for (int i = 0; i < raw.length; i++) {
                if (i > 0) b.append(',');
                b.append(raw[i]);
            }
            b.append(']');
            first = false;
        }
        if (t.fluid() != Fluid.NONE) {
            first = sep(b, first);
            b.append("\"fluid\":\"").append(t.fluid()).append("\",\"fluidLevel\":").append(t.fluidLevel());
        }
        if (t.fluidCollision() != null) {
            first = sep(b, first);
            b.append("\"fluidCollision\":[");
            double[] raw = t.fluidCollision().raw();
            for (int i = 0; i < raw.length; i++) {
                if (i > 0) b.append(',');
                b.append(raw[i]);
            }
            b.append(']');
        }
        if (t.waterNeed() != WaterNeed.NONE) {
            first = sep(b, first);
            b.append("\"waterNeed\":\"").append(t.waterNeed()).append('"');
        }
        if (!t.aquatic().equals(com.smartbuilder.planner.AquaticRules.NONE)) {
            first = sep(b, first);
            b.append("\"aquatic\":{\"soil\":\"").append(t.aquatic().soil()).append("\",\"kelp\":")
                .append(t.aquatic().kelp()).append(",\"fullTop\":").append(t.aquatic().fullTop())
                .append(",\"magma\":").append(t.aquatic().magma()).append(",\"soulSand\":").append(t.aquatic().soulSand())
                .append(",\"bubbleFeed\":\"").append(t.aquatic().bubbleFeed()).append("\"}");
        }
        if (t.chest() != null) {
            first = sep(b, first);
            b.append("\"chest\":{\"facing\":\"").append(t.chest().facing()).append("\",\"partner\":");
            if (t.chest().partner() == null) b.append("null");
            else b.append('"').append(t.chest().partner()).append('"');
            b.append(",\"trapped\":").append(t.chest().trapped()).append('}');
        }
        if (t.waterlogged()) first = flag(b, first, "waterlogged", true);
        if (t.waterloggable()) first = flag(b, first, "waterloggable", true);
        if (!t.breakable()) first = flag(b, first, "breakable", false);
        if (t.container()) first = flag(b, first, "container", true);
        if (t.replaceable()) first = flag(b, first, "replaceable", true);
        if (t.dynamic()) first = flag(b, first, "dynamic", true);
        if (t.diggable()) first = flag(b, first, "diggable", true); // Stage 6: plain ground a temporary pit may dig
        if (t.hollow()) first = flag(b, first, "hollow", true); // Stage 6: a hopper's bowl: stand in the middle only
        if (t.unusualSlipperiness()) first = flag(b, first, "unusualSlipperiness", true);
        if (!t.redstone().equals(Redstone.NONE)) { // Stage 6: what the block is to redstone
            first = sep(b, first);
            b.append("\"redstone\":{\"kind\":\"").append(t.redstone().kind()).append('"');
            if (t.redstone().face() != null) b.append(",\"face\":\"").append(t.redstone().face()).append('"');
            if (t.redstone().conductor()) b.append(",\"conductor\":true");
            b.append('}');
        }
        b.append('}');
    }

    private static boolean sep(StringBuilder b, boolean first) {
        if (!first) b.append(',');
        return false;
    }

    private static boolean flag(StringBuilder b, boolean first, String name, boolean value) {
        first = sep(b, first);
        b.append('"').append(name).append("\":").append(value);
        return first;
    }

    private static String faces(Set<Face> s) {
        StringBuilder b = new StringBuilder("[");
        boolean first = true;
        for (Face f : s) {
            if (!first) b.append(',');
            b.append('"').append(f).append('"');
            first = false;
        }
        return b.append(']').toString();
    }

    // ------------------------------------------------------------------ read

    public static Data read(String json) {
        Map<String, Object> root = Json.obj(Json.parse(json));
        if (!FORMAT.equals(root.get("format"))) throw new IllegalArgumentException("not a " + FORMAT + " file");
        int version = Json.intOf(root.get("version"));
        if (version != VERSION) throw new IllegalArgumentException("unsupported file version " + version + " (this planner reads " + VERSION + ")");
        List<Object> p = Json.arr(root.get("player"));
        Pos player = new Pos(Json.intOf(p.get(0)), Json.intOf(p.get(1)), Json.intOf(p.get(2)));
        List<String> states = new ArrayList<>();
        for (Object o : Json.arr(root.get("states"))) states.add((String) o);
        List<BlockRules> rules = new ArrayList<>();
        for (Object o : Json.arr(root.get("rules"))) rules.add(readRules(Json.obj(o)));
        int[] targets = ints(Json.arr(root.get("targets")));
        int[] world = ints(Json.arr(root.get("world")));
        if (targets.length % 5 != 0 || world.length % 5 != 0) throw new IllegalArgumentException("targets/world must hold 5 numbers per block");
        for (int i = 4; i < targets.length; i += 5) checkIndex(targets[i], rules.size(), "targets");
        for (int i = 4; i < world.length; i += 5) checkIndex(world[i], rules.size(), "world");
        List<Pos> temps = new ArrayList<>();
        if (root.get("temps") != null) {
            int[] t = ints(Json.arr(root.get("temps")));
            if (t.length % 3 != 0) throw new IllegalArgumentException("temps must hold 3 numbers per block");
            for (int i = 0; i < t.length; i += 3) temps.add(new Pos(t[i], t[i + 1], t[i + 2]));
        }
        List<BreakVeto> vetoes = new ArrayList<>();
        if (root.get("breakVetoes") != null) {
            int[] v = ints(Json.arr(root.get("breakVetoes")));
            if (v.length % 6 != 0) throw new IllegalArgumentException("breakVetoes must hold 6 numbers per entry (target x,y,z and stand x,y,z)");
            for (int i = 0; i < v.length; i += 6) vetoes.add(new BreakVeto(new Pos(v[i], v[i + 1], v[i + 2]), new Pos(v[i + 3], v[i + 4], v[i + 5])));
        }
        return new Data((String) root.get("name"), player, states, rules, targets, world, temps, vetoes,
            readPosList(root.get("clear")), readPosList(root.get("clearable")), readPosList(root.get("keep")), readPosList(root.get("fluid")),
            readExpectedFluids(root.get("expectedFluids")), readOptionalPos(root.get("refillHome")), readOptionalPos(root.get("deferredConstruction")),
            readMoveVetoes(root.get("moveVetoes")));
    }

    private static List<MoveVeto> readMoveVetoes(Object value) {
        List<Pos> positions = readPosList(value);
        if (positions.size() % 2 != 0) throw new IllegalArgumentException("moveVetoes must contain target and stand pairs");
        List<MoveVeto> vetoes = new ArrayList<>();
        for (int i = 0; i < positions.size(); i += 2) {
            vetoes.add(new MoveVeto(positions.get(i), positions.get(i + 1)));
        }
        return vetoes;
    }

    private static Pos readOptionalPos(Object value) {
        if (value == null) return null;
        List<Object> row = Json.arr(value);
        if (row.size() != 3) throw new IllegalArgumentException("position needs x,y,z");
        return new Pos(Json.intOf(row.get(0)), Json.intOf(row.get(1)), Json.intOf(row.get(2)));
    }

    private static Map<Pos, ExpectedFluid> readExpectedFluids(Object value) {
        if (value == null) return Map.of();
        Map<Pos, ExpectedFluid> cells = new java.util.HashMap<>();
        for (Object entry : Json.arr(value)) {
            List<Object> row = Json.arr(entry);
            if (row.size() != 5) throw new IllegalArgumentException("expectedFluids entries need x,y,z,kind,level");
            Pos pos = new Pos(Json.intOf(row.get(0)), Json.intOf(row.get(1)), Json.intOf(row.get(2)));
            ExpectedFluid fluid = new ExpectedFluid(Fluid.valueOf((String) row.get(3)), Json.intOf(row.get(4)));
            if (cells.putIfAbsent(pos, fluid) != null) throw new IllegalArgumentException("duplicate expected fluid at " + pos);
        }
        return cells;
    }

    private static List<Pos> readPosList(Object o) {
        List<Pos> out = new ArrayList<>();
        if (o == null) return out;
        int[] v = ints(Json.arr(o));
        if (v.length % 3 != 0) throw new IllegalArgumentException("a position list must hold 3 numbers per cell");
        for (int i = 0; i < v.length; i += 3) out.add(new Pos(v[i], v[i + 1], v[i + 2]));
        return out;
    }

    private static void checkIndex(int idx, int size, String where) {
        if (idx < 0 || idx >= size) throw new IllegalArgumentException("rule index " + idx + " out of range in " + where);
    }

    private static int[] ints(List<Object> l) {
        int[] a = new int[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = Json.intOf(l.get(i));
        return a;
    }

    private static BlockRules readRules(Map<String, Object> m) {
        return new BlockRules((Boolean) m.get("fullSolid"), Json.num(m.get("standableTop")), (Boolean) m.get("passable"),
            (Boolean) m.get("clickable"), (Boolean) m.get("needsSupport"), face(m.get("attachTo")),
            faceSet(m.get("allowedClickFaces")), faceSet(m.get("dependsOnNeighbors")), Phase.valueOf((String) m.get("phase")),
            HitHalf.valueOf((String) m.get("hitHalf")), face(m.get("requiredLook")), face(m.get("requiredYaw")), (Boolean) m.get("interactive"),
            readFaces(m.get("faces")), readTraits(m.get("traits")));
    }

    /** The traits (absent in files written before Stage 5 = all defaults). */
    private static Traits readTraits(Object o) {
        if (o == null) return Traits.NONE;
        Map<String, Object> m = Json.obj(o);
        Outline outline = null;
        if (m.get("outline") != null) {
            List<Object> nums = Json.arr(m.get("outline"));
            double[] a = new double[nums.size()];
            for (int i = 0; i < a.length; i++) a[i] = Json.num(nums.get(i));
            outline = Outline.of(a);
        }
        Fluid fluid = m.get("fluid") == null ? Fluid.NONE : Fluid.valueOf((String) m.get("fluid"));
        int level = m.get("fluidLevel") == null ? 0 : Json.intOf(m.get("fluidLevel"));
        Outline collision = null;
        if (m.get("fluidCollision") != null) {
            List<Object> nums = Json.arr(m.get("fluidCollision"));
            double[] a = new double[nums.size()];
            for (int i = 0; i < a.length; i++) a[i] = Json.num(nums.get(i));
            collision = Outline.of(a);
        }
        WaterNeed waterNeed = m.get("waterNeed") == null ? WaterNeed.NONE : WaterNeed.valueOf((String) m.get("waterNeed"));
        var aquatic = com.smartbuilder.planner.AquaticRules.NONE;
        if (m.get("aquatic") != null) {
            Map<String, Object> a = Json.obj(m.get("aquatic"));
            aquatic = new com.smartbuilder.planner.AquaticRules(
                com.smartbuilder.planner.AquaticPlacement.Soil.valueOf((String) a.get("soil")),
                flag(a, "kelp", false), flag(a, "fullTop", false), flag(a, "magma", false), flag(a, "soulSand", false),
                a.get("bubbleFeed") == null ? com.smartbuilder.planner.BubbleFeed.NONE : com.smartbuilder.planner.BubbleFeed.valueOf((String) a.get("bubbleFeed")));
        }
        Redstone redstone = Redstone.NONE;
        if (m.get("redstone") != null) {
            Map<String, Object> rm = Json.obj(m.get("redstone"));
            redstone = new Redstone(Redstone.Kind.valueOf((String) rm.get("kind")), face(rm.get("face")), flag(rm, "conductor", false));
        }
        com.smartbuilder.planner.ChestPlacement chest = null;
        if (m.get("chest") != null) {
            Map<String, Object> c = Json.obj(m.get("chest"));
            chest = new com.smartbuilder.planner.ChestPlacement(face(c.get("facing")), face(c.get("partner")), flag(c, "trapped", false));
        }
        return new Traits(outline, fluid, level, flag(m, "waterlogged", false), flag(m, "waterloggable", false), flag(m, "breakable", true),
            flag(m, "container", false), flag(m, "replaceable", false), redstone, flag(m, "dynamic", false), flag(m, "diggable", false), flag(m, "hollow", false), collision, waterNeed, aquatic, chest,
            m.get("dryPlacement") == null ? null : readRules(Json.obj(m.get("dryPlacement"))), flag(m, "unusualSlipperiness", false));
    }

    private static boolean flag(Map<String, Object> m, String name, boolean dflt) {
        Object v = m.get(name);
        return v == null ? dflt : (Boolean) v;
    }

    /** The clickable surfaces (absent in files written before they existed = a cube). */
    private static ClickFaces readFaces(Object o) {
        if (o == null) return null;
        List<Object> sides = Json.arr(o);
        double[][] by = new double[6][];
        for (int i = 0; i < 6 && i < sides.size(); i++) {
            List<Object> nums = Json.arr(sides.get(i));
            by[i] = new double[nums.size()];
            for (int k = 0; k < by[i].length; k++) by[i][k] = Json.num(nums.get(k));
        }
        return ClickFaces.of(by);
    }

    private static Face face(Object o) {
        return o == null ? null : Face.valueOf((String) o);
    }

    private static Set<Face> faceSet(Object o) {
        Set<Face> s = EnumSet.noneOf(Face.class);
        for (Object f : Json.arr(o)) s.add(Face.valueOf((String) f));
        return s;
    }
}
