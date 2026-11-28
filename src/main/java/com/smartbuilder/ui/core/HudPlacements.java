package com.smartbuilder.ui.core;

import com.smartbuilder.ui.core.HudLayout.Rect;
import com.smartbuilder.ui.core.HudLayout.XAnchor;
import com.smartbuilder.ui.core.HudLayout.YAnchor;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Where the three SmartBuilder HUD panels sit, kept by us (MIGRATION.md section 2.5; it replaced Meteor's HUD editor). Pure arithmetic on whole pixels, no
 * Minecraft: unit-tested ({@code HudPlacementsTest}).
 *
 * <p>A panel's place is an ANCHOR (left / centre / right, top / centre / bottom of the window), an OFFSET in GUI pixels from that edge, a whole-number SCALE
 * and two flags: shown, and "stack under the panel above" (the second and third panel follow the one above them: same edge, same gap; the first one never does).
 * Offsets in GUI pixels, not window pixels, so the place means the same at every GUI scale and window size. The default is the TOP RIGHT stack.
 */
public final class HudPlacements {
    /** The panels, top of the stack first. */
    public enum Id {
        PROGRESS("progress", "Progress"), INFO("info", "Info"), COLLECT("collect", "Collect list");

        public final String key;
        public final String title;

        Id(String key, String title) {
            this.key = key;
            this.title = title;
        }

        public static Id byKey(String key) {
            for (Id i : values()) if (i.key.equals(key)) return i;
            return null;
        }
    }

    /** Where one panel sits. {@code ox / oy}: GUI pixels from the anchored edge (from the centre line for CENTER). */
    public record Placement(XAnchor ax, YAnchor ay, int ox, int oy, int scale, boolean visible, boolean stack) {
        public Placement {
            scale = Math.max(1, Math.min(MAX_SCALE, scale));
            ox = Math.max(-4000, Math.min(4000, ox));
            oy = Math.max(-4000, Math.min(4000, oy));
        }

        public Placement withScale(int s) {
            return new Placement(ax, ay, ox, oy, s, visible, stack);
        }

        public Placement withVisible(boolean v) {
            return new Placement(ax, ay, ox, oy, scale, v, stack);
        }

        public Placement withStack(boolean s) {
            return new Placement(ax, ay, ox, oy, scale, visible, s);
        }

        public Placement at(XAnchor x, YAnchor y, int offX, int offY) {
            return new Placement(x, y, offX, offY, scale, visible, stack);
        }
    }

    public static final int MAX_SCALE = 4;
    /** Distance of a panel from the window edge in the default layout and when a panel snaps to an edge (GUI pixels). */
    public static final int MARGIN = 4;
    /** Gap between two panels of the stack (GUI pixels). */
    public static final int GAP = 4;
    /** How close (GUI pixels) a dragged panel has to come to an edge, a centre line or another panel to snap to it. */
    public static final int SNAP = 6;

    private final Map<Id, Placement> places = new EnumMap<>(Id.class);

    public HudPlacements() {
        reset();
    }

    /** The default of one panel: top right, the second and third under the one above. */
    public static Placement defaultFor(Id id) {
        return new Placement(XAnchor.RIGHT, YAnchor.TOP, MARGIN, MARGIN + (id == Id.PROGRESS ? 0 : id == Id.INFO ? 44 : 120), 1, true, id != Id.PROGRESS);
    }

    public Placement get(Id id) {
        return places.get(id);
    }

    public void set(Id id, Placement p) {
        places.put(id, id == Id.PROGRESS ? p.withStack(false) : p); // the first panel has nothing above it
    }

    /** Back to the default stack (top right: progress, info, collect list). */
    public void reset() {
        for (Id id : Id.values()) places.put(id, defaultFor(id));
    }

    public boolean isDefault() {
        for (Id id : Id.values()) if (!places.get(id).equals(defaultFor(id))) return false;
        return true;
    }

    // ------------------------------------------------------------------------------------------------ geometry (real window pixels)

    /** The top-left corner of a panel {@code w x h} real pixels big, placed by {@code p} in a window {@code winW x winH}; {@code gui} = real pixels per GUI pixel. */
    public static Rect resolve(Placement p, int w, int h, int winW, int winH, int gui) {
        int x = switch (p.ax()) {
            case LEFT -> p.ox() * gui;
            case CENTER -> (winW - w) / 2 + p.ox() * gui;
            case RIGHT -> winW - w - p.ox() * gui;
        };
        int y = switch (p.ay()) {
            case TOP -> p.oy() * gui;
            case CENTER -> (winH - h) / 2 + p.oy() * gui;
            case BOTTOM -> winH - h - p.oy() * gui;
        };
        return new Rect(x, y, w, h);
    }

    /** The placement that puts a panel where {@code r} is (the nearest third of the window gives the anchor); flags and scale come from {@code keep}. */
    public static Placement fromRect(Rect r, int winW, int winH, int gui, Placement keep) {
        double cx = r.x() + r.w() / 2.0, cy = r.y() + r.h() / 2.0;
        XAnchor ax = cx < winW / 3.0 ? XAnchor.LEFT : cx > winW * 2.0 / 3.0 ? XAnchor.RIGHT : XAnchor.CENTER;
        YAnchor ay = cy < winH / 3.0 ? YAnchor.TOP : cy > winH * 2.0 / 3.0 ? YAnchor.BOTTOM : YAnchor.CENTER;
        int ox = switch (ax) {
            case LEFT -> Math.round(r.x() / (float) gui);
            case CENTER -> Math.round((r.x() - (winW - r.w()) / 2) / (float) gui);
            case RIGHT -> Math.round((winW - r.right()) / (float) gui);
        };
        int oy = switch (ay) {
            case TOP -> Math.round(r.y() / (float) gui);
            case CENTER -> Math.round((r.y() - (winH - r.h()) / 2) / (float) gui);
            case BOTTOM -> Math.round((winH - r.bottom()) / (float) gui);
        };
        return new Placement(ax, ay, ox, oy, keep.scale(), keep.visible(), keep.stack());
    }

    /**
     * A dragged panel {@code r} snapped to what is near: the window edges (with the margin), the window's centre lines, and the edges of the {@code others} (same
     * left / right / top / bottom line, or side by side / one under the other with the stack gap). Each axis snaps on its own, to the nearest target within
     * {@link #SNAP} GUI pixels; the result is on whole GUI pixels.
     */
    public static Rect snap(Rect r, List<Rect> others, int winW, int winH, int gui) {
        int gap = GAP * gui, margin = MARGIN * gui, limit = SNAP * gui;
        int[] xs = {margin, winW - r.w() - margin, (winW - r.w()) / 2};
        int[] ys = {margin, winH - r.h() - margin, (winH - r.h()) / 2};
        int bestX = r.x(), bestDx = limit + 1;
        for (int t : xs) if (Math.abs(t - r.x()) < bestDx) {
            bestDx = Math.abs(t - r.x());
            bestX = t;
        }
        int bestY = r.y(), bestDy = limit + 1;
        for (int t : ys) if (Math.abs(t - r.y()) < bestDy) {
            bestDy = Math.abs(t - r.y());
            bestY = t;
        }
        for (Rect o : others) {
            if (o == null || o.isEmpty()) continue;
            int[] ox = {o.x(), o.right() - r.w(), o.right() + gap, o.x() - gap - r.w()};
            int[] oy = {o.y(), o.bottom() - r.h(), o.bottom() + gap, o.y() - gap - r.h()};
            for (int t : ox) if (Math.abs(t - r.x()) < bestDx) {
                bestDx = Math.abs(t - r.x());
                bestX = t;
            }
            for (int t : oy) if (Math.abs(t - r.y()) < bestDy) {
                bestDy = Math.abs(t - r.y());
                bestY = t;
            }
        }
        int x = bestDx <= limit ? bestX : r.x();
        int y = bestDy <= limit ? bestY : r.y();
        return new Rect(Math.round(x / (float) gui) * gui, Math.round(y / (float) gui) * gui, r.w(), r.h());
    }

    /** Keeps a rectangle inside the window (a panel can never be dragged out of reach). */
    public static Rect clampToWindow(Rect r, int winW, int winH) {
        int x = Math.max(0, Math.min(Math.max(0, winW - r.w()), r.x()));
        int y = Math.max(0, Math.min(Math.max(0, winH - r.h()), r.y()));
        return new Rect(x, y, r.w(), r.h());
    }
}
