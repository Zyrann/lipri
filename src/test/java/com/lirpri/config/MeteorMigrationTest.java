package com.lirpri.config;

import com.lirpri.McBootstrap;
import com.lirpri.planner.PlannerConfig;
import com.lirpri.ui.core.HudLayout.XAnchor;
import com.lirpri.ui.core.HudLayout.YAnchor;
import com.lirpri.ui.core.HudPlacements;
import com.lirpri.ui.hud.HudStyle;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtString;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The one-time copy of the owner's Meteor settings (files built exactly the way Meteor 0.5.8 writes them: see {@link MeteorMigration}). */
class MeteorMigrationTest {
    private static final String METEOR_MODULE = "smart-builder";
    private static final String METEOR_HUD = METEOR_MODULE.replace("-", "");

    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    @AfterEach
    void forget() {
        SbConfig.forget();
    }

    // ---- Meteor 0.5.8's file shapes
    private static NbtCompound setting(String name) {
        NbtCompound c = new NbtCompound();
        c.putString("name", name);
        return c;
    }

    private static NbtCompound intSetting(String name, int v) {
        NbtCompound c = setting(name);
        c.putInt("value", v);
        return c;
    }

    private static NbtCompound boolSetting(String name, boolean v) {
        NbtCompound c = setting(name);
        c.putBoolean("value", v);
        return c;
    }

    private static NbtCompound stringSetting(String name, String v) {
        NbtCompound c = setting(name);
        c.putString("value", v);
        return c;
    }

    private static NbtCompound settingsOf(NbtCompound... settings) {
        NbtList list = new NbtList();
        for (NbtCompound s : settings) list.add(s);
        NbtCompound group = new NbtCompound();
        group.putString("name", "General");
        group.put("settings", list);
        NbtList groups = new NbtList();
        groups.add(group);
        NbtCompound root = new NbtCompound();
        root.put("groups", groups);
        return root;
    }

    private static NbtCompound module(boolean active, NbtCompound... settings) {
        NbtCompound m = new NbtCompound();
        m.putString("name", METEOR_MODULE);
        m.putBoolean("active", active);
        m.put("settings", settingsOf(settings));
        return m;
    }

    private static NbtCompound element(String name, boolean active, String ax, String ay, int x, int y, NbtCompound... settings) {
        NbtCompound e = new NbtCompound();
        e.putString("name", name);
        e.putBoolean("active", active);
        e.put("settings", settingsOf(settings));
        NbtCompound box = new NbtCompound();
        box.putString("x-anchor", ax);
        box.putString("y-anchor", ay);
        box.putInt("x", x);
        box.putInt("y", y);
        e.put("box", box);
        return e;
    }

    /** Meteor 0.5.8 writes its files as PLAIN NBT (checked on the owner's real files). */
    private static void write(Path dir, String file, NbtCompound root) throws IOException {
        Files.createDirectories(dir);
        NbtIo.write(root, dir.resolve(file));
    }

    private static NbtCompound modules(NbtCompound... mods) {
        NbtList l = new NbtList();
        for (NbtCompound m : mods) l.add(m);
        NbtCompound root = new NbtCompound();
        root.put("modules", l);
        return root;
    }

    @Test
    void theSettingsOfTheLirpriModuleAreCopied(@TempDir Path game) throws IOException {
        NbtCompound blocks = setting("scaffold-blocks");
        NbtList ids = new NbtList();
        ids.add(NbtString.of("minecraft:stone"));
        ids.add(NbtString.of("minecraft:sand"));
        blocks.put("value", ids);
        NbtCompound color = setting("accent-color");
        NbtCompound rgb = new NbtCompound();
        rgb.putInt("r", 45);
        rgb.putInt("g", 212);
        rgb.putInt("b", 191);
        rgb.putInt("a", 255);
        rgb.putBoolean("rainbow", false);
        color.put("value", rgb);
        NbtCompound other = new NbtCompound(); // another module's settings must not be touched
        other.putString("name", "fullbright");
        other.putBoolean("active", true);
        other.put("settings", settingsOf(intSetting("stuck-seconds", 7)));
        write(game.resolve("meteor-client"), "modules.nbt", modules(other, module(true, intSetting("stuck-seconds", 300), boolSetting("toasts", false), stringSetting("clear-area", "IN_THE_WAY"),
            stringSetting("shape-mode", "Both"), blocks, color, boolSetting("use-baritone-if-present", true), intSetting("baritone-min-distance", 99))));

        SbConfig cfg = SbConfig.forFile(null);
        assertNotNull(MeteorMigration.run(cfg, game));
        assertEquals(300, cfg.stuckSeconds.get());
        assertFalse(cfg.toasts.get());
        assertEquals(PlannerConfig.ClearMode.IN_THE_WAY, cfg.clearArea.get());
        assertEquals(ShapeMode.BOTH, cfg.shapeMode.get());
        assertEquals(List.of(Blocks.STONE, Blocks.SAND), cfg.scaffoldBlocks.get());
        assertEquals(new Rgba(45, 212, 191, 255), cfg.accentColor.get());
        assertTrue(cfg.debugRender.get(), "the module was on and the (default-on) setting was never changed: the outlines were on");
    }

    @Test
    void theOutlinesWereOnlyOnWhenTheModuleAndTheSettingWereBothOn(@TempDir Path game) throws IOException {
        write(game.resolve("meteor-client"), "modules.nbt", modules(module(false, intSetting("stuck-seconds", 60))));
        SbConfig a = SbConfig.forFile(null);
        MeteorMigration.run(a, game);
        assertFalse(a.debugRender.get(), "the module was off");
        assertEquals(60, a.stuckSeconds.get());

        write(game.resolve("meteor-client"), "modules.nbt", modules(module(true, boolSetting("debug-render", false))));
        SbConfig b = SbConfig.forFile(null);
        MeteorMigration.run(b, game);
        assertFalse(b.debugRender.get(), "the module was on but the setting was switched off");
    }

    @Test
    void theHudLayoutIsCopiedInGuiPixels(@TempDir Path game) throws IOException {
        NbtList elements = new NbtList();
        elements.add(element(METEOR_HUD, true, "Right", "Top", -8, 120, intSetting("scale", 2), stringSetting("style", "MINIMAL"), boolSetting("hide-when-no-build", false)));
        elements.add(element(METEOR_HUD + "-info", true, "Right", "Top", -8, 400, boolSetting("stack-under-previous", false), intSetting("missing-items", 3)));
        elements.add(element(METEOR_HUD + "-collect", false, "Left", "Bottom", 30, -60, intSetting("max-rows", 9)));
        NbtCompound hud = new NbtCompound();
        hud.putInt("__version__", 1);
        hud.putBoolean("active", true);
        hud.put("elements", elements);
        write(game.resolve("meteor-client"), "hud.nbt", hud);
        uiPrefs(game, "hudAdded=true\nhudLayout=2\n");

        SbConfig cfg = SbConfig.forFile(null);
        assertNotNull(MeteorMigration.run(cfg, game));
        // (no game window in a unit test: the GUI scale is taken as 2)
        assertEquals(new HudPlacements.Placement(XAnchor.RIGHT, YAnchor.TOP, 4, 60, 2, true, false), cfg.hud().get(HudPlacements.Id.PROGRESS));
        assertEquals(new HudPlacements.Placement(XAnchor.RIGHT, YAnchor.TOP, 4, 200, 1, true, false), cfg.hud().get(HudPlacements.Id.INFO));
        assertEquals(new HudPlacements.Placement(XAnchor.LEFT, YAnchor.BOTTOM, 15, 30, 1, false, true), cfg.hud().get(HudPlacements.Id.COLLECT));
        assertEquals(HudStyle.MINIMAL, cfg.hudStyle.get());
        assertFalse(cfg.hudHideWhenNoBuild.get());
        assertEquals(3, cfg.hudMissingItems.get());
        assertEquals(9, cfg.hudCollectRows.get());
    }

    private static void uiPrefs(Path game, String text) throws IOException {
        Files.createDirectories(game.resolve("Lirpri"));
        Files.writeString(game.resolve("Lirpri").resolve("ui.properties"), text);
    }

    private static NbtCompound hudWith(NbtCompound... elements) {
        NbtList list = new NbtList();
        for (NbtCompound e : elements) list.add(e);
        NbtCompound hud = new NbtCompound();
        hud.putInt("__version__", 1);
        hud.putBoolean("active", true);
        hud.put("elements", list);
        return hud;
    }

    @Test
    void theFirstInterfaceVersionsSinglePanelBecomesTheDefaultStackLikeTheOldCodeDid(@TempDir Path game) throws IOException {
        // the owner's real files: hud.nbt has the one old panel at the top left, ui.properties has hudAdded=true and NO hudLayout
        write(game.resolve("meteor-client"), "hud.nbt", hudWith(element(METEOR_HUD, true, "Left", "Top", 4, 40)));
        uiPrefs(game, "hudAdded=true\nmaterialsSort=MISSING_FIRST\n");
        SbConfig cfg = SbConfig.forFile(null);
        assertNull(MeteorMigration.run(cfg, game), "nothing to carry over");
        assertTrue(cfg.hud().isDefault(), "the default stack at the top right, everything shown");
    }

    @Test
    void aPlayerWhoRemovedEveryPanelNeverGetsThemBack(@TempDir Path game) throws IOException {
        write(game.resolve("meteor-client"), "hud.nbt", hudWith());
        uiPrefs(game, "hudAdded=true\nhudLayout=2\n");
        SbConfig cfg = SbConfig.forFile(null);
        MeteorMigration.run(cfg, game);
        for (HudPlacements.Id id : HudPlacements.Id.values()) assertFalse(cfg.hud().get(id).visible(), id + " stays away");
    }

    @Test
    void nothingToCopyIsNotAnError(@TempDir Path game) {
        SbConfig cfg = SbConfig.forFile(null);
        assertNull(MeteorMigration.run(cfg, game), "no meteor-client folder");
        assertTrue(cfg.stuckSeconds.isDefault());
    }

    @Test
    void aDamagedMeteorFileIsLoggedAndIgnored(@TempDir Path game) throws IOException {
        Files.createDirectories(game.resolve("meteor-client"));
        Files.writeString(game.resolve("meteor-client").resolve("modules.nbt"), "not nbt at all");
        SbConfig cfg = SbConfig.forFile(null);
        assertNull(MeteorMigration.run(cfg, game));
        assertTrue(cfg.stuckSeconds.isDefault());
    }

    @Test
    void theMeteorFilesAreOnlyReadNeverChanged(@TempDir Path game) throws IOException {
        write(game.resolve("meteor-client"), "modules.nbt", modules(module(true, intSetting("stuck-seconds", 300))));
        byte[] before = Files.readAllBytes(game.resolve("meteor-client").resolve("modules.nbt"));
        MeteorMigration.run(SbConfig.forFile(null), game);
        assertTrue(java.util.Arrays.equals(before, Files.readAllBytes(game.resolve("meteor-client").resolve("modules.nbt"))), "byte for byte the same");
    }

    @Test
    void aGzipCompressedFileIsReadToo(@TempDir Path game) throws IOException {
        Files.createDirectories(game.resolve("meteor-client"));
        NbtIo.writeCompressed(modules(module(true, intSetting("stuck-seconds", 77))), game.resolve("meteor-client").resolve("modules.nbt"));
        SbConfig cfg = SbConfig.forFile(null);
        assertNotNull(MeteorMigration.run(cfg, game));
        assertEquals(77, cfg.stuckSeconds.get());
    }
}
