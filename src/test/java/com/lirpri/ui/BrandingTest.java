package com.lirpri.ui;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

class BrandingTest {
    private static final Pattern LEGACY_NAME = Pattern.compile("smart ?builder", Pattern.CASE_INSENSITIVE);

    @Test
    void productionSourcesAndTextResourcesUseCurrentBranding() throws IOException {
        List<String> hits = new ArrayList<>();
        try (var files = Files.walk(Path.of("src/main"))) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String name = file.getFileName().toString();
                if (name.equals("MeteorMigration.java") || name.equals("StorageFormat.java")
                    || name.matches("(?i)changelog\\.[^.]+") || name.endsWith(".png")) continue;

                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    if (LEGACY_NAME.matcher(lines.get(i)).find()) hits.add(file + ":" + (i + 1));
                }
            }
        }
        assertTrue(hits.isEmpty(), () -> "Legacy branding in " + String.join(", ", hits));
    }

    @Test
    void keybindCategoryAndModListUseTheLipriName() throws IOException {
        Path main = Path.of("src/main");
        String lang = Files.readString(main.resolve("resources/assets/lirpri/lang/en_us.json"));
        String metadata = Files.readString(main.resolve("resources/fabric.mod.json"));
        assertTrue(lang.contains("\"key.categories.lirpri\": \"Lipri\""));
        assertTrue(metadata.contains("\"name\": \"Lipri\""));
        assertTrue(metadata.contains("\"icon\": \"assets/lipri/icon.png\""));
    }
}
