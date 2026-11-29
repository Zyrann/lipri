package com.lirpri.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.lirpri.Lirpri;
import com.lirpri.data.StorageFormat;
import com.lirpri.log.LirpriFiles;
import com.lirpri.ui.core.HudLayout.XAnchor;
import com.lirpri.ui.core.HudLayout.YAnchor;
import com.lirpri.ui.core.HudPlacements;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.nbt.AbstractNbtNumber;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtSizeTracker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * The ONE-TIME copy of the owner's old settings. Lirpri used to be a Meteor Client module; its settings lived in
 * {@code <game dir>/meteor-client/modules.nbt} (module "smart-builder": only the values that were changed are saved) and the HUD panels' places in
 * {@code hud.nbt}. When {@code config/lirpri.json} does not exist yet, this reads those two files - they are only READ, never changed - and copies
 * the values into the new config. After that the file exists, this never runs again and Meteor's files are ignored.
 *
 * <p>The formats are Meteor 0.5.8's own: NBT files, written PLAIN (not compressed - checked on the owner's real files; a gzip-compressed file is read as well):
 * <ul>
 * <li>{@code modules.nbt}: {@code {modules: [{name, active, settings: {groups: [{name, settings: [{name, value}]}]}}]}};</li>
 * <li>{@code hud.nbt}: {@code {elements: [{name, active, settings: <same>, box: {x-anchor, y-anchor, x, y}}]}}.</li>
 * </ul>
 *
 * <p>What does not carry over: the module's on/off switch and the setting {@code debug-render} were two switches for one thing (the outlines needed both); the new
 * {@code debug-render} is on only when both were. The two Baritone settings no longer exist. A HUD panel's position in real pixels becomes GUI pixels at the
 * current GUI scale.
 */
final class MeteorMigration {
    private MeteorMigration() {
    }

    private static final String MODULE = "smart-builder";

    /** @return a short description of where the values came from, or null when there was nothing to copy */
    static String run(SbConfig cfg) {
        return run(cfg, FabricLoader.getInstance().getGameDir());
    }

    /** Same, for the game folder {@code gameDir} (the unit tests use a temporary one). */
    static String run(SbConfig cfg, Path gameDir) {
        Path dir = gameDir.resolve("meteor-client");
        Path modules = dir.resolve("modules.nbt"), hud = dir.resolve("hud.nbt");
        StringBuilder from = new StringBuilder();
        try {
            if (Files.isRegularFile(modules) && migrateModule(cfg, read(modules))) from.append("meteor-client/modules.nbt");
        } catch (IOException | RuntimeException e) {
            Lirpri.LOG.warn("Lipri: could not read your old Meteor settings ({}): {}", modules, e.toString());
        }
        try {
            if (Files.isRegularFile(hud) && migrateHud(cfg, read(hud), gameDir)) from.append(from.length() > 0 ? " + " : "").append("meteor-client/hud.nbt");
        } catch (IOException | RuntimeException e) {
            Lirpri.LOG.warn("Lipri: could not read your old Meteor HUD layout ({}): {}", hud, e.toString());
        }
        return from.length() == 0 ? null : from.toString();
    }

    private static NbtCompound read(Path file) throws IOException {
        byte[] head = new byte[2];
        try (java.io.InputStream in = Files.newInputStream(file)) {
            if (in.read(head) < 2) throw new IOException("the file is empty");
        }
        boolean gzip = (head[0] & 0xFF) == 0x1F && (head[1] & 0xFF) == 0x8B; // (a plain compound starts with the tag byte 0x0A)
        return gzip ? NbtIo.readCompressed(file, NbtSizeTracker.ofUnlimitedBytes()) : NbtIo.read(file);
    }

    // ------------------------------------------------------------------------------------------------ the module

    private static boolean migrateModule(SbConfig cfg, NbtCompound root) {
        for (NbtElement e : root.getList("modules", NbtElement.COMPOUND_TYPE)) {
            NbtCompound module = (NbtCompound) e;
            if (!MODULE.equals(module.getString("name"))) continue;
            boolean active = module.getBoolean("active");
            copySettings(cfg, module.getCompound("settings"));
            // the outlines needed the module ON and the setting on (the old setting was on by default; the new one is off by default, so say it as it was)
            boolean settingWasOn = changed(module, "debug-render") ? cfg.debugRender.get() : true;
            cfg.debugRender.set(active && settingWasOn);
            return true;
        }
        return false;
    }

    /** Did the old file store a value for this setting (Meteor only saves what was changed)? */
    private static boolean changed(NbtCompound module, String name) {
        return find(module.getCompound("settings"), name) != null;
    }

    private static NbtCompound find(NbtCompound settings, String name) {
        for (NbtElement g : settings.getList("groups", NbtElement.COMPOUND_TYPE)) {
            for (NbtElement s : ((NbtCompound) g).getList("settings", NbtElement.COMPOUND_TYPE)) {
                NbtCompound sc = (NbtCompound) s;
                if (name.equals(sc.getString("name"))) return sc;
            }
        }
        return null;
    }

    /** Copies every setting of {@code settings} (a Meteor settings compound) that Lirpri still has. */
    private static void copySettings(SbConfig cfg, NbtCompound settings) {
        for (NbtElement g : settings.getList("groups", NbtElement.COMPOUND_TYPE)) {
            for (NbtElement s : ((NbtCompound) g).getList("settings", NbtElement.COMPOUND_TYPE)) {
                NbtCompound sc = (NbtCompound) s;
                Setting<?> ours = cfg.find(sc.getString("name"));
                if (ours == null || !sc.contains("value")) continue;
                JsonElement v = toJson(ours, sc.get("value"));
                if (v != null) ours.loadJson(v);
            }
        }
    }

    /** One Meteor value as the JSON the matching setting reads. */
    private static JsonElement toJson(Setting<?> target, NbtElement v) {
        if (v == null) return null;
        if (target instanceof BoolSetting) return v instanceof AbstractNbtNumber n ? new JsonPrimitive(n.byteValue() != 0) : null;
        if (target instanceof IntSetting) return v instanceof AbstractNbtNumber n ? new JsonPrimitive(n.intValue()) : null;
        if (target instanceof DoubleSetting) return v instanceof AbstractNbtNumber n ? new JsonPrimitive(n.doubleValue()) : null;
        if (target instanceof EnumSetting<?>) return new JsonPrimitive(v.asString());
        if (target instanceof ColorSetting) {
            if (!(v instanceof NbtCompound c)) return null;
            JsonObject o = new JsonObject();
            o.addProperty("r", c.getInt("r"));
            o.addProperty("g", c.getInt("g"));
            o.addProperty("b", c.getInt("b"));
            o.addProperty("a", c.contains("a") ? c.getInt("a") : 255);
            return o;
        }
        if (target instanceof BlockListSetting || target instanceof StringListSetting) {
            if (!(v instanceof NbtList list)) return null;
            JsonArray a = new JsonArray();
            for (NbtElement x : list) a.add(x.asString());
            return a;
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------ the HUD

    /** The default stack of the interface (progress, info, collect list at the top right): what the old code put on the HUD whenever its layout version was below this. */
    private static final int STACK_LAYOUT_VERSION = 2;

    private static boolean migrateHud(SbConfig cfg, NbtCompound root, Path gameDir) {
        boolean any = false;
        boolean removedByOwner = ownerRemovedPanels(gameDir);
        boolean anyElement = false;
        for (HudPlacements.Id id : HudPlacements.Id.values()) anyElement |= element(root, elementName(id)) != null;
        // The old interface (HudStack.ensureLayoutOnce): a layout older than the stack (the first interface version had ONE panel at the top left) was replaced by the default
        // stack the next time the game started - so there is nothing to carry over; and a player who had removed the panel (hudAdded, no panel left) never got it back.
        if (uiPrefInt(gameDir, "hudLayout", 0) < STACK_LAYOUT_VERSION) {
            if (!anyElement && removedByOwner) for (HudPlacements.Id id : HudPlacements.Id.values()) cfg.hud().set(id, cfg.hud().get(id).withVisible(false));
            return false;
        }
        int gui = guiScale();
        for (HudPlacements.Id id : HudPlacements.Id.values()) {
            NbtCompound el = element(root, elementName(id));
            if (el == null) {
                if (removedByOwner) cfg.hud().set(id, cfg.hud().get(id).withVisible(false)); // "a player who removed the panel is never given it back"
                continue;
            }
            any = true;
            NbtCompound box = el.getCompound("box");
            XAnchor ax = anchorX(box.getString("x-anchor"));
            YAnchor ay = anchorY(box.getString("y-anchor"));
            int x = box.getInt("x"), y = box.getInt("y");
            // Meteor: Left = x from the left edge, Right = x is negative, from the right edge, Center = from the centre line (real pixels)
            int ox = switch (ax) {
                case LEFT, CENTER -> Math.round(x / (float) gui);
                case RIGHT -> Math.round(-x / (float) gui);
            };
            int oy = switch (ay) {
                case TOP, CENTER -> Math.round(y / (float) gui);
                case BOTTOM -> Math.round(-y / (float) gui);
            };
            NbtCompound settings = el.getCompound("settings");
            int scale = intSetting(settings, "scale", 1);
            boolean stack = id != HudPlacements.Id.PROGRESS && boolSetting(settings, "stack-under-previous", true);
            cfg.hud().set(id, new HudPlacements.Placement(ax, ay, ox, oy, scale, el.getBoolean("active"), stack));
            if (id == HudPlacements.Id.PROGRESS) {
                copyOne(cfg, settings, "style", "hud-style");
                copyOne(cfg, settings, "hide-when-no-build", "hud-hide-when-no-build");
            } else if (id == HudPlacements.Id.INFO) {
                copyOne(cfg, settings, "missing-items", "hud-missing-items");
            } else {
                copyOne(cfg, settings, "max-rows", "hud-collect-rows");
            }
        }
        return any;
    }

    private static void copyOne(SbConfig cfg, NbtCompound settings, String oldName, String newName) {
        NbtCompound sc = find(settings, oldName);
        Setting<?> ours = cfg.find(newName);
        if (sc == null || ours == null || !sc.contains("value")) return;
        JsonElement v = toJson(ours, sc.get("value"));
        if (v != null) ours.loadJson(v);
    }

    private static String elementName(HudPlacements.Id id) {
        String name = MODULE.replace("-", "");
        return switch (id) {
            case PROGRESS -> name;
            case INFO -> name + "-info";
            case COLLECT -> name + "-collect";
        };
    }

    private static NbtCompound element(NbtCompound hudRoot, String name) {
        for (NbtElement e : hudRoot.getList("elements", NbtElement.COMPOUND_TYPE)) {
            NbtCompound c = (NbtCompound) e;
            if (name.equals(c.getString("name"))) return c;
        }
        return null;
    }

    private static int intSetting(NbtCompound settings, String name, int fallback) {
        NbtCompound sc = find(settings, name);
        return sc != null && sc.contains("value") ? sc.getInt("value") : fallback;
    }

    private static boolean boolSetting(NbtCompound settings, String name, boolean fallback) {
        NbtCompound sc = find(settings, name);
        return sc != null && sc.contains("value") ? sc.getBoolean("value") : fallback;
    }

    private static XAnchor anchorX(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "center" -> XAnchor.CENTER;
            case "right" -> XAnchor.RIGHT;
            default -> XAnchor.LEFT;
        };
    }

    private static YAnchor anchorY(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "center" -> YAnchor.CENTER;
            case "bottom" -> YAnchor.BOTTOM;
            default -> YAnchor.TOP;
        };
    }

    /** The old interface remembered (Lirpri/ui.properties) that the panels had been put on the HUD once; a panel missing from hud.nbt after that was removed by the owner. */
    private static int uiPrefInt(Path gameDir, String key, int fallback) {
        try {
            Path f = oldUiPreferences(gameDir);
            if (!Files.isRegularFile(f)) return fallback;
            java.util.Properties p = new java.util.Properties();
            try (java.io.InputStream in = Files.newInputStream(f)) {
                p.load(in);
            }
            return Integer.parseInt(p.getProperty(key, Integer.toString(fallback)).trim());
        } catch (IOException | RuntimeException e) {
            return fallback;
        }
    }

    private static boolean ownerRemovedPanels(Path gameDir) {
        try {
            Path f = oldUiPreferences(gameDir);
            if (!Files.isRegularFile(f)) return false;
            java.util.Properties p = new java.util.Properties();
            try (java.io.InputStream in = Files.newInputStream(f)) {
                p.load(in);
            }
            return Boolean.parseBoolean(p.getProperty("hudAdded", "false"));
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static Path oldUiPreferences(Path gameDir) {
        Path current = gameDir.resolve(LirpriFiles.DATA_FOLDER).resolve("ui.properties");
        if (Files.isRegularFile(current)) return current;
        for (Path directory : LirpriFiles.legacyDirectories(gameDir, StorageFormat.previousId())) {
            Path candidate = directory.resolve("ui.properties");
            if (Files.isRegularFile(candidate)) return candidate;
        }
        return current;
    }

    private static int guiScale() {
        try {
            double s = MinecraftClient.getInstance().getWindow().getScaleFactor();
            return s >= 1 ? (int) Math.round(s) : 2;
        } catch (RuntimeException e) {
            return 2;
        }
    }
}
