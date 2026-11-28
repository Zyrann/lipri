package com.smartbuilder.planner;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Proposes permanent outside walls against the finished structure, without changing the world. */
public final class FluidSealProposal {
    private FluidSealProposal() { }
    public record Box(Pos min, Pos max) {
        public boolean contains(Pos p) {
            return p.x() >= min.x() && p.x() <= max.x() && p.y() >= min.y() && p.y() <= max.y()
                && p.z() >= min.z() && p.z() <= max.z();
        }
    }
    public record Result(List<Pos> seals, String refusal) {
        public boolean safe() { return refusal == null; }
    }

    public static Result find(PlanInput input, Box box) {
        Map<Pos, BlockRules> finished = new HashMap<>();
        input.targets().forEach(t -> finished.put(t.pos(), t.rules()));
        Set<Pos> clear = new HashSet<>(input.clear());
        clear.addAll(input.temps());
        Set<Pos> legacyFluid = new HashSet<>(input.fluid());
        Set<Pos> seals = new HashSet<>();
        Comparator<Pos> order = Comparator.comparingInt(Pos::y).thenComparingInt(Pos::z).thenComparingInt(Pos::x);
        List<Target> sources = input.targets().stream().filter(t -> t.rules().traits().waterlogged()
            || t.rules().traits().fluid() != Fluid.NONE && t.rules().traits().fluidLevel() == 0).toList();
        for (int pass = 0; pass < 65; pass++) {
            Set<Pos> frontier = new HashSet<>();
            String insideLeak = null;
            for (Target source : sources) {
                Fluid kind = source.rules().traits().waterlogged() ? Fluid.WATER : source.rules().traits().fluid();
                var cells = new FluidFlow.Cells() {
                    BlockRules rules(Pos p) {
                        if (seals.contains(p)) return BlockRules.solid();
                        BlockRules target = finished.get(p);
                        return target != null ? target : clear.contains(p) ? BlockRules.AIR
                            : input.world().rulesAt(p.x(), p.y(), p.z());
                    }
                    public boolean in(int x, int y, int z) {
                        return x >= box.min().x() - 16 && x <= box.max().x() + 16
                            && z >= box.min().z() - 16 && z <= box.max().z() + 16
                            && y >= box.min().y() - 32 && y <= box.max().y() + 8;
                    }
                    public Outline outlineAt(int x, int y, int z) { return rules(new Pos(x, y, z)).fluidShape(); }
                    public boolean fillable(int x, int y, int z) { return FluidFlow.flowCanEnter(rules(new Pos(x, y, z))); }
                    public boolean fluidExpected(int x, int y, int z) {
                        Pos p = new Pos(x, y, z);
                        ExpectedFluid expected = input.expectedFluids().get(p);
                        if (expected != null) return expected.permits(kind);
                        if (legacyFluid.contains(p)) return true;
                        Traits t = rules(p).traits();
                        return t.fluid() == kind || kind == Fluid.WATER && t.waterlogged();
                    }
                };
                var flow = FluidFlow.simulate(cells, kind, source.pos().x(), source.pos().y(), source.pos().z(), box::contains);
                for (var escape : flow.escapes()) {
                    Pos p = escape.pos();
                    if (escape.insideSchematic()) {
                        insideLeak = "FLUID_ESCAPE inside the schematic at " + p;
                        continue;
                    }
                    // Seal the first cell outside the box, not every downstream
                    // cell an unsealed waterfall would eventually reach.
                    boolean boundary = false;
                    for (Face face : Face.ALL) {
                        Pos inner = p.offset(face);
                        if (box.contains(inner) && cells.fluidExpected(inner.x(), inner.y(), inner.z())
                            && !FluidFlow.sidesCover(cells.outlineAt(p.x(), p.y(), p.z()), face,
                                cells.outlineAt(inner.x(), inner.y(), inner.z()), face.opposite())) { boundary = true; break; }
                    }
                    if (!boundary) continue;
                    BlockRules existing = input.world().rulesAt(p.x(), p.y(), p.z());
                    if (existing != BlockRules.AIR && !existing.traits().replaceable())
                        return new Result(List.of(), "Outside seal would replace an existing block at " + p);
                    frontier.add(p);
                }
                if (!flow.safe() && frontier.isEmpty() && insideLeak == null)
                    return new Result(List.of(), "Fluid escape has no safe outside boundary seal near " + source.pos());
            }
            // Outside water can run back into the box. First close its boundary
            // exit, then judge genuine inside holes against that sealed structure.
            if (frontier.isEmpty() && insideLeak != null) return new Result(List.of(), insideLeak);
            if (frontier.isEmpty()) return new Result(seals.stream().sorted(order).toList(), null);
            seals.addAll(frontier);
            if (seals.size() > 64) return new Result(List.of(), "Outside fluid seal exceeds 64 blocks");
        }
        return new Result(List.of(), "Outside fluid seal did not converge");
    }
}
