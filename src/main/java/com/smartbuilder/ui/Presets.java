package com.smartbuilder.ui;

import com.google.gson.*;
import com.smartbuilder.config.*;
import com.smartbuilder.SmartBuilder;
import java.nio.file.*;
import java.util.*;
import java.io.IOException;

/** Presets store settings, never a build's plan or progress. Loading restores defaults for absent keys. */
public final class Presets {
    private Presets() { }
    private static Path dir() throws IOException { return SmartBuilder.files().dataDir().resolve("presets"); }
    public static List<Path> saved() throws IOException {
        if(!Files.isDirectory(dir())) return List.of();
        try(var files=Files.list(dir())) { return files.filter(p->p.getFileName().toString().matches("Preset-[0-9]+\\.json")).sorted().toList(); }
    }
    public static void save() throws IOException {
        Files.createDirectories(dir()); int n=1; while(Files.exists(dir().resolve("Preset-"+n+".json"))) n++;
        Files.writeString(dir().resolve("Preset-"+n+".json"),new GsonBuilder().setPrettyPrinting().create().toJson(SbConfig.get().toJson()),StandardOpenOption.CREATE_NEW);
    }
    public static void load(Path file) throws IOException {
        JsonObject data;
        try { data=JsonParser.parseString(Files.readString(file)).getAsJsonObject(); }
        catch(RuntimeException e) { throw new IOException("This preset could not be read.",e); }
        if (!data.has("settings") || !data.get("settings").isJsonObject()
            || data.has("hud") && !data.get("hud").isJsonObject()) {
            throw new IOException("This file does not contain usable preset settings. Your settings were kept.");
        }
        SbConfig c=SbConfig.get(); c.all().forEach(Setting::reset); c.hud().reset(); c.applyJson(data); c.saveNow();
    }
    public static void builtIn(String name) {
        SbConfig c=SbConfig.get();
        switch(name) {
            case "Safe server" -> { c.find("verify-ticks").reset(); c.serverSafetyMargin.reset(); c.find("pause-on-focus-loss").reset(); }
            case "Fast single-player" -> { c.find("verify-ticks").loadJson(new JsonPrimitive(5)); }
            case "Quiet" -> { c.sounds.set(false); c.toasts.set(false); com.smartbuilder.ui.model.UiEvents.TOASTS.clear(); }
            default -> throw new IllegalArgumentException(name);
        }
        c.saveNow();
    }
}
