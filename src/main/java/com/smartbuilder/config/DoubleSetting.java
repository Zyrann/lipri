package com.smartbuilder.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import java.util.Locale;

/** A number with decimals. Ranges as in {@link IntSetting}. Values are kept to 3 decimals (a slider never writes 0.30000000000000004 into the file). */
public final class DoubleSetting extends Setting<Double> {
    public final double min, max, sliderMin, sliderMax;

    public DoubleSetting(String group, String name, String description, double defaultValue, double min, double max, double sliderMin, double sliderMax) {
        super(group, name, description, defaultValue);
        this.min = min;
        this.max = max;
        this.sliderMin = sliderMin;
        this.sliderMax = sliderMax;
    }

    @Override
    protected Double sanitize(Double v) {
        if (v.isNaN() || v.isInfinite()) return defaultValue();
        double c = Math.max(min, Math.min(max, v));
        double r = Math.round(c * 1000.0) / 1000.0;
        return Math.max(min, Math.min(max, r));
    }

    @Override
    public JsonElement toJson() {
        return new JsonPrimitive(get());
    }

    @Override
    protected Double fromJson(JsonElement e) {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return null;
        return e.getAsDouble();
    }

    @Override
    protected String textOf(Double v) {
        String s = String.format(Locale.ROOT, "%.3f", v);
        while (s.contains(".") && (s.endsWith("0") || s.endsWith("."))) s = s.substring(0, s.length() - 1);
        return s;
    }
}
