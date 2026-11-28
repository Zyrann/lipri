package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.ManualReason;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 300 random seeded structures (noise, sealed rooms, towers with arms, layered plates with gaps; up to 20 blocks per side).
 * Each case must end with 100% placed, OR only MANUAL steps the independent validator confirms are truly impossible
 * (its oracle re-checks each one in the final world). A planner that ran out of budget also fails. Prints a summary table.
 */
class FuzzTest {
    private static final int CASES = Integer.getInteger("fuzz.cases", 300);

    private static void add(Scene s, int x, int y, int z, char c, BlockRules r) {
        s.targets.add(new Target(new Pos(x, y, z), c, r));
    }

    /** Random block rules: mostly solid, some special kinds. */
    private static char pick(Random r, BlockRules[] out) {
        double d = r.nextDouble();
        if (d < 0.78) { out[0] = BlockRules.solid(); return '#'; }
        if (d < 0.83) { out[0] = BlockRules.floorAttached(Phase.POWER); return 'T'; }
        if (d < 0.87) { out[0] = BlockRules.gravity(); return 'g'; }
        if (d < 0.90) { out[0] = BlockRules.bottomSlab(); return '_'; }
        if (d < 0.92) { out[0] = BlockRules.topSlab(); return '='; }
        if (d < 0.95) { out[0] = BlockRules.solid().withPhase(Phase.OBSERVERS).withRequiredLook(Face.DOWN); return 'O'; }
        if (d < 0.97) { out[0] = BlockRules.solid().withPhase(Phase.COMPONENTS).withRequiredLook(Face.WEST); return 'P'; }
        out[0] = BlockRules.solid().withPhase(Phase.COMPONENTS).withInteractive(true);
        return 'C';
    }

    static Scene generate(int index) {
        Random r = new Random(9000L + index * 7919L);
        Scene s = new Scene();
        int kind = index % 4;
        BlockRules[] rules = new BlockRules[1];
        int w = 3 + r.nextInt(index % 10 == 0 ? 18 : 8), d = 3 + r.nextInt(index % 10 == 0 ? 18 : 8), h = 2 + r.nextInt(index % 10 == 0 ? 12 : 6);
        switch (kind) {
            case 0 -> { // noise
                double p = 0.2 + r.nextDouble() * 0.6;
                for (int y = 0; y < h; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++)
                    if (r.nextDouble() < p) { char c = pick(r, rules); add(s, x, y, z, c, rules[0]); }
            }
            case 1 -> { // sealed room with random interior
                for (int y = 0; y <= h + 1; y++) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                    boolean shell = x == 0 || z == 0 || x == w - 1 || z == d - 1 || y == 0 || y == h + 1;
                    if (shell) add(s, x, y, z, '#', BlockRules.solid());
                    else if (r.nextDouble() < 0.12) { char c = pick(r, rules); add(s, x, y, z, c, rules[0]); }
                }
            }
            case 2 -> { // towers with arms
                int towers = 1 + r.nextInt(4);
                for (int t = 0; t < towers; t++) {
                    int tx = r.nextInt(w), tz = r.nextInt(d), th = 1 + r.nextInt(Math.min(12, h + 6));
                    for (int y = 0; y < th; y++) add(s, tx, y, tz, '#', BlockRules.solid());
                    int arm = r.nextInt(5);
                    for (int a = 1; a <= arm; a++) if (tx + a < w + 4) add(s, tx + a, th - 1, tz, '#', BlockRules.solid());
                }
            }
            default -> { // layered plates with gaps
                for (int y = 0; y < h; y += 2) for (int z = 0; z < d; z++) for (int x = 0; x < w; x++)
                    if (r.nextDouble() < 0.8 && !(x % 4 == 2 && z % 3 != 0)) add(s, x, y, z, '#', BlockRules.solid());
                for (int y = 1; y < h; y += 2) for (int z = 0; z < d; z += 3) for (int x = 0; x < w; x += 3)
                    add(s, x, y, z, '#', BlockRules.solid());
            }
        }
        // dedupe positions (later wins is not needed: keep first)
        java.util.Set<Pos> seen = new java.util.HashSet<>();
        s.targets.removeIf(t -> !seen.add(t.pos()));
        // sometimes some existing terrain walls next to the build
        if (r.nextInt(4) == 0) {
            int wx = w + 1;
            for (int y = 0; y < 3; y++) for (int z = 0; z < Math.min(d, 6); z++) s.world.put(new Pos(wx, y, z), 'w', BlockRules.solid());
        }
        s.player(-2 - r.nextInt(3), 0, r.nextInt(d));
        // below the hard timeout per case. 45 s was too little on the owner's PC for the biggest case (180: 2396 blocks needs ~48 s; with
        // less time the planner stops early and the validator rightly rejects the rushed MANUAL reasons). The game's default is 120 s.
        s.config = s.config.withMaxMillis(90_000);
        return s;
    }

    @Test
    void threeHundredRandomStructures() throws IOException {
        Map<ManualReason, Integer> reasons = new EnumMap<>(ManualReason.class);
        int complete = 0, partial = 0, invalid = 0, totalBlocks = 0, totalManual = 0, totalTemps = 0, totalOverrides = 0, totalBacktracks = 0;
        long totalSteps = 0, totalPeak = 0, totalChanges = 0;
        long totalMs = 0, maxMs = 0;
        int maxIdx = -1;
        List<String> failures = new ArrayList<>();
        for (int i = 0; i < CASES; i++) {
            final int idx = i;
            Scene s = generate(i);
            Scene.Outcome o = assertTimeoutPreemptively(Duration.ofSeconds(150), () -> generate(idx).run(), "fuzz case " + i + " timed out");
            totalBlocks += s.targets.size();
            long ms = o.plan().stats().planningMillis();
            totalMs += ms;
            if (ms > maxMs) { maxMs = ms; maxIdx = i; }
            totalTemps += o.plan().stats().temps();
            PlanMetrics pm = PlanMetrics.of(o.plan());
            totalSteps += pm.totalSteps();
            totalPeak += pm.peakScaffold();
            totalChanges += pm.standChanges();
            totalOverrides += o.plan().stats().overrides();
            totalBacktracks += o.plan().stats().backtracks();
            if (!o.validation().ok()) {
                invalid++;
                failures.add("case " + i + " (" + s.targets.size() + " blocks): " + o.validation().errors());
                continue;
            }
            int manual = o.plan().manualSteps().size();
            totalManual += manual;
            for (Plan.PlanStep m : o.plan().manualSteps()) reasons.merge(m.reason(), 1, Integer::sum);
            if (manual == 0 && o.placed() == s.targets.size()) complete++;
            else partial++;
        }
        StringBuilder t = new StringBuilder();
        t.append(String.format("%n=== FUZZ SUMMARY (%d cases) ===%n", CASES));
        t.append(String.format("100%% placed, validator ok        : %d%n", complete));
        t.append(String.format("only justified MANUAL steps       : %d%n", partial));
        t.append(String.format("FAILED (validator rejected)       : %d%n", invalid));
        t.append(String.format("blocks planned in total           : %d%n", totalBlocks));
        t.append(String.format("manual blocks (all justified)     : %d   by reason %s%n", totalManual, reasons));
        t.append(String.format("temporary scaffold steps          : %d%n", totalTemps));
        t.append(String.format("average per structure             : %.1f temporary steps, %.1f total steps, %.1f peak scaffold blocks, %.1f stand changes%n",
            totalTemps / (double) CASES, totalSteps / (double) CASES, totalPeak / (double) CASES, totalChanges / (double) CASES));
        t.append(String.format("phase overrides / backtracks      : %d / %d%n", totalOverrides, totalBacktracks));
        t.append(String.format("planning time total / max (case %d): %d ms / %d ms%n", maxIdx, totalMs, maxMs));
        System.out.println(t);
        Files.createDirectories(Path.of("build"));
        Files.writeString(Path.of("build/fuzz-summary.txt"), t.toString());
        Files.writeString(Path.of("build/fuzz-failures.txt"), String.join("\n", failures));
        assertEquals(0, invalid, "validator rejected plans: " + failures.subList(0, Math.min(5, failures.size())));
        assertTrue(complete + partial == CASES);
    }
}
