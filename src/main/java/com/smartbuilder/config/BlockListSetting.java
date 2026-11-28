package com.smartbuilder.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * A list of block types (ignore-blocks, scaffold-blocks). Stored as block ids ("minecraft:dirt"); an id the game does not know (a mod that is gone) is dropped on
 * load, and air is never allowed. Uses the game's block registry ({@code Registries.BLOCK}).
 */
public final class BlockListSetting extends Setting<List<Block>> {
    /** @param defaultIds the default blocks as ids ("minecraft:dirt"): they are looked up only when the setting is first read, so the config can be built before the registries exist */
    public BlockListSetting(String group, String name, String description, List<String> defaultIds) {
        super(group, name, description, () -> resolve(defaultIds));
    }

    private static List<Block> resolve(List<String> ids) {
        List<Block> out = new ArrayList<>();
        for (String id : ids) {
            Identifier i = Identifier.tryParse(id);
            if (i != null && Registries.BLOCK.containsId(i)) out.add(Registries.BLOCK.get(i));
        }
        return out;
    }

    @Override
    protected List<Block> sanitize(List<Block> v) {
        List<Block> out = new ArrayList<>();
        for (Block b : v) if (b != null && b != Blocks.AIR && !out.contains(b)) out.add(b);
        return List.copyOf(out);
    }

    @Override
    public JsonElement toJson() {
        JsonArray a = new JsonArray();
        for (Block b : get()) a.add(new JsonPrimitive(Registries.BLOCK.getId(b).toString()));
        return a;
    }

    @Override
    protected List<Block> fromJson(JsonElement e) {
        if (e == null || !e.isJsonArray()) return null;
        List<Block> out = new ArrayList<>();
        for (JsonElement x : e.getAsJsonArray()) {
            if (!x.isJsonPrimitive()) continue;
            Identifier id = Identifier.tryParse(x.getAsString());
            if (id != null && Registries.BLOCK.containsId(id)) out.add(Registries.BLOCK.get(id));
        }
        return out;
    }

    @Override
    protected String textOf(List<Block> v) {
        int n = v.size();
        return n == 1 ? "1 block" : n + " blocks";
    }

    /** The ids of the blocks, for the list editor. */
    public List<String> ids() {
        List<String> out = new ArrayList<>();
        for (Block b : get()) out.add(Registries.BLOCK.getId(b).toString());
        return out;
    }
}
