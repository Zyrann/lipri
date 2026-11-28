package com.smartbuilder.config;

import com.google.gson.JsonElement;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * One setting of SmartBuilder: a name (the key in {@code config/smartbuilder.json} and in the docs), a section it is shown in, a default, a value that is always
 * valid ({@link #sanitize} clamps / repairs whatever is set or loaded), a one-sentence description (the tooltip of the SETTINGS tab) and a change hook.
 *
 * <p>The same names, defaults and ranges the settings had as a Meteor module (MIGRATION.md section 2.1). A change marks the config file dirty; {@link SbConfig}
 * saves it a moment later (a slider being dragged does not write the file sixty times a second).
 */
public abstract class Setting<T> {
    public final String name;
    public final String group;
    public final String description;
    private final Supplier<T> defaultSupplier;
    private T defaultCache;
    /** Null until the first {@link #set}: the setting then simply IS its default (which for a block list is only looked up when somebody asks). */
    private volatile T value;
    private Runnable onChanged;

    protected Setting(String group, String name, String description, T defaultValue) {
        this(group, name, description, () -> defaultValue);
    }

    /** For a default that needs the game's registries: it is computed the first time it is asked for, so building the config never touches them. */
    protected Setting(String group, String name, String description, Supplier<T> defaultSupplier) {
        this.group = group;
        this.name = name;
        this.description = description;
        this.defaultSupplier = defaultSupplier;
    }

    /** The current value (never null). */
    public final T get() {
        T v = value;
        return v != null ? v : defaultValue();
    }

    public final T defaultValue() {
        T d = defaultCache;
        if (d == null) {
            d = sanitize(defaultSupplier.get());
            defaultCache = d;
        }
        return d;
    }

    /** Sets a value (repaired to the allowed range / kind first). True when the value really changed. */
    public final boolean set(T newValue) {
        T clean = sanitize(newValue == null ? defaultValue() : newValue);
        if (Objects.equals(clean, get())) return false;
        value = clean;
        changed();
        return true;
    }

    public final void reset() {
        set(defaultValue());
    }

    public final boolean isDefault() {
        return value == null || Objects.equals(value, defaultValue());
    }

    /** Runs when the value changed (a rule list that the filters cache, ...). Set once, while the config is built. */
    public final Setting<T> onChanged(Runnable hook) {
        this.onChanged = hook;
        return this;
    }

    private void changed() {
        if (onChanged != null) {
            try {
                onChanged.run();
            } catch (RuntimeException e) {
                // a hook must never stop a setting from changing
            }
        }
        SbConfig.markDirty();
    }

    /** Repairs a value: clamps to the range, drops what is not allowed. Never returns null. */
    protected abstract T sanitize(T v);

    /** The value as stored in the config file. */
    public abstract JsonElement toJson();

    /** The value read from the config file (or from an old Meteor file), or null when {@code e} is not a usable value. */
    protected abstract T fromJson(JsonElement e);

    /** Loads a stored value; false (value untouched) when it cannot be read - a broken file never stops the game. */
    public final boolean loadJson(JsonElement e) {
        try {
            T v = fromJson(e);
            if (v == null) return false;
            set(v);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /** A value as the SETTINGS tab shows it ("20", "On", "FULL", "3 blocks"). */
    protected abstract String textOf(T v);

    /** The current value as text. */
    public final String valueText() {
        return textOf(get());
    }

    /** The default as text. */
    public final String defaultText() {
        return textOf(defaultValue());
    }

    /** The label of the row: "plan-time-limit" is shown as "Plan time limit". */
    public final String label() {
        String s = name.replace('-', ' ');
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
