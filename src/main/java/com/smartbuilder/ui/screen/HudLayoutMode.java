package com.smartbuilder.ui.screen;

import com.smartbuilder.config.SbConfig;
import com.smartbuilder.render.RawGui;
import com.smartbuilder.ui.core.Box;
import com.smartbuilder.ui.core.HudLayout.Rect;
import com.smartbuilder.ui.core.HudPlacements;
import com.smartbuilder.ui.core.HudPlacements.Id;
import com.smartbuilder.ui.core.HudPlacements.Placement;
import com.smartbuilder.ui.core.Layouts;
import com.smartbuilder.ui.draw.Pal;
import com.smartbuilder.ui.draw.Px;
import com.smartbuilder.ui.hud.HudStack;
import com.smartbuilder.ui.widgets.Btn;
import com.smartbuilder.ui.widgets.Tip;
import com.smartbuilder.ui.widgets.UiInput;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * EDIT HUD LAYOUT (MIGRATION.md section 2.5; it replaced Meteor's HUD editor). While it is on, the screen shows the game with the three HUD panels drawn over it - the real
 * ones while a build is loaded, the demo farm otherwise - and a flat toolbar at the bottom:
 *
 * <ul>
 * <li><b>Drag</b> a panel to move it. It snaps (within {@link HudPlacements#SNAP} GUI pixels) to the window edges (with the margin), the window's centre lines and the other
 * panels; dragging the first panel moves the whole stack (the others follow it), dragging a follower pulls it out of the stack. The arrow keys nudge the selected panel by
 * one GUI pixel (Shift: four).</li>
 * <li><b>Smaller / Bigger</b>: the panel's size in whole steps (1x to 4x); <b>Stacked</b>: sit directly under the panel above (the second and third panel);
 * <b>Shown</b>: switch a panel off or on (an off panel is drawn faintly here so it can be switched on again); <b>Reset</b>: back to the default stack at the top right;
 * <b>Done</b> (or Esc): leave.</li>
 * </ul>
 * Every change is saved at once (in {@code config/smartbuilder.json}) and seen at once on the real HUD.
 */
final class HudLayoutMode {
    private final Btn smaller = new Btn("Smaller", false), bigger = new Btn("Bigger", false), stack = new Btn("", false), shown = new Btn("", false);
    private final Btn reset = new Btn("Reset", false), done = new Btn("Done", true);
    private Id selected = Id.PROGRESS;
    private boolean dragging;
    private int grabX, grabY, startX, startY;
    private boolean pulled;

    HudLayoutMode() {
        smaller.tip = "Make the selected panel one step smaller (it is always a whole number of times the game's own interface size, so its edges stay sharp).";
        bigger.tip = "Make the selected panel one step bigger (up to 4 times).";
        stack.tip = "On: the panel sits directly under the panel above it, on the same edge, and follows it. Off: it stays where you put it.";
        shown.tip = "Switch the selected panel off or on. An off panel is shown faintly here so you can switch it on again.";
        reset.tip = "Back to the default: all three panels in a stack at the top right, all on, normal size.";
        done.tip = "Leave the layout mode (Esc does the same). Everything is saved already.";
    }

    void select(Id id) {
        selected = id;
    }

    /** One frame. Draws the layout mode over the game (the screen's flat veil is already down) and returns true when the owner is done. */
    boolean render(DrawContext ctx, Px p, UiInput in, int guiW, int guiH, Tip tip) {
        MinecraftClient mc = MinecraftClient.getInstance();
        SbConfig cfg = SbConfig.get();
        HudPlacements places = cfg.hud();
        int g = Math.max(1, (int) Math.round(mc.getWindow().getScaleFactor()));
        int winW = mc.getWindow().getFramebufferWidth(), winH = mc.getWindow().getFramebufferHeight();

        // ---- the toolbar (its boxes are needed first: a click on it must not start a drag)
        Placement sel = places.get(selected);
        smaller.enabled = sel.scale() > 1;
        bigger.enabled = sel.scale() < HudPlacements.MAX_SCALE;
        stack.label = selected == Id.PROGRESS ? "Top of the stack" : sel.stack() ? "Stacked: On" : "Stacked: Off";
        stack.enabled = selected != Id.PROGRESS;
        shown.label = sel.visible() ? "Shown: On" : "Shown: Off";
        Btn[] buttons = {smaller, bigger, stack, shown, reset, done};
        int[] widths = new int[buttons.length];
        for (int i = 0; i < buttons.length; i++) widths[i] = buttons[i].idealWidth(p);
        Layouts.HudBar bar = Layouts.hudToolbar(guiW, guiH, widths);

        // ---- the mouse
        double mxr = in.mx * g, myr = in.my * g;
        if (in.clicked && !bar.bar().contains(in.mx, in.my)) {
            Id hit = panelAt(mxr, myr);
            if (hit != null) {
                selected = hit;
                Rect r = HudStack.rectOf(hit);
                dragging = true;
                pulled = false;
                grabX = (int) Math.round(mxr) - r.x();
                grabY = (int) Math.round(myr) - r.y();
                startX = (int) Math.round(mxr);
                startY = (int) Math.round(myr);
            }
        }
        if (dragging) {
            if (!in.down) dragging = false;
            else if (pulled || Math.abs(mxr - startX) + Math.abs(myr - startY) > 3 * g) { // a click that does not move only selects
                pulled = true;
                Rect cur = HudStack.rectOf(selected);
                if (!cur.isEmpty()) moveTo(places, cfg, new Rect((int) Math.round(mxr) - grabX, (int) Math.round(myr) - grabY, cur.w(), cur.h()), winW, winH, g, true);
            }
        }
        // ---- the arrow keys
        int step = (in.shift ? 4 : 1) * g;
        for (int key : new ArrayList<>(in.keys)) {
            int dx = key == GLFW.GLFW_KEY_LEFT ? -step : key == GLFW.GLFW_KEY_RIGHT ? step : 0;
            int dy = key == GLFW.GLFW_KEY_UP ? -step : key == GLFW.GLFW_KEY_DOWN ? step : 0;
            Rect cur = HudStack.rectOf(selected);
            if ((dx != 0 || dy != 0) && !cur.isEmpty()) moveTo(places, cfg, new Rect(cur.x() + dx, cur.y() + dy, cur.w(), cur.h()), winW, winH, g, false);
        }

        // ---- the panels, on raw pixels, and the outlines around them
        p.flush();
        RawGui.run(mc, () -> {
            Px raw = new Px(ctx);
            HudStack.render(raw, true);
            raw.scaled(g);
            for (Id id : Id.values()) {
                Rect r = HudStack.rectOf(id);
                if (r.isEmpty()) continue;
                boolean isSel = id == selected;
                boolean on = places.get(id).visible();
                int color = isSel ? Pal.TXT : on ? Pal.BTN_LINE_HOVER : Pal.DIM2;
                int x = r.x() / g, y = r.y() / g, w = r.w() / g, h = r.h() / g;
                raw.border(x - 1, y - 1, w + 2, h + 2, color);
                if (isSel) raw.border(x - 2, y - 2, w + 4, h + 4, Pal.BLACK);
                // the name tag sits BESIDE the panel (left of it, else right of it), at its top: above or below it would lie over the next panel of the stack
                String name = id.title + (on ? "" : " (off)");
                int tw = raw.width(name) + 8;
                int tx = x - 3 - tw >= 0 ? x - 3 - tw : x + w + 3 + tw <= guiW ? x + w + 3 : x + 3; // (no room at either side: inside the top left corner)
                raw.fill(tx, y, tw, 11, Pal.BLACK);
                raw.text(name, tx + 4, y + 2, isSel ? Pal.TXT : Pal.DIM, false);
            }
            raw.endScaled();
            raw.flush();
        });

        // ---- the toolbar, on the GUI grid (raised: the item icons of a panel behind it are drawn above flat fills, so the bar must sit higher than they do)
        p.raise(300f);
        Box b = bar.bar();
        p.fill(b.x(), b.y(), b.w(), b.h(), Pal.BLACK);
        p.fill(b.x() + 1, b.y() + 1, b.w() - 2, b.h() - 2, Pal.EDGE);
        p.fill(b.x() + 2, b.y() + 2, b.w() - 4, b.h() - 4, Pal.BG);
        Placement now = places.get(selected);
        String hint = "Drag a panel to move it. " + selected.title + ": size " + now.scale() + "x";
        p.text(p.fit(hint, bar.hint().w()), bar.hint().x(), bar.hint().y(), Pal.DIM, false);
        boolean quit = false;
        for (int i = 0; i < buttons.length; i++) {
            if (buttons[i].render(p, in, bar.buttons().get(i), tip)) {
                if (buttons[i] == smaller) places.set(selected, now.withScale(now.scale() - 1));
                else if (buttons[i] == bigger) places.set(selected, now.withScale(now.scale() + 1));
                else if (buttons[i] == shown) places.set(selected, now.withVisible(!now.visible()));
                else if (buttons[i] == stack) {
                    if (now.stack()) places.set(selected, HudPlacements.fromRect(HudStack.rectOf(selected), winW, winH, g, now.withStack(false))); // stays where it is
                    else places.set(selected, now.withStack(true));
                } else if (buttons[i] == reset) {
                    places.reset();
                    selected = Id.PROGRESS;
                } else if (buttons[i] == done) quit = true;
                cfg.hudChanged();
            }
        }
        p.lower();
        return quit;
    }

    /** The topmost panel under the mouse (real pixels), or null. A panel that is off still counts: it is drawn faintly here. */
    private Id panelAt(double mx, double my) {
        Id[] ids = Id.values();
        for (int i = ids.length - 1; i >= 0; i--) {
            Rect r = HudStack.rectOf(ids[i]);
            if (!r.isEmpty() && mx >= r.x() && mx < r.right() && my >= r.y() && my < r.bottom()) return ids[i];
        }
        return null;
    }

    /** Puts the selected panel at {@code want} (snapped to the edges and the other panels when {@code snap}); a follower that is moved leaves the stack. */
    private void moveTo(HudPlacements places, SbConfig cfg, Rect want, int winW, int winH, int g, boolean snap) {
        Placement pl = places.get(selected);
        Rect r = want;
        if (snap) {
            List<Rect> others = new ArrayList<>();
            boolean following = true; // the panels under the selected one that follow it move with it: they are no snapping targets
            for (Id id : Id.values()) {
                if (id.ordinal() <= selected.ordinal()) {
                    if (id != selected) others.add(HudStack.rectOf(id));
                    continue;
                }
                following = following && places.get(id).stack();
                if (!following) others.add(HudStack.rectOf(id));
            }
            r = HudPlacements.snap(want, others, winW, winH, g);
        }
        r = HudPlacements.clampToWindow(r, winW, winH);
        places.set(selected, HudPlacements.fromRect(r, winW, winH, g, pl.withStack(false)));
        cfg.hudChanged();
    }
}
