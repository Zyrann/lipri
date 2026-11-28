package com.smartbuilder.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/** One of a fixed list of named choices (stored by name; reading ignores the case, so "Lines" from an old file is {@code LINES}). */
public final class EnumSetting<E extends Enum<E>> extends Setting<E> {
    private final Class<E> type;

    public EnumSetting(String group, String name, String description, E defaultValue) {
        super(group, name, description, defaultValue);
        this.type = defaultValue.getDeclaringClass();
    }

    /** A choice as the SETTINGS tab shows it: "SELECTED_OR_ALL" reads "Selected or all" (the file and the docs keep the name). */
    public static String display(Enum<?> choice) {
        String s = choice.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** Every choice, in the order they are shown. */
    public E[] choices() {
        return type.getEnumConstants();
    }

    @Override
    protected E sanitize(E v) {
        return v;
    }

    @Override
    public JsonElement toJson() {
        return new JsonPrimitive(get().name());
    }

    @Override
    protected E fromJson(JsonElement e) {
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) return null;
        String s = e.getAsString();
        for (E c : choices()) if (c.name().equalsIgnoreCase(s)) return c;
        return null;
    }

    @Override
    protected String textOf(E v) {
        return v.name();
    }
}
