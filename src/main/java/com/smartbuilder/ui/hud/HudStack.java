package com.smartbuilder.ui.hud;

import com.smartbuilder.config.SbConfig;
import com.smartbuilder.ui.FrameCost;
import com.smartbuilder.ui.UiClock;
import com.smartbuilder.ui.core.CollectList;
import com.smartbuilder.ui.core.HudLayout;
import com.smartbuilder.ui.core.HudLayout.Rect;
import com.smartbuilder.ui.core.HudLayout.XAnchor;
import com.smartbuilder.ui.core.HudLayout.YAnchor;
import com.smartbuilder.ui.core.HudPlacements;
import com.smartbuilder.ui.core.HudPlacements.Id;
import com.smartbuilder.ui.core.HudPlacements.Placement;
import com.smartbuilder.ui.core.MaterialRow;
import com.smartbuilder.ui.draw.Px;
import com.smartbuilder.ui.model.BuildView;
import com.smartbuilder.ui.model.Demo;
import com.smartbuilder.ui.model.UiModel;
import net.minecraft.client.MinecraftClient;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The SmartBuilder HUD: three flat panels of ONE width - PROGRESS (name, %, bar, blocks, time left), INFO (what it is doing or why it waits, the items it is short of) and
 * the COLLECT LIST (the items still missing everywhere) - drawn by us on the game's HUD pass (MIGRATION.md section 2.5; it replaced Meteor's HUD system and its editor).
 *
 * <p>Where each one sits is {@link HudPlacements} (kept in {@code config/smartbuilder.json}, edited in the layout mode of the SmartBuilder screen). They form a STACK: the
 * first is placed by the owner (top right by default), the others sit directly under the one above (same edge, same gap) and follow it when it moves, until the owner drags
 * one out of the stack. A panel with nothing to show takes no room (the ones below move up).
 *
 * <p>Everything is drawn on RAW window pixels ({@code RawGui}) at a whole multiple of the GUI scale (GUI scale x the panel's own scale), with the position snapped to that same
 * grid, so an edge is as sharp as the game's own interface. The panels only READ the model: they cannot affect the build.
 */
public final class HudStack {
    private HudStack() {
    }

    /** Gap between two panels of the stack, in GUI pixels. */
    public static final int GAP_GUI = HudPlacements.GAP;

    private interface Drawer {
        void draw(Px p, double dt, int gx, int gy);
    }

    /** What a panel shows this frame: its size in panel pixels and how to draw itself. */
    private record Content(int w, int h, Drawer drawer) {
    }

    /** What one panel remembers between frames. */
    private static final class State {
        final HudPanels.Anim anim = new HudPanels.Anim();
        long lastNanos;
        /** Where it was drawn the last time it was shown (real window pixels). */
        Rect rect = new Rect(0, 0, 0, 0);
        /** The anchors it was effectively placed with (a follower takes the ones of the panel above it). */
        XAnchor ax = XAnchor.RIGHT;
        YAnchor ay = YAnchor.TOP;
        /** When it was last drawn: a panel not shown for half a second no longer counts as being on the screen. */
        long shownNanos;
        /** In the layout mode: the panel is switched off and drawn faintly so it can be switched on again. */
        boolean ghost;
    }

    private static final Map<Id, State> STATES = new EnumMap<>(Id.class);

    static {
        for (Id id : Id.values()) STATES.put(id, new State());
    }

    /** True while the layout mode of the screen draws the panels itself (the HUD pass then leaves them alone). */
    private static volatile boolean layoutMode;

    public static void setLayoutMode(boolean on) {
        layoutMode = on;
    }

    public static boolean layoutMode() {
        return layoutMode;
    }

    // ------------------------------------------------------------------------------------------------ drawing

    /**
     * Draws the panels that have something to show, one under the other. Must run on raw window pixels ({@code RawGui}).
     *
     * @param editing the layout mode: a panel with no real content shows the demo farm, a panel that is switched off is drawn faintly
     */
    public static void render(Px p, boolean editing) {
        long t0 = System.nanoTime();
        MinecraftClient mc = MinecraftClient.getInstance();
        int gui = Math.max(1, (int) Math.round(mc.getWindow().getScaleFactor()));
        int winW = mc.getWindow().getFramebufferWidth(), winH = mc.getWindow().getFramebufferHeight();
        HudPlacements places = SbConfig.get().hud();
        State above = null;
        for (Id id : Id.values()) {
            State st = STATES.get(id);
            Placement pl = places.get(id);
            st.ghost = false;
            if (!pl.visible()) {
                if (!editing) {
                    st.rect = new Rect(0, 0, 0, 0);
                    st.shownNanos = 0;
                    continue;
                }
                st.ghost = true;
            }
            int k = gui * pl.scale();
            Content c = contentFor(id, p, editing, st, k, winH, gui);
            if (c == null) {
                st.rect = new Rect(0, 0, 0, 0);
                st.shownNanos = 0;
                continue;
            }
            int w = c.w() * k, h = c.h() * k;
            Rect r;
            if (id != Id.PROGRESS && pl.stack() && above != null) {
                st.ax = above.ax;
                st.ay = above.ay;
                int[] at = HudLayout.follow(above.rect, w, h, GAP_GUI * gui, st.ax, st.ay);
                r = new Rect(at[0], at[1], w, h);
            } else {
                st.ax = pl.ax();
                st.ay = pl.ay();
                r = HudPlacements.resolve(pl, w, h, winW, winH, gui);
            }
            // snapped to the grid of the panel's own pixels
            int gx = Math.round(r.x() / (float) k), gy = Math.round(r.y() / (float) k);
            st.rect = new Rect(gx * k, gy * k, w, h);
            st.shownNanos = System.nanoTime();
            long now = System.nanoTime();
            double dt = st.lastNanos == 0 ? 1.0 / 60 : UiClock.step(st.lastNanos, now);
            st.lastNanos = now;
            p.alpha(st.ghost ? 0.35 : 1.0);
            p.scaled(k);
            c.drawer().draw(p, dt, gx, gy);
            p.endScaled();
            p.alpha(1.0);
            p.flush();
            above = st;
        }
        FrameCost.HUD.add(System.nanoTime() - t0);
    }

    private static Content contentFor(Id id, Px measure, boolean editing, State st, int k, int winH, int gui) {
        SbConfig cfg = SbConfig.get();
        UiModel model = UiModel.get();
        model.touch();
        switch (id) {
            case PROGRESS: {
                BuildView v = model.view();
                if (!v.loaded()) {
                    if (cfg.hudHideWhenNoBuild.get() && !editing) return null;
                    v = Demo.view(BuildView.State.RUNNING, 0.61); // the layout mode needs something to move around
                }
                HudStyle style = cfg.hudStyle.get();
                List<MaterialRow> none = List.of(); // the missing items are the info panel's and the collect list's business
                int[] size = HudPanels.size(v, style, none, false);
                final BuildView view = v;
                return new Content(size[0], size[1], (p, dt, gx, gy) -> HudPanels.draw(p, dt, view, style, none, false, st.anim, gx, gy));
            }
            case INFO: {
                BuildView v = model.view();
                List<MaterialRow> rows = model.materials();
                if (!v.loaded()) {
                    if (cfg.hudHideWhenNoBuild.get() && !editing) return null;
                    v = Demo.view(BuildView.State.RUNNING, 0.61);
                    rows = Demo.rows();
                }
                List<MaterialRow> missing = HudPanels.lacking(rows, cfg.hudMissingItems.get());
                // a fact is said once: while the collect list is on the screen it lists the missing items, so this panel leaves its row of items out
                if (!editing && model.collectList().pinned() && collectShowing()) missing = List.of();
                HudPanels.InfoLayout layout = HudPanels.infoLayout(measure, v, missing.size());
                if (layout.isEmpty()) return null;
                final List<MaterialRow> items = missing;
                return new Content(layout.w(), layout.h(), (p, dt, gx, gy) -> HudPanels.drawInfo(p, layout, items, gx, gy));
            }
            default: {
                CollectList list = model.collectList();
                List<CollectList.Entry> entries;
                boolean complete;
                if (list.pinned()) {
                    entries = list.entries();
                    complete = list.complete();
                } else if (editing) {
                    entries = Demo.collectEntries(); // sample content so the panel can be placed
                    complete = false;
                } else {
                    return null;
                }
                // never taller than the window: the rows that still fit below where the panel sits now
                int top = st.rect.isEmpty() ? 0 : st.rect.y();
                int fit = HudLayout.rowsThatFit(Math.max(0, top / k), 6 + 8 + 4 + 6 + 11, 18, winH / k, 4);
                HudPanels.CollectLayout layout = HudPanels.collectLayout(entries.size(), Math.max(1, Math.min(cfg.hudCollectRows.get(), fit)));
                if (layout.isEmpty()) return null;
                final List<CollectList.Entry> shown = entries;
                final boolean done = complete;
                return new Content(layout.w(), layout.h(), (p, dt, gx, gy) -> HudPanels.drawCollect(p, layout, shown, done, gx, gy));
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ what is on the screen (toasts, the chat rule)

    private static Rect shownRect(State s) {
        if (s.rect.isEmpty() || System.nanoTime() - s.shownNanos > 500_000_000L) return new Rect(0, 0, 0, 0);
        return s.rect;
    }

    /** Where one panel is on the window now (real pixels), or an empty rectangle when it is not showing. */
    public static Rect rectOf(Id id) {
        return shownRect(STATES.get(id));
    }

    /** Everything of SmartBuilder that is on the HUD right now, in real window pixels; empty when nothing shows (F1, no build, all panels off). */
    public static Rect bounds() {
        Rect all = new Rect(0, 0, 0, 0);
        for (Id id : Id.values()) all = all.union(rectOf(id));
        return all;
    }

    /** Is the collect list on the screen right now? */
    public static boolean collectShowing() {
        return !rectOf(Id.COLLECT).isEmpty();
    }

    /** True when at least one SmartBuilder panel is on the screen: the owner can read what the build says. (False: hidden with F1, no panel is shown, or all are switched off.) */
    public static boolean anyVisible() {
        return !bounds().isEmpty();
    }

    /** The collect list was pinned: make sure its panel is switched on (the owner may have switched it off in the layout mode). */
    public static void ensureCollectElement() {
        HudPlacements places = SbConfig.get().hud();
        Placement pl = places.get(Id.COLLECT);
        if (!pl.visible()) {
            places.set(Id.COLLECT, pl.withVisible(true));
            SbConfig.get().hudChanged();
        }
    }

    /** The effective anchors of a panel in the last frame (a follower has the ones of the panel above), for the layout mode. */
    public static XAnchor anchorX(Id id) {
        return STATES.get(id).ax;
    }

    public static YAnchor anchorY(Id id) {
        return STATES.get(id).ay;
    }
}
