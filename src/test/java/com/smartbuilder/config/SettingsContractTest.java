package com.smartbuilder.config;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.ui.Chat;
import com.smartbuilder.ui.core.HudLayout.XAnchor;
import com.smartbuilder.ui.core.HudLayout.YAnchor;
import com.smartbuilder.ui.core.HudPlacements;
import net.minecraft.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The migration promise "same names, defaults and ranges" (MIGRATION.md section 2.1), written down as a table taken from the Meteor module this config replaced, and the
 * behaviour of the config file: only what differs from the default is written, a broken or out-of-range value never stops the game, a round trip changes nothing.
 */
class SettingsContractTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    @AfterEach
    void forget() {
        SbConfig.forget();
    }

    /** name -> default (as text), min, max, sliderMin, sliderMax (NaN = not a number setting). Every row is a setting of the old module. */
    private static final Object[][] OLD = {
        {"placements", "SELECTED_OR_ALL"}, {"ignore-blocks", "0 blocks"}, {"replace-rules", "0 rules"}, {"ignore-illegal-blocks", "On"},
        {"render-distance", "64", 8, 512, 8, 256}, {"max-outlines", "2000", 100, 50000, 100, 10000}, {"shape-mode", "LINES"},
        {"empty-color", "#00C8FF"}, {"wrong-block-color", "#FF3232"}, {"wrong-state-color", "#FFBE00"},
        {"plan-time-limit", "120", 10, 1200, 10, 600}, {"look-ahead", String.valueOf(PlannerConfig.Efficiency.defaults().window()), 1, 64, 1, 32},
        {"clear-area", "FULL"}, {"allow-break-wrong-blocks", "On"}, {"allow-break-containers-with-items", "Off"}, {"allow-pits", "On"},
        {"max-clear", String.valueOf(PlannerConfig.DEFAULT_MAX_CLEAR), 100, 200000, 100, 20000},
        {"verify-ticks", "20", 5, 200, 5, 100}, {"pause-on-focus-loss", "On"}, {"show-next-spot", "On"}, {"scaffold-blocks", "3 blocks"}, {"movement-trace", "Off"},
        {"pickup-drops", "On"}, {"pickup-detour", "3", 0, 12, 0, 8}, {"stuck-seconds", "120", 15, 1800, 15, 600},
        {"use-nearby-containers", "Off"}, {"nearby-container-radius", "16", 1, 64, 4, 48}, {"use-shulkers-in-inventory", "On"},
        {"restock-lookahead", "40", 10, 400, 10, 200}, {"restock-reserve-slots", "1", 0, 8, 0, 4},
        {"accent-color", "#80FF20"}, {"chat-messages", "OFF"},
        {"toasts", "On"}, {"toast-seconds", "5", 2, 20, 2, 12}, {"sounds", "On"}, {"sound-volume", "0.35", 0.0, 1.0, 0.0, 1.0},
    };

    @Test
    void everySettingOfTheOldModuleIsStillThereWithTheSameDefaultAndRanges() {
        SbConfig cfg = SbConfig.get();
        for (Object[] row : OLD) {
            String name = (String) row[0];
            Setting<?> s = cfg.find(name);
            assertNotNull(s, "setting " + name + " exists");
            assertEquals(row[1], s.defaultText(), "default of " + name);
            assertTrue(s.isDefault(), name + " starts at its default");
            if (row.length > 2) {
                if (s instanceof IntSetting i) {
                    assertEquals(((Number) row[2]).intValue(), i.min, name + " min");
                    assertEquals(((Number) row[3]).intValue(), i.max, name + " max");
                    assertEquals(((Number) row[4]).intValue(), i.sliderMin, name + " slider min");
                    assertEquals(((Number) row[5]).intValue(), i.sliderMax, name + " slider max");
                } else if (s instanceof DoubleSetting d) {
                    assertEquals(((Number) row[2]).doubleValue(), d.min, 1e-9, name + " min");
                    assertEquals(((Number) row[3]).doubleValue(), d.max, 1e-9, name + " max");
                    assertEquals(((Number) row[4]).doubleValue(), d.sliderMin, 1e-9, name + " slider min");
                    assertEquals(((Number) row[5]).doubleValue(), d.sliderMax, 1e-9, name + " slider max");
                } else {
                    throw new AssertionError(name + " is not a number setting");
                }
            }
        }
    }

    @Test
    void thePlannerCostsKeepTheirDefaultsAndRanges() {
        SbConfig cfg = SbConfig.get();
        PlannerConfig.Efficiency e = PlannerConfig.Efficiency.defaults();
        Object[][] costs = {{"cost-new-scaffold", e.newTemp(), 100.0}, {"cost-pillar-down", e.descend(), 100.0}, {"cost-new-spot", e.stand(), 50.0}, {"cost-height-change", e.height(), 50.0},
            {"cost-walk", e.walk(), 10.0}, {"cost-out-of-order", e.order(), 10.0}, {"cost-turn", e.turn(), 0.5}};
        for (Object[] c : costs) {
            DoubleSetting d = (DoubleSetting) cfg.find((String) c[0]);
            assertNotNull(d, (String) c[0]);
            assertEquals((double) c[1], d.defaultValue(), 1e-9, c[0] + " default");
            assertEquals(0.0, d.min, 1e-9);
            assertEquals((double) c[2], d.sliderMax, 1e-9, c[0] + " slider");
        }
        DoubleSetting reach = (DoubleSetting) cfg.find("reach-margin");
        assertEquals(PlannerConfig.DEFAULT_REACH_MARGIN, reach.defaultValue(), 1e-9);
        assertEquals(1.5, reach.max, 1e-9);
    }

    @Test
    void baritoneIsGoneAndTheOneDebugSwitchIsOffByDefaultLikeTheModuleWas() {
        SbConfig cfg = SbConfig.get();
        assertNull(cfg.find("use-baritone-if-present"));
        assertNull(cfg.find("baritone-min-distance"));
        assertFalse(cfg.debugRender.get(), "the outlines were off by default (the module was)");
        assertEquals(Chat.Mode.OFF, cfg.chatMessages.get());
    }

    @Test
    void settingNamesAreUniqueAndEverySettingIsDescribed() {
        Set<String> names = new HashSet<>();
        for (Setting<?> s : SbConfig.get().all()) {
            assertTrue(names.add(s.name), "unique " + s.name);
            assertFalse(s.description.isBlank(), s.name + " has a description");
            assertFalse(s.label().isBlank());
            assertTrue(SbConfig.get().groups().containsKey(s.group));
        }
        assertEquals(55, names.size(), "54 existing settings plus scaffold-reserve");
        assertEquals(4, SbConfig.get().scaffoldReserve.defaultValue());
        assertEquals(0, SbConfig.get().scaffoldReserve.min);
        assertEquals(64, SbConfig.get().scaffoldReserve.max);
    }

    @Test
    void valuesAreRepairedIntoTheirRange() {
        SbConfig cfg = SbConfig.get();
        cfg.stuckSeconds.set(5);
        assertEquals(15, cfg.stuckSeconds.get());
        cfg.stuckSeconds.set(99999);
        assertEquals(1800, cfg.stuckSeconds.get());
        cfg.soundVolume.set(7.0);
        assertEquals(1.0, cfg.soundVolume.get(), 1e-9);
        cfg.soundVolume.set(0.1234567);
        assertEquals(0.123, cfg.soundVolume.get(), 1e-9, "three decimals");
        assertFalse(cfg.find("sound-volume").loadJson(new com.google.gson.JsonPrimitive("loud")), "text is not a number");
        assertEquals(0.123, cfg.soundVolume.get(), 1e-9, "an unusable value changes nothing");
    }

    @Test
    void anOldMeteorStyleValueIsStillRead() {
        SbConfig cfg = SbConfig.get();
        assertTrue(cfg.find("shape-mode").loadJson(new com.google.gson.JsonPrimitive("Both")), "enum names ignore the case");
        assertEquals(ShapeMode.BOTH, cfg.shapeMode.get());
        assertTrue(cfg.find("toasts").loadJson(new com.google.gson.JsonPrimitive(0)), "a boolean stored as 0 / 1");
        assertFalse(cfg.toasts.get());
        assertFalse(cfg.find("clear-area").loadJson(new com.google.gson.JsonPrimitive("EVERYTHING")), "an unknown choice is refused");
        assertEquals(PlannerConfig.ClearMode.FULL, cfg.clearArea.get());
    }

    @Test
    void blockListsKnowBlocksByIdAndDropWhatTheGameDoesNotKnow() {
        SbConfig cfg = SbConfig.get();
        assertEquals(List.of(Blocks.DIRT, Blocks.COBBLESTONE, Blocks.NETHERRACK), cfg.scaffoldBlocks.get());
        assertTrue(cfg.find("scaffold-blocks").loadJson(JsonParser.parseString("[\"minecraft:stone\", \"nomod:nothing\", \"minecraft:air\", \"minecraft:stone\"]")));
        assertEquals(List.of(Blocks.STONE), cfg.scaffoldBlocks.get(), "unknown ids, air and repeats are dropped");
        assertEquals(List.of("minecraft:stone"), cfg.scaffoldBlocks.ids());
        cfg.scaffoldBlocks.reset();
        assertTrue(cfg.scaffoldBlocks.isDefault());
    }

    // ------------------------------------------------------------------------------------------------ the file

    @Test
    void onlyWhatDiffersFromTheDefaultIsWritten(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("config").resolve("smartbuilder.json");
        SbConfig cfg = SbConfig.forFile(file);
        cfg.stuckSeconds.set(300);
        cfg.debugRender.set(true);
        cfg.accentColor.set(new Rgba(1, 2, 3, 255));
        cfg.saveNow();
        JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        JsonObject settings = root.getAsJsonObject("settings");
        assertEquals(Set.of("stuck-seconds", "debug-render", "accent-color"), settings.keySet());
        assertEquals(300, settings.get("stuck-seconds").getAsInt());
        assertTrue(root.getAsJsonObject("hud").keySet().isEmpty(), "the default layout is not written");
    }

    @Test
    void aSaveAndALoadChangeNothing(@TempDir Path dir) {
        Path file = dir.resolve("smartbuilder.json");
        SbConfig a = SbConfig.forFile(file);
        a.stuckSeconds.set(300);
        a.clearArea.set(PlannerConfig.ClearMode.IN_THE_WAY);
        a.soundVolume.set(0.5);
        a.emptyColor.set(new Rgba(10, 20, 30, 255));
        a.scaffoldBlocks.set(List.of(Blocks.STONE, Blocks.SAND));
        a.replaceRules.set(List.of("minecraft:cobblestone -> minecraft:stone"));
        a.hud().set(HudPlacements.Id.INFO, new HudPlacements.Placement(XAnchor.LEFT, YAnchor.BOTTOM, 12, 30, 3, false, false));
        a.saveNow();

        SbConfig b = SbConfig.forFile(file);
        assertEquals(300, b.stuckSeconds.get());
        assertEquals(PlannerConfig.ClearMode.IN_THE_WAY, b.clearArea.get());
        assertEquals(0.5, b.soundVolume.get(), 1e-9);
        assertEquals(new Rgba(10, 20, 30, 255), b.emptyColor.get());
        assertEquals(List.of(Blocks.STONE, Blocks.SAND), b.scaffoldBlocks.get());
        assertEquals(List.of("minecraft:cobblestone -> minecraft:stone"), b.replaceRules.get());
        assertEquals(new HudPlacements.Placement(XAnchor.LEFT, YAnchor.BOTTOM, 12, 30, 3, false, false), b.hud().get(HudPlacements.Id.INFO));
        assertTrue(b.debugRender.isDefault());
    }

    @Test
    void aBrokenFileNeverStopsTheGameAndIsKeptAside(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("smartbuilder.json");
        Files.writeString(file, "{ this is not json");
        SbConfig cfg = SbConfig.forFile(file);
        assertTrue(cfg.stuckSeconds.isDefault(), "the defaults are used");
        assertTrue(Files.exists(dir.resolve("smartbuilder.json.broken")), "the broken file is kept");
    }

    @Test
    void unusableValuesInAGoodFileAreSkippedOneByOne(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("smartbuilder.json");
        Files.writeString(file, "{\"settings\":{\"stuck-seconds\":\"many\",\"verify-ticks\":50,\"no-such-setting\":1,\"clear-area\":\"OFF\"},"
            + "\"hud\":{\"progress\":{\"anchorX\":\"MIDDLE\"},\"info\":{\"scale\":2,\"visible\":false}}}");
        SbConfig cfg = SbConfig.forFile(file);
        assertTrue(cfg.stuckSeconds.isDefault(), "text where a number belongs is ignored");
        assertEquals(50, ((IntSetting) cfg.find("verify-ticks")).get());
        assertEquals(PlannerConfig.ClearMode.OFF, cfg.clearArea.get());
        assertEquals(HudPlacements.defaultFor(HudPlacements.Id.PROGRESS), cfg.hud().get(HudPlacements.Id.PROGRESS), "a layout that cannot be read stays the default");
        assertEquals(2, cfg.hud().get(HudPlacements.Id.INFO).scale());
        assertFalse(cfg.hud().get(HudPlacements.Id.INFO).visible());
    }

    @Test
    void settingsOfTheRemovedInWorldPanelStillLoadAndAreDroppedOnTheNextSave(@TempDir Path dir) throws IOException {
        // Stage 8 Part 0 removed the floating panel above the schematic. An older smartbuilder.json (or one migrated from Meteor) may still carry its four settings.
        Path file = dir.resolve("smartbuilder.json");
        Files.writeString(file, "{\"version\":1,\"settings\":{\"world-display\":false,\"world-display-height\":5.5,\"world-display-distance\":64,"
            + "\"world-display-size\":2,\"stuck-seconds\":300}}");
        SbConfig cfg = SbConfig.forFile(file);
        assertEquals(300, cfg.stuckSeconds.get(), "the settings that still exist load as before");
        assertNull(cfg.find("world-display"), "the removed settings are no longer settings");
        assertFalse(Files.exists(dir.resolve("smartbuilder.json.broken")), "an old file is not a broken file");
        cfg.saveNow();
        String saved = Files.readString(file);
        assertFalse(saved.contains("world-display"), "the next save leaves the removed keys out: " + saved);
        assertTrue(saved.contains("stuck-seconds"));
    }

    @Test
    void theFilterHookRunsWhenAGlobalRuleChanges() {
        SbConfig cfg = SbConfig.get();
        long before = com.smartbuilder.filter.FilteredTargets.version();
        cfg.ignoreBlocks.set(List.of(Blocks.DIRT));
        assertTrue(com.smartbuilder.filter.FilteredTargets.version() > before, "the cached filters notice the change");
    }
}
