package com.smartbuilder.planner;

import com.smartbuilder.planner.io.Json;
import com.smartbuilder.planner.io.PlanFileMain;
import com.smartbuilder.planner.io.PlanInputFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The planner-input file: JSON reader/writer round trips, and the whole planFile path on a small scene. */
class PlanFileTest {
    private static final char BS = (char) 92; // a backslash, spelled out so no source-level escaping can go wrong

    @Test
    void jsonParsesAndEscapes() {
        String text = "{\"a\":[1,2.5,-3e2,true,false,null,\"x" + BS + "n" + BS + "\"y" + BS + "\"" + BS + "u0041\"],\"b\":{}}";
        Map<String, Object> m = Json.obj(Json.parse(text));
        List<Object> a = Json.arr(m.get("a"));
        assertEquals(1L, a.get(0));
        assertEquals(2.5, (Double) a.get(1));
        assertEquals(-300.0, (Double) a.get(2));
        assertEquals(Boolean.TRUE, a.get(3));
        assertEquals(null, a.get(5));
        assertEquals("x\n\"y\"A", a.get(6));
        StringBuilder b = new StringBuilder();
        Json.quote(b, "q\"" + BS + "\n");
        assertEquals("\"q" + BS + "\"" + BS + BS + BS + "n\"", b.toString());
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\":}"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("[1,2] x"));
    }

    /** A small room with a torch, a chest, a slab and an observer, on flat ground, as an export file would describe it. */
    static PlanInputFile.Data sample() {
        List<BlockRules> rules = new ArrayList<>();
        rules.add(BlockRules.AIR);
        rules.add(BlockRules.solid());
        rules.add(BlockRules.floorAttached(Phase.POWER));
        rules.add(BlockRules.solid().withPhase(Phase.COMPONENTS).withInteractive(true));
        rules.add(BlockRules.topSlab());
        rules.add(BlockRules.solid().withPhase(Phase.OBSERVERS).withRequiredLook(Face.DOWN));
        List<String> states = List.of("minecraft:air", "minecraft:stone", "minecraft:torch", "minecraft:chest", "minecraft:stone_slab[type=top]", "minecraft:observer[facing=up]");
        List<int[]> t = new ArrayList<>();
        for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) t.add(new int[]{x, 0, z, 1, 1});
        for (int i = 0; i < 5; i++) { t.add(new int[]{i, 1, 0, 1, 1}); t.add(new int[]{i, 1, 4, 1, 1}); }
        t.add(new int[]{2, 1, 2, 2, 2});
        t.add(new int[]{1, 1, 1, 3, 3});
        t.add(new int[]{3, 1, 1, 4, 4});
        t.add(new int[]{0, 2, 0, 5, 5});
        int[] targets = new int[t.size() * 5];
        for (int i = 0; i < t.size(); i++) System.arraycopy(t.get(i), 0, targets, i * 5, 5);
        List<int[]> w = new ArrayList<>();
        for (int x = -8; x < 12; x++) for (int z = -8; z < 12; z++) w.add(new int[]{x, -1, z, 1, 1});
        int[] world = new int[w.size() * 5];
        for (int i = 0; i < w.size(); i++) System.arraycopy(w.get(i), 0, world, i * 5, 5);
        return new PlanInputFile.Data("sample room", new Pos(-2, 0, 2), states, rules, targets, world);
    }

    @Test
    void fileRoundTripKeepsEverything() {
        PlanInputFile.Data d = sample();
        PlanInputFile.Data back = PlanInputFile.read(PlanInputFile.write(d));
        assertEquals(d.name(), back.name());
        assertEquals(d.player(), back.player());
        assertEquals(d.states(), back.states());
        assertEquals(d.rules(), back.rules());
        assertTrue(java.util.Arrays.equals(d.targets(), back.targets()));
        assertTrue(java.util.Arrays.equals(d.world(), back.world()));
    }

    @Test
    void rejectsWrongFiles() {
        assertThrows(IllegalArgumentException.class, () -> PlanInputFile.read("{\"format\":\"something else\"}"));
        String ok = PlanInputFile.write(sample());
        assertThrows(IllegalArgumentException.class, () -> PlanInputFile.read(ok.replace("\"version\": 1", "\"version\": 99")));
    }

    @Test
    void planFileMainWritesPlanAndSteps(@TempDir Path dir) throws Exception {
        Path in = dir.resolve("room.json");
        Files.writeString(in, PlanInputFile.write(sample()));
        // also keep a copy so the Gradle task can be tried without the game:  gradlew planFile -Pfile=build/sample-export.json
        Files.createDirectories(Path.of("build"));
        Files.writeString(Path.of("build/sample-export.json"), PlanInputFile.write(sample()));
        Path out = dir.resolve("out");
        PlanFileMain.main(new String[]{in.toString(), out.toString(), "30000"});
        Path summary = out.resolve("plan-sample_room.txt");
        Path steps = out.resolve("plan-sample_room-steps.txt");
        assertTrue(Files.isRegularFile(summary));
        assertTrue(Files.isRegularFile(steps));
        String text = Files.readString(summary);
        assertTrue(text.contains("independent validator   : OK"), text);
        assertTrue(text.contains("MANUAL blocks: none"), text);
        assertTrue(Files.readString(steps).contains("PLACE 2,1,2 minecraft:torch"));
    }

    @Test
    void fileSceneIsPlannedAndValidated() {
        PlanInput in = sample().toPlanInput(PlannerConfig.defaults().withMaxMillis(30_000));
        Plan plan = new Planner(in).plan();
        assertEquals(0, plan.manualSteps().size(), plan.manualSteps().toString());
        assertTrue(com.smartbuilder.planner.validate.PlanValidator.validate(in, plan).ok());
    }

    @Test
    void summaryShowsRootsFirstAndGroupsBlockedBlocks() {
        Scene s = new Scene().player(-3, 0, 0).config(PlannerConfig.defaults().withMaxMillis(60_000).withAllowPits(false));
        s.layers(0, 0, 0, "U", "T");
        Scene.Outcome o = s.run();
        String text = com.smartbuilder.planner.io.PlanText.summary("roots", "", o.plan(), o.validation(), id -> "state" + id);
        assertTrue(text.contains("ROOT problems"), text);
        assertTrue(text.contains("#1  0,0,0"), text);
        assertTrue(text.contains("ORIENTATION_IMPOSSIBLE"), text);
        assertTrue(text.contains("Blocked by root #1 (0,0,0)"), text);
        assertTrue(text.indexOf("ROOT problems") < text.indexOf("Blocked by root #1"), text);
    }
}
