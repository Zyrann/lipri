package com.smartbuilder.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/** A whole number. {@code min..max} is what is allowed (typed in the SETTINGS tab or written in the file); {@code sliderMin..sliderMax} is the part the slider covers. */
public final class IntSetting extends Setting<Integer> {
    public final int min, max, sliderMin, sliderMax;

    public IntSetting(String group, String name, String description, int defaultValue, int min, int max, int sliderMin, int sliderMax) {
        super(group, name, description, defaultValue);
        this.min = min;
        this.max = max;
        this.sliderMin = sliderMin;
        this.sliderMax = sliderMax;
    }

    @Override
    protected Integer sanitize(Integer v) {
        return Math.max(min, Math.min(max, v));
    }

    @Override
    public JsonElement toJson() {
        return new JsonPrimitive(get());
    }

    @Override
    protected Integer fromJson(JsonElement e) {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return null;
        return (int) Math.round(e.getAsDouble());
    }

    @Override
    protected String textOf(Integer v) {
        return Integer.toString(v);
    }
}
