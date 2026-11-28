package com.smartbuilder.filter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Loads and saves the rules of one schematic: {@code <game dir>/smartbuilder/filters/<schematic>.json} (for the owner:
 * {@code ...\instances\1.21.1\minecraft\smartbuilder\filters\}). The file name is the schematic's name with everything Windows does not
 * allow in a file name replaced by an underscore. Zero Minecraft imports.
 */
public final class FilterStore {
    private FilterStore() {
    }

    /** "NEW AUTO BREWER" -> "NEW AUTO BREWER"; "a/b:c" -> "a_b_c". */
    public static String fileSafe(String schematic) {
        String s = schematic == null || schematic.isBlank() ? "schematic" : schematic.trim();
        s = s.replaceAll("[\\\\/:*?\"<>|]", "_");
        return s.length() > 100 ? s.substring(0, 100) : s;
    }

    public static Path fileFor(Path filtersDir, String schematic) {
        return filtersDir.resolve(fileSafe(schematic) + ".json");
    }

    /** The saved rules of this schematic; an empty set when there is no file. A damaged file is an error with a plain message. */
    public static FilterRules load(Path filtersDir, String schematic) throws IOException {
        Path file = fileFor(filtersDir, schematic);
        if (!Files.isRegularFile(file)) return new FilterRules();
        try {
            return FilterRules.fromJson(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw new IOException("the filters file " + file + " cannot be read: " + e.getMessage() + " (fix it or delete it)");
        }
    }

    /** Writes the rules (creating the folder); an empty set deletes the file, so no empty files pile up. */
    public static void save(Path filtersDir, String schematic, FilterRules rules) throws IOException {
        Path file = fileFor(filtersDir, schematic);
        if (rules.isEmpty()) {
            Files.deleteIfExists(file);
            return;
        }
        Files.createDirectories(filtersDir);
        Files.writeString(file, rules.toJson(schematic), StandardCharsets.UTF_8);
    }
}
