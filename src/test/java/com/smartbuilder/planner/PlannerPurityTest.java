package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The planner package must not know Minecraft, Litematica, Fabric or any other SmartBuilder package (testable headless). */
class PlannerPurityTest {
    private static final String[] FORBIDDEN = {
        "net/minecraft", "net/fabricmc", "fi/dy/masa", "com/mojang", "org/spongepowered",
        "com/smartbuilder/log", "com/smartbuilder/materials", "com/smartbuilder/schematic", "com/smartbuilder/module",
        "com/smartbuilder/command", "com/smartbuilder/compare", "com/smartbuilder/report", "com/smartbuilder/SmartBuilder"
    };

    @Test
    void compiledPlannerClassesReferenceNoMinecraftOrAddonCode() throws IOException {
        Path dir = Path.of("build/classes/java/main/com/smartbuilder/planner");
        assertTrue(Files.isDirectory(dir), "compiled planner classes not found at " + dir.toAbsolutePath());
        List<String> problems = new ArrayList<>();
        int classes = 0;
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".class"))::iterator) {
                classes++;
                // class files keep every referenced class name as text in the constant pool, so a text search is enough
                String text = new String(Files.readAllBytes(f), StandardCharsets.ISO_8859_1);
                for (String bad : FORBIDDEN) {
                    if (text.contains(bad)) problems.add(dir.relativize(f) + " references " + bad);
                }
            }
        }
        assertTrue(classes > 15, "suspiciously few planner classes found: " + classes);
        assertTrue(problems.isEmpty(), "planner package leaks forbidden references: " + problems);
    }

    /** Stage 3: the click re-solver (reused by Stage 4) is pure Java too, so it is unit-tested with recorded eye positions. */
    @Test
    void compiledClickResolverReferencesNoMinecraftOrAddonCode() throws IOException {
        Path dir = Path.of("build/classes/java/main/com/smartbuilder/execute/solve");
        assertTrue(Files.isDirectory(dir), "compiled re-solver classes not found at " + dir.toAbsolutePath());
        List<String> problems = new ArrayList<>();
        int classes = 0;
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".class"))::iterator) {
                classes++;
                String text = new String(Files.readAllBytes(f), StandardCharsets.ISO_8859_1);
                for (String bad : FORBIDDEN) {
                    if (text.contains(bad)) problems.add(dir.relativize(f) + " references " + bad);
                }
            }
        }
        assertTrue(classes >= 5, "suspiciously few re-solver classes found: " + classes);
        assertTrue(problems.isEmpty(), "execute.solve leaks forbidden references: " + problems);
    }

    @Test
    void theScanActuallyDetectsAViolation() {
        // guard against a vacuous test: the detector must see a Minecraft name when one is present
        String sample = "xxnet/minecraft/block/Blockxx";
        assertTrue(java.util.Arrays.stream(FORBIDDEN).anyMatch(sample::contains));
        assertFalse(java.util.Arrays.stream(FORBIDDEN).anyMatch("com/smartbuilder/planner/Plan"::contains));
    }
}
