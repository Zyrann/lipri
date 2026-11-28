package com.smartbuilder.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** A colour. Stored as {@code {"r":..,"g":..,"b":..,"a":..}}; the SETTINGS tab edits it as "#RRGGBB". */
public final class ColorSetting extends Setting<Rgba> {
    public ColorSetting(String group, String name, String description, Rgba defaultValue) {
        super(group, name, description, defaultValue);
    }

    @Override
    protected Rgba sanitize(Rgba v) {
        return v;
    }

    @Override
    public JsonElement toJson() {
        JsonObject o = new JsonObject();
        Rgba c = get();
        o.addProperty("r", c.r());
        o.addProperty("g", c.g());
        o.addProperty("b", c.b());
        o.addProperty("a", c.a());
        return o;
    }

    @Override
    protected Rgba fromJson(JsonElement e) {
        if (e == null || !e.isJsonObject()) return null;
        JsonObject o = e.getAsJsonObject();
        if (!o.has("r") || !o.has("g") || !o.has("b")) return null;
        return new Rgba(o.get("r").getAsInt(), o.get("g").getAsInt(), o.get("b").getAsInt(), o.has("a") ? o.get("a").getAsInt() : 255);
    }

    @Override
    protected String textOf(Rgba v) {
        return v.hex();
    }
}
