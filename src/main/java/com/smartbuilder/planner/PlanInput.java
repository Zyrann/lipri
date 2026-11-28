package com.smartbuilder.planner;

import java.util.List;
import java.util.Map;

/**
 * Everything the planner needs.
 *
 * @param targets    blocks to build (air is never a target)
 * @param world      what already exists
 * @param playerFeet the cell the player's feet are in
 * @param config     settings and budgets
 * @param temps      cells of {@code world} that hold OUR temporary blocks from an earlier plan (a build that is re-planned half
 *                   way: its scaffold still stands). The planner treats them as scaffold - usable, and taken down by the end -
 *                   never as terrain. Empty for a fresh build.
 * @param breakVetoes (target, stand) pairs the executor could not click although an earlier plan promised it: the planner must not
 *                   break that target from that stand. Empty unless a plan failed in the game.
 * @param clear      Stage 5: cells the plan must EMPTY (the schematic has air there, "Clear area FULL"): every one that holds a block or a fluid in
 *                   {@code world} is broken (or, for a fluid, sealed and broken) before anything is built. Cells that are targets are never listed.
 * @param clearable  Stage 5: cells that MAY be cleared when the plan cannot do without it ("Clear area IN_THE_WAY": {@link Planner#plan(PlanInput)}
 *                   clears the ones around blocks it could not plan, in rounds); a superset of {@code clear}. Empty when nothing may be cleared.
 * @param keep       Stage 5: cells of the schematic that already hold their RIGHT block (finished parts of the build): the plan never breaks them and
 *                   never drops what rests on them - a sand block of the build above a cell to clear stops that cell from being cleared.
 * @param fluid      2026-10-03 (Bone Bottem): cells where the schematic wants FLOWING water or lava (level 1 and up). They are no targets - only a source can be placed, the
 *                   flow comes by itself - but they ARE cells the schematic put fluid in: a source whose flow runs into them does not escape, it does what the schematic's
 *                   own water and lava do. Without this every source of a schematic that was copied while running was refused as FLUID_ESCAPE.
 */
public record PlanInput(List<Target> targets, WorldView world, Pos playerFeet, PlannerConfig config, List<Pos> temps, List<BreakVeto> breakVetoes,
                        List<Pos> clear, List<Pos> clearable, List<Pos> keep, List<Pos> fluid, Map<Pos, ExpectedFluid> expectedFluids, Pos refillHome, Pos deferredConstruction, List<MoveVeto> moveVetoes) {
    public PlanInput {
        moveVetoes = moveVetoes == null ? List.of() : List.copyOf(moveVetoes);
        temps = temps == null ? List.of() : temps;
        breakVetoes = breakVetoes == null ? List.of() : breakVetoes;
        clear = clear == null ? List.of() : clear;
        clearable = clearable == null ? List.of() : clearable;
        keep = keep == null ? List.of() : keep;
        fluid = fluid == null ? List.of() : fluid;
        expectedFluids = expectedFluids == null ? Map.of() : Map.copyOf(expectedFluids);
    }

    public PlanInput(List<Target> targets, WorldView world, Pos playerFeet, PlannerConfig config, List<Pos> temps, List<BreakVeto> breakVetoes,
                     List<Pos> clear, List<Pos> clearable, List<Pos> keep, List<Pos> fluid, Map<Pos, ExpectedFluid> expectedFluids,
                     Pos refillHome, Pos deferredConstruction) {
        this(targets, world, playerFeet, config, temps, breakVetoes, clear, clearable, keep, fluid,
            expectedFluids, refillHome, deferredConstruction, List.of());
    }

    public PlanInput(List<Target> targets, WorldView world, Pos playerFeet, PlannerConfig config, List<Pos> temps, List<BreakVeto> breakVetoes,
                     List<Pos> clear, List<Pos> clearable, List<Pos> keep, List<Pos> fluid, Map<Pos, ExpectedFluid> expectedFluids,
                     Pos refillHome) {
        this(targets, world, playerFeet, config, temps, breakVetoes, clear, clearable, keep, fluid, expectedFluids, refillHome, null);
    }

    public PlanInput(List<Target> targets, WorldView world, Pos playerFeet, PlannerConfig config, List<Pos> temps, List<BreakVeto> breakVetoes,
                     List<Pos> clear, List<Pos> clearable, List<Pos> keep, List<Pos> fluid, Map<Pos, ExpectedFluid> expectedFluids) {
        this(targets, world, playerFeet, config, temps, breakVetoes, clear, clearable, keep, fluid, expectedFluids, null, null);
    }

    /** A missing schematic cell omitted from this pass must still hold final power back. */
    public PlanInput withDeferredConstruction(Pos missing) {
        return new PlanInput(targets, world, playerFeet, config, temps, breakVetoes, clear, clearable, keep, fluid,
            expectedFluids, refillHome, missing, moveVetoes);
    }

    /** Certified dry refill floor; preserve access while water is being placed. */
    public PlanInput withRefillHome(Pos home) {
        return new PlanInput(targets, world, playerFeet, config, temps, breakVetoes, clear, clearable, keep, fluid, expectedFluids, home, deferredConstruction, moveVetoes);
    }

    /** Legacy inputs only record fluid positions; they cannot certify a fluid's kind or water depth. */
    public PlanInput(List<Target> targets, WorldView world, Pos playerFeet, PlannerConfig config, List<Pos> temps, List<BreakVeto> breakVetoes,
                     List<Pos> clear, List<Pos> clearable, List<Pos> keep, List<Pos> fluid) {
        this(targets, world, playerFeet, config, temps, breakVetoes, clear, clearable, keep, fluid, Map.of());
    }

    public PlanInput(List<Target> targets, WorldView world, Pos playerFeet, PlannerConfig config, List<Pos> temps, List<BreakVeto> breakVetoes,
                     List<Pos> clear, List<Pos> clearable, List<Pos> keep) {
        this(targets, world, playerFeet, config, temps, breakVetoes, clear, clearable, keep, List.of());
    }

    public PlanInput(List<Target> targets, WorldView world, Pos playerFeet, PlannerConfig config, List<Pos> temps, List<BreakVeto> breakVetoes,
                     List<Pos> clear, List<Pos> clearable) {
        this(targets, world, playerFeet, config, temps, breakVetoes, clear, clearable, List.of());
    }

    public PlanInput(List<Target> targets, WorldView world, Pos playerFeet, PlannerConfig config, List<Pos> temps, List<BreakVeto> breakVetoes) {
        this(targets, world, playerFeet, config, temps, breakVetoes, List.of(), List.of(), List.of());
    }

    public PlanInput(List<Target> targets, WorldView world, Pos playerFeet, PlannerConfig config, List<Pos> temps) {
        this(targets, world, playerFeet, config, temps, List.of(), List.of(), List.of(), List.of());
    }

    public PlanInput(List<Target> targets, WorldView world, Pos playerFeet, PlannerConfig config) {
        this(targets, world, playerFeet, config, List.of(), List.of(), List.of(), List.of(), List.of());
    }

    /** The same input with other cells to clear (the IN_THE_WAY rounds). */
    public PlanInput withClear(List<Pos> cells) {
        return new PlanInput(targets, world, playerFeet, config, temps, breakVetoes, cells, clearable, keep, fluid, expectedFluids, refillHome, deferredConstruction, moveVetoes);
    }
}
