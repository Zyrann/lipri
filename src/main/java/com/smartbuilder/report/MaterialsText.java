package com.smartbuilder.report;

import com.smartbuilder.materials.MaterialReport;
import com.smartbuilder.materials.MaterialReport.Line;
import com.smartbuilder.materials.MaterialReport.ManualEntry;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Text for {@code /sb materials}: chat lines, and the full table written to {@code materials-<timestamp>.txt}. */
public final class MaterialsText {
    private MaterialsText() {
    }

    /** Totals over all lines. */
    public record Totals(int itemKinds, int missingKinds, int missingItems, int neededItems) {
    }

    public static Totals totals(List<Line> lines) {
        int missingKinds = 0, missingItems = 0, neededItems = 0;
        for (Line line : lines) {
            neededItems += line.needed();
            missingItems += line.missing();
            if (line.missing() > 0) missingKinds++;
        }
        return new Totals(lines.size(), missingKinds, missingItems, neededItems);
    }

    public static String itemName(Item item) {
        return item.getName().getString();
    }

    /** "Cobblestone: need 62, have 40, missing 22" */
    public static String lineText(Line line) {
        return itemName(line.item()) + ": need " + line.needed() + ", have " + line.have()
            + (line.inSources() > 0 ? ", in containers " + line.inSources() : "")
            + (line.missing() > 0 ? ", MISSING " + line.missing() + (line.inSources() > 0 ? " (not in your inventory or any container the builder knows)" : "")
                : line.toFetch() > 0 ? ", ok (" + line.toFetch() + " are fetched from the containers when needed)" : ", ok");
    }

    /** "Fire (minecraft:fire) x2: no item form ... - first at 1,2,3" */
    public static String manualText(ManualEntry entry) {
        return entry.blockId() + " x" + entry.count() + ": " + entry.reason()
            + " - first at " + entry.example().getX() + "," + entry.example().getY() + "," + entry.example().getZ();
    }

    public static List<String> summaryLines(MaterialReport report, List<Line> lines) {
        return summaryLines(report, lines, 0);
    }

    /** @param unknownSources containers the builder has never looked into: the list is not final until they were opened (they are, when the build starts) */
    public static List<String> summaryLines(MaterialReport report, List<Line> lines, int unknownSources) {
        Totals totals = totals(lines);
        List<String> out = new ArrayList<>();
        out.add("Blocks counted: " + report.blocksCounted() + ", item kinds needed: " + totals.itemKinds()
            + ", items needed in total: " + totals.neededItems());
        boolean fetch = false;
        for (Line l : lines) if (l.toFetch() > 0) fetch = true;
        if (totals.missingKinds() == 0) {
            out.add(fetch ? "You have everything needed: what is not in your inventory is in containers (the build fetches it)."
                : "You have everything needed (in your inventory and off hand).");
        } else {
            out.add("MISSING EVERYWHERE: " + totals.missingItems() + " items in " + totals.missingKinds() + " kinds (not in your inventory, nor in any container the builder knows).");
        }
        if (unknownSources > 0) {
            out.add(unknownSources + " container(s) have not been looked into yet: they are opened when the build starts, and only then is this list exact (/sb source list shows them).");
        }
        if (report.manualBlockCount() > 0) {
            out.add("NEEDS MANUAL: " + report.manualBlockCount() + " blocks cannot be made from an item (listed below).");
        }
        if (report.laterStageBlockCount() > 0) {
            out.add("LATER STAGE: " + report.laterStageBlockCount() + " block(s) are placed, but a detail of them is not built yet (listed below).");
        }
        return out;
    }

    /** Full table for the file: every needed item with its id, then the manual list. */
    public static Path writeMaterialsFile(Path dir, MaterialReport report, List<Line> lines) throws IOException {
        return writeMaterialsFile(dir, report, lines, List.of());
    }

    public static Path writeMaterialsFile(Path dir, MaterialReport report, List<Line> lines, List<String> scaffold) throws IOException {
        Files.createDirectories(dir);
        Path file = com.smartbuilder.log.SmartBuilderFiles.uniqueFile(dir, "materials", ".txt");
        try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            out.write("# SmartBuilder materials: needed vs loose inventory, carried shulker boxes and known containers\n");
            for (String summary : summaryLines(report, lines)) out.write("# " + summary + "\n");
            for (String line : scaffold) out.write("# " + line + "\n");
            out.write("# columns: item id | display name | needed | loose | missing | carried shulkers | known containers\n");
            for (Line line : lines) {
                out.write(Registries.ITEM.getId(line.item()) + " | " + itemName(line.item()) + " | "
                    + line.needed() + " | " + line.have() + " | " + line.missing() + " | " + line.inShulkers() + " | " + line.inContainers() + "\n");
            }
            if (!report.manualEntries().isEmpty()) {
                out.write("\n# NEEDS MANUAL (no item can build these):\n");
                for (ManualEntry entry : report.manualEntries()) out.write(manualText(entry) + "\n");
            }
            if (!report.laterStageEntries().isEmpty()) {
                out.write("\n# LATER STAGE (the block is placed, this detail is not built yet):\n");
                for (ManualEntry entry : report.laterStageEntries()) out.write(manualText(entry) + "\n");
            }
        }
        return file;
    }
}
