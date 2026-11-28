package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Test scenes in a readable ASCII layer format: one character per block, one string per layer (rows = z, columns = x),
 * layers listed from the BOTTOM up. Layer 0 sits at y = 0 on a flat ground at y = -1; x/z start at (0,0).
 *
 * Default legend:  '#' solid  'g' gravity block (sand)  '_' bottom slab  '=' top slab  'T' floor torch  'D' redstone dust
 *                  '<' '>' '^' 'v' wall-attached button on the WEST/EAST/NORTH/SOUTH neighbour
 *                  'O' observer facing down (placed looking DOWN)  'U' observer facing up (placed looking UP)
 *                  'C' chest (interactive)  'w' existing wall (terrain)  '.' or ' ' air
 */
public final class Scene {
    public record Def(BlockRules rules, boolean terrain) {
    }

    public final Map<Character, Def> legend = new HashMap<>();
    public final List<Target> targets = new ArrayList<>();
    /** Stage 5: the cells the plan must empty, and the finished parts of the build it must keep. */
    public final List<Pos> clear = new ArrayList<>();
    public final List<Pos> keep = new ArrayList<>();
    /** The character of every terrain cell put in by {@link #layers} (to pick cells to clear by their kind). */
    public final Map<Pos, Character> terrain = new HashMap<>();
    public final MapWorldView world = new MapWorldView(-1, 1000, BlockRules.solid());
    public Pos playerFeet = new Pos(-2, 0, -2);
    public PlannerConfig config = PlannerConfig.defaults().withMaxMillis(60_000);

    public Scene() {
        legend.put('#', new Def(BlockRules.solid(), false));
        legend.put('g', new Def(BlockRules.gravity(), false));
        legend.put('_', new Def(BlockRules.bottomSlab(), false));
        legend.put('=', new Def(BlockRules.topSlab(), false));
        legend.put('T', new Def(BlockRules.floorAttached(Phase.POWER), false));
        legend.put('D', new Def(BlockRules.floorAttached(Phase.POWER).withDependsOn(java.util.EnumSet.allOf(Face.class)), false));
        legend.put('<', new Def(BlockRules.wallAttached(Face.WEST, Phase.COMPONENTS), false));
        legend.put('>', new Def(BlockRules.wallAttached(Face.EAST, Phase.COMPONENTS), false));
        legend.put('^', new Def(BlockRules.wallAttached(Face.NORTH, Phase.COMPONENTS), false));
        legend.put('v', new Def(BlockRules.wallAttached(Face.SOUTH, Phase.COMPONENTS), false));
        legend.put('O', new Def(BlockRules.solid().withPhase(Phase.OBSERVERS).withRequiredLook(Face.DOWN), false));
        legend.put('U', new Def(BlockRules.solid().withPhase(Phase.OBSERVERS).withRequiredLook(Face.UP), false));
        legend.put('C', new Def(BlockRules.solid().withPhase(Phase.COMPONENTS).withInteractive(true), false));
        legend.put('P', new Def(BlockRules.solid().withPhase(Phase.COMPONENTS).withRequiredLook(Face.WEST), false));
        legend.put('w', new Def(BlockRules.solid(), true));
        // Stage 5 terrain: dirt (an ordinary breakable cube), sand (gravity), water (a source: the ray goes through it, nobody walks in it), and an
        // unbreakable block (bedrock)
        legend.put('d', new Def(BlockRules.solid(), true));
        legend.put('S', new Def(BlockRules.gravity(), true));
        legend.put('W', new Def(WATER, true));
        legend.put('x', new Def(BlockRules.solid().withTraits(Traits.NONE.withBreakable(false)), true));
    }

    /** Water: not passable for the body, no outline for the ray (the crosshair goes through it), not something to click. */
    public static final BlockRules WATER = new BlockRules(false, 0, false, false, false, null, null, null, Phase.FLUIDS, HitHalf.ANY, null, null, false)
        .withTraits(Traits.NONE.withOutline(Outline.EMPTY).withFluid(Fluid.WATER, 0));

    /** Marks every terrain cell whose character is one of {@code kinds} as a cell to clear (Clear area FULL). */
    public Scene clearAll(char... kinds) {
        for (Map.Entry<Pos, Character> e : terrain.entrySet()) {
            for (char k : kinds) if (e.getValue() == k) clear.add(e.getKey());
        }
        return this;
    }

    public Scene player(int x, int y, int z) {
        playerFeet = new Pos(x, y, z);
        return this;
    }

    public Scene config(PlannerConfig c) {
        config = c;
        return this;
    }

    public Scene def(char c, BlockRules rules) {
        legend.put(c, new Def(rules, false));
        return this;
    }

    /** Adds layers (bottom first), each a multi-row string. {@code x0,y0,z0} = position of the first character of the first layer. */
    public Scene layers(int x0, int y0, int z0, String... layers) {
        for (int ly = 0; ly < layers.length; ly++) {
            String[] rows = layers[ly].split("\n", -1);
            for (int rz = 0; rz < rows.length; rz++) {
                for (int cx = 0; cx < rows[rz].length(); cx++) {
                    char c = rows[rz].charAt(cx);
                    if (c == '.' || c == ' ') continue;
                    Def d = legend.get(c);
                    if (d == null) throw new IllegalArgumentException("no legend entry for '" + c + "'");
                    Pos p = new Pos(x0 + cx, y0 + ly, z0 + rz);
                    if (d.terrain()) {
                        world.put(p, c, d.rules());
                        terrain.put(p, c);
                    } else targets.add(new Target(p, c, d.rules()));
                }
            }
        }
        return this;
    }

    public Scene layers(String... layers) {
        return layers(0, 0, 0, layers);
    }

    /**
     * Stage 5: what a real exporter would pass, given the module's Clear area setting. FULL: every listed cell is required. IN_THE_WAY: none are
     * required up front, all are candidates the planner's own rounds may pick from. OFF: neither (a test that wants OFF to truly do nothing must
     * not rely on {@link #clear} at all).
     */
    public PlanInput input() {
        List<Pos> required = config.clearMode() == PlannerConfig.ClearMode.FULL ? clear : List.of();
        List<Pos> candidates = config.clearMode() == PlannerConfig.ClearMode.OFF ? List.of() : clear;
        return new PlanInput(targets, world, playerFeet, config, List.of(), List.of(), required, candidates, keep);
    }

    /** Result of planning + independent validation. */
    public record Outcome(PlanInput in, Plan plan, PlanValidator.Result validation) {
        public int placed() {
            return plan.count(Plan.StepType.PLACE);
        }
    }

    public Outcome run() {
        InTheWay.Result r = InTheWay.plan(input()); // (the same entry point the game uses: Clear area IN_THE_WAY decides its cells first)
        return new Outcome(r.input(), r.plan(), r.validation());
    }
}
