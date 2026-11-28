package com.smartbuilder.export;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.io.PlanInputFile;
import net.minecraft.block.BlockState;
import net.minecraft.command.argument.BlockArgumentParser;
import net.minecraft.registry.Registries;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The real schematics of the permanent acceptance tests (CLAUDE.md: the farm AND the auto brewer), as planner-input files written by
 * {@code /sb export} in the game. The block STATES come from the file; the RULES are re-derived from them with the CURRENT
 * {@link BlockRulesMapper}, exactly as a fresh export would write them - so the tests always run against today's model of every block.
 */
public final class RealFixtures {
    public static final Path FARM = Path.of("src/test/resources/real/farm_v3.json");
    public static final Path BREWER = Path.of("src/test/resources/real/new_auto_brewer.json");
    /** The third permanent acceptance test (2026-10-03): the owner's Bone Bottem (the plan input of the game's own first plan, the player already next to the build). */
    public static final Path BONE = Path.of("src/test/resources/real/bone_bottem.json");

    private RealFixtures() {
    }

    public static PlanInputFile.Data load(Path file) throws IOException {
        return dropIllegal(remap(PlanInputFile.read(Files.readString(file))));
    }

    /** The brewer's full acceptance case includes its explicitly confirmed permanent outside seal. */
    public static PlanInputFile.Data sealedBrewer() throws IOException {
        var original = load(BREWER);
        var data = new PlanInputFile.Data(original.name(), new com.smartbuilder.planner.Pos(95, -60, 707), original.states(), original.rules(),
            original.targets(), original.world(), original.temps(), original.breakVetoes(), original.clear(), original.clearable(),
            original.keep(), original.fluid(), original.expectedFluids(), original.refillHome());
        var box = new com.smartbuilder.planner.FluidSealProposal.Box(new com.smartbuilder.planner.Pos(100, -60, 700),
            new com.smartbuilder.planner.Pos(101, -55, 706));
        var proposal = com.smartbuilder.planner.FluidSealProposal.find(data.toPlanInput(com.smartbuilder.planner.PlannerConfig.defaults()), box);
        if (!proposal.safe() || !proposal.seals().equals(List.of(new com.smartbuilder.planner.Pos(102, -56, 705))))
            throw new IllegalStateException("Unexpected brewer seal: " + proposal);
        return data.withAdditionalTargets(proposal.seals(), "minecraft:stone", BlockRules.solid());
    }

    /**
     * What the session does before it plans (Stage 5): the blocks survival cannot make (the brewer's light block) are ignored by the built-in
     * filter, so they are no targets. The exports in src/test/resources were written before that filter existed.
     */
    static PlanInputFile.Data dropIllegal(PlanInputFile.Data d) {
        int[] keep = new int[d.targets().length];
        int n = 0;
        for (int i = 0; i < d.targets().length; i += 5) {
            String id = d.stateName(d.targets()[i + 3]);
            int bracket = id.indexOf('[');
            if (com.smartbuilder.filter.IllegalBlocks.isIllegal(bracket < 0 ? id : id.substring(0, bracket))) continue;
            System.arraycopy(d.targets(), i, keep, n, 5);
            n += 5;
        }
        return new PlanInputFile.Data(d.name(), d.player(), d.states(), d.rules(), java.util.Arrays.copyOf(keep, n), d.world(), d.temps(), d.breakVetoes(), d.clear(), d.clearable(), d.keep(), d.fluid(), d.expectedFluids(), d.refillHome());
    }

    /**
     * The same file with the rules of every target and world cell re-mapped from its block state AT ITS PLACE, exactly as {@code PlanExporter}
     * does (Stage 5: a block the game shifts by a random offset per position, like bamboo, has its outline in another spot in every cell).
     * Rules are shared between cells that have equal ones.
     */
    static PlanInputFile.Data remap(PlanInputFile.Data d) {
        List<BlockRules> rules = new ArrayList<>();
        java.util.Map<BlockRules, Integer> ids = new java.util.HashMap<>();
        int[] t = d.targets().clone();
        for (int i = 0; i < t.length; i += 5) t[i + 4] = intern(rules, ids, d.states().get(t[i + 3]), t[i], t[i + 1], t[i + 2], true);
        int[] w = d.world().clone();
        for (int i = 0; i < w.length; i += 5) w[i + 4] = intern(rules, ids, d.states().get(w[i + 3]), w[i], w[i + 1], w[i + 2], false);
        return new PlanInputFile.Data(d.name(), d.player(), d.states(), rules, t, w, d.temps(), d.breakVetoes(), d.clear(), d.clearable(), d.keep(), d.fluid(), d.expectedFluids(), d.refillHome());
    }

    private static int intern(List<BlockRules> rules, java.util.Map<BlockRules, Integer> ids, String state, int x, int y, int z, boolean target) {
        var nativeState = parse(state);
        var pos = new net.minecraft.util.math.BlockPos(x, y, z);
        BlockRules r = target ? BlockRulesMapper.mapTarget(nativeState, net.minecraft.world.EmptyBlockView.INSTANCE, pos).rules()
            : BlockRulesMapper.rulesFor(nativeState, net.minecraft.world.EmptyBlockView.INSTANCE, pos);
        Integer id = ids.get(r);
        if (id == null) {
            id = rules.size();
            rules.add(r);
            ids.put(r, id);
        }
        return id;
    }

    static BlockState parse(String s) {
        try {
            return BlockArgumentParser.block(Registries.BLOCK.getReadOnlyWrapper(), s, false).blockState();
        } catch (CommandSyntaxException e) {
            throw new IllegalArgumentException(s, e);
        }
    }
}
