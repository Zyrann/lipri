package com.smartbuilder.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.List;

/** A list of lines of text (the replace rules). Empty and repeated lines are dropped. */
public class StringListSetting extends Setting<List<String>> {
    public StringListSetting(String group, String name, String description, List<String> defaultValue) {
        super(group, name, description, List.copyOf(defaultValue));
    }

    @Override
    protected List<String> sanitize(List<String> v) {
        List<String> out = new ArrayList<>();
        for (String s : v) {
            if (s == null) continue;
            String t = s.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return List.copyOf(out);
    }

    @Override
    public JsonElement toJson() {
        JsonArray a = new JsonArray();
        for (String s : get()) a.add(new JsonPrimitive(s));
        return a;
    }

    @Override
    protected List<String> fromJson(JsonElement e) {
        if (e == null || !e.isJsonArray()) return null;
        List<String> out = new ArrayList<>();
        for (JsonElement x : e.getAsJsonArray()) if (x.isJsonPrimitive()) out.add(x.getAsString());
        return out;
    }

    @Override
    protected String textOf(List<String> v) {
        int n = v.size();
        return n == 1 ? "1 rule" : n + " rules";
    }
}
