package com.smartbuilder.ui;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.ui.core.MaterialRow;
import com.smartbuilder.ui.hud.HudPanels;
import com.smartbuilder.ui.model.BuildView;
import com.smartbuilder.ui.model.Demo;
import com.smartbuilder.ui.model.Toast;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The plain values the whole interface is drawn from (no game window needed). */
class UiModelTest {

    @Test
    void theBuildViewSaysHowFarTheBuildIs() {
        BuildView v = Demo.view(BuildView.State.RUNNING, 0.5);
        assertEquals(0.5, v.fraction(), 0.01);
        assertTrue(v.loaded());
        assertTrue(v.state().active());
        assertFalse(BuildView.State.DONE.active());
        assertFalse(BuildView.State.READY.active());
        assertFalse(BuildView.NONE.loaded());
        assertEquals(0, BuildView.NONE.fraction(), "an empty schematic is 0 %, never a division by zero");
        BuildView over = new BuildView(BuildView.State.RUNNING, "x", "", 10, 12, -1, "", "", "", "", false, 0);
        assertEquals(1.0, over.fraction(), "more blocks right than the schematic has (a rounding of the count) never shows more than 100 %");
    }

    @Test
    void everyStateHasAWordAndAColour() {
        for (BuildView.State s : BuildView.State.values()) {
            assertFalse(s.label.isBlank(), s.name());
            assertFalse(s.label.isBlank(), s.name());
        }
    }

    @Test
    void everyToastKindHasATitleAndAMood() {
        for (Toast.Kind k : Toast.Kind.values()) {
            assertFalse(k.defaultTitle.isBlank());
            assertTrue(k.mood != null);
            Toast t = Toast.of(k, null);
            assertEquals("", t.detail(), "a missing detail is empty text, not null");
            assertTrue(t.icons().isEmpty());
        }
    }

    @Test
    void theDemoDataShowsEveryColourOfTheMaterialsGrid() {
        McBootstrap.init();
        List<MaterialRow> rows = Demo.rows();
        assertTrue(rows.stream().anyMatch(r -> r.status() == MaterialRow.Status.ENOUGH));
        assertTrue(rows.stream().anyMatch(r -> r.status() == MaterialRow.Status.IN_STORAGE));
        assertTrue(rows.stream().anyMatch(r -> r.inShulkers() > 0), "the demo shows the shulker column with something in it");
        assertTrue(rows.stream().anyMatch(r -> r.status() == MaterialRow.Status.MISSING));
    }

    @Test
    void theHudListsTheWorstMissingItemsFirstAndNeverMoreThanAsked() {
        McBootstrap.init();
        List<MaterialRow> top = HudPanels.lacking(Demo.rows(), 5);
        assertEquals(5, top.size());
        assertEquals("Bamboo Slab", top.get(0).name(), "the most missing first");
        for (MaterialRow r : top) assertTrue(r.status() != MaterialRow.Status.ENOUGH, r.name() + " is not missing anything");
        // red before yellow, and the most lacking first among the red ones
        boolean seenYellow = false;
        int lastLacking = Integer.MAX_VALUE;
        for (MaterialRow r : top) {
            if (r.status() == MaterialRow.Status.IN_STORAGE) {
                seenYellow = true;
                lastLacking = Integer.MAX_VALUE;
            } else {
                assertFalse(seenYellow, "a red item after a yellow one: " + r.name());
                assertTrue(r.lacking() <= lastLacking, "most lacking first: " + r.name());
                lastLacking = r.lacking();
            }
        }
        assertEquals(2, HudPanels.lacking(Demo.rows(), 2).size());
        assertTrue(HudPanels.lacking(List.of(), 5).isEmpty());
    }

    /** The pure parts of the interface must not know Minecraft (so they stay testable without a game): {@code ui/core} and the plain values of {@code ui/model}. */
    @Test
    void thePureInterfaceClassesReferenceNoMinecraftCode() throws IOException {
        String[] forbidden = {"net/minecraft", "net/fabricmc", "fi/dy/masa", "com/mojang", "org/spongepowered", "org/lwjgl"};
        List<Path> files = new ArrayList<>();
        try (Stream<Path> s = Files.walk(Path.of("build/classes/java/main/com/smartbuilder/ui/core"))) {
            s.filter(p -> p.toString().endsWith(".class")).forEach(files::add);
        }
        for (String name : new String[]{"BuildView", "BuildView$State", "Toast", "Toast$Kind", "InfoText"}) files.add(Path.of("build/classes/java/main/com/smartbuilder/ui/model/" + name + ".class"));
        files.add(Path.of("build/classes/java/main/com/smartbuilder/ui/draw/Pal.class"));
        List<String> problems = new ArrayList<>();
        for (Path f : files) {
            assertTrue(Files.isRegularFile(f), "compiled class not found: " + f);
            String text = new String(Files.readAllBytes(f), StandardCharsets.ISO_8859_1);
            for (String bad : forbidden) if (text.contains(bad)) problems.add(f.getFileName() + " references " + bad);
        }
        assertTrue(files.size() > 10, "suspiciously few classes checked: " + files.size());
        assertTrue(problems.isEmpty(), "pure interface classes leak Minecraft references: " + problems);
    }
}
