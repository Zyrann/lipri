package com.smartbuilder.ui.core;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The life of the toasts (the small notices that slide in at the top right): which are showing, how far each one has slid in or out, and where it
 * sits in the stack. Pure logic - drawing is somebody else's job. No Minecraft imports: unit-tested.
 *
 * <p>Rules: a new toast goes on top; at most {@link #maxVisible} are shown (the oldest starts leaving when a newer one needs its place); a toast
 * with the same key as one that is still showing refreshes that one instead of stacking a duplicate (the same "missing items" notice does not pile
 * up); every toast lives {@code life} seconds, then slides out.
 */
public final class ToastQueue<T> {
    /** Seconds of the slide-in and the slide-out. */
    private static final double SLIDE_SECONDS = 0.30;

    public static final class Entry<T> {
        private T payload;
        private final String key;
        private double life;
        private double age;
        private boolean leaving;
        private double leaveAge;
        /** 0 = off screen, 1 = fully in. Eased by the drawing code. */
        private final Smooth slideIn = new Smooth(0, 0.07);
        /** Position in the stack (0 = top), glides when the stack changes. */
        private final Smooth slot = new Smooth(0, 0.08);
        private double pulse;

        private Entry(T payload, String key, double life) {
            this.payload = payload;
            this.key = key;
            this.life = life;
            slideIn.set(1);
        }

        public T payload() {
            return payload;
        }

        /** 0..1: how far the toast is in (0 hidden, 1 fully shown, falls again while leaving). */
        public double visibility() {
            if (leaving) return Math.max(0, 1 - leaveAge / SLIDE_SECONDS);
            return slideIn.get();
        }

        public double slot() {
            return slot.get();
        }

        /** 1 right after a refresh, falls to 0 (a short flash on the toast). */
        public double pulse() {
            return pulse;
        }

        /** 0..1 of its life that is used up (a thin timer bar can show it). */
        public double ageFraction() {
            return life <= 0 ? 1 : Math.min(1, age / life);
        }

        public boolean leaving() {
            return leaving;
        }
    }

    private final int maxVisible;
    private final List<Entry<T>> entries = new ArrayList<>();

    public ToastQueue(int maxVisible) {
        this.maxVisible = Math.max(1, maxVisible);
    }

    /**
     * Shows a toast. {@code key} may be null (never merged); an equal key of a toast that is still showing refreshes it.
     */
    public void post(T payload, String key, double lifeSeconds) {
        if (key != null) {
            for (Entry<T> e : entries) {
                if (!e.leaving && key.equals(e.key)) {
                    e.payload = payload;
                    e.age = 0;
                    e.life = lifeSeconds;
                    e.pulse = 1;
                    return;
                }
            }
        }
        Entry<T> fresh = new Entry<>(payload, key, lifeSeconds);
        entries.add(0, fresh);
        fresh.slot.snap(-0.6); // starts above its place and glides down into it
        fresh.slot.set(0);
        int showing = 0;
        for (Entry<T> e : entries) {
            if (e.leaving) continue;
            if (++showing > maxVisible) startLeaving(e);
        }
        restack();
    }

    private void startLeaving(Entry<T> e) {
        if (!e.leaving) {
            e.leaving = true;
            e.leaveAge = 0;
        }
    }

    private void restack() {
        int slot = 0;
        for (Entry<T> e : entries) {
            if (!e.leaving) e.slot.set(slot++);
        }
    }

    /** Advance by real time. */
    public void update(double dt) {
        boolean changed = false;
        for (Entry<T> e : new ArrayList<>(entries)) {
            e.slideIn.update(dt);
            e.slot.update(dt);
            e.pulse = Math.max(0, e.pulse - dt * 2.5);
            if (e.leaving) {
                e.leaveAge += dt;
                if (e.leaveAge >= SLIDE_SECONDS) {
                    entries.remove(e);
                    changed = true;
                }
            } else {
                e.age += dt;
                if (e.age >= e.life) {
                    startLeaving(e);
                    changed = true;
                }
            }
        }
        if (changed) restack();
    }

    /** Newest first. */
    public List<Entry<T>> entries() {
        return entries;
    }

    public void forEach(Consumer<Entry<T>> action) {
        for (Entry<T> e : entries) action.accept(e);
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public void clear() {
        entries.clear();
    }
}
