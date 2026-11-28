package com.smartbuilder.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/** On / off. */
public final class BoolSetting extends Setting<Boolean> {
    public BoolSetting(String group, String name, String description, boolean defaultValue) {
        super(group, name, description, defaultValue);
    }

    @Override
    protected Boolean sanitize(Boolean v) {
        return v;
    }

    @Override
    public JsonElement toJson() {
        return new JsonPrimitive(get());
    }

    @Override
    protected Boolean fromJson(JsonElement e) {
        if (e == null || !e.isJsonPrimitive()) return null;
        JsonPrimitive p = e.getAsJsonPrimitive();
        if (p.isBoolean()) return p.getAsBoolean();
        if (p.isNumber()) return p.getAsInt() != 0; // an old Meteor file stored booleans as 0 / 1
        return null;
    }

    @Override
    protected String textOf(Boolean v) {
        return v ? "On" : "Off";
    }
}
