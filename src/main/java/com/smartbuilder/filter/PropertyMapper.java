package com.smartbuilder.filter;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.state.property.Property;

/**
 * "Replace block A with block B": the new state keeps every property the new block ALSO has, with the same value, and drops the rest
 * (Minecraft: {@code Block.getStateManager().getProperty(name)}, {@code BlockState.with}). Stairs to stairs keep facing / half / shape /
 * waterlogged, logs keep their axis, slabs keep their type, a stone that has no properties gets none.
 *
 * <p>A property counts as "the same" only when its NAME and its value type are the same and the new block accepts the value: a door's
 * {@code half} (upper / lower) is not a trapdoor's {@code half} (top / bottom), a slab's {@code type} is not a chest's, and a hopper
 * cannot face up. What the new block has that the old one lacks keeps its default (a stair's {@code shape}, a repeater's {@code delay}...).
 */
public final class PropertyMapper {
    private PropertyMapper() {
    }

    /** The state of {@code to} that corresponds to {@code from}. */
    public static BlockState map(BlockState from, Block to) {
        BlockState out = to.getDefaultState();
        for (Property<?> p : from.getProperties()) {
            Property<?> q = to.getStateManager().getProperty(p.getName());
            if (q == null || !q.getType().equals(p.getType())) continue;
            out = copy(out, q, from.get(p));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> BlockState copy(BlockState state, Property<T> property, Comparable<?> value) {
        T v = (T) value;
        return property.getValues().contains(v) ? state.with(property, v) : state;
    }

    /** The names of the properties {@code from} has that the result of {@link #map} does not carry over (for the warning text). */
    public static java.util.List<String> dropped(Block from, Block to) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (Property<?> p : from.getDefaultState().getProperties()) {
            Property<?> q = to.getStateManager().getProperty(p.getName());
            if (q == null || !q.getType().equals(p.getType())) out.add(p.getName());
        }
        return out;
    }
}
