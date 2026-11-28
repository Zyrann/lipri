package com.smartbuilder.ui.screen;

import com.smartbuilder.ui.UiHooks;
import com.smartbuilder.ui.core.Box;
import com.smartbuilder.ui.core.EventFeed;
import com.smartbuilder.ui.core.Fmt;
import com.smartbuilder.ui.core.Layouts;
import com.smartbuilder.ui.core.MaterialRow;
import com.smartbuilder.ui.draw.Pal;
import com.smartbuilder.ui.draw.Px;
import com.smartbuilder.ui.model.BuildView;
import com.smartbuilder.ui.model.UiActions;
import com.smartbuilder.ui.model.UiEvents;
import com.smartbuilder.ui.model.UiModel;
import com.smartbuilder.ui.widgets.Bar;
import com.smartbuilder.ui.widgets.Btn;
import com.smartbuilder.ui.widgets.Scroll;
import com.smartbuilder.ui.widgets.Slots;
import com.smartbuilder.ui.widgets.Tip;
import com.smartbuilder.ui.widgets.UiInput;
import net.minecraft.item.Item;

import java.util.ArrayList;
import java.util.List;

/**
 * DASHBOARD. The three numbers that matter (how far, how long, how many) in the big size over the progress bar; what the builder is doing; what the build is short
 * of, as a scrolling table with the item slots; the last events; the buttons. Where each row goes is decided by {@link Layouts#dashboard} (it drops the least important
 * rows when the window is small); this class only draws into the boxes it is given.
 */
final class DashboardTab implements ScreenTab {
    private static final int LABEL_W = 62;

    private final Bar bar = new Bar();
    private final Btn start = new Btn("Start", true), again = new Btn("Build again", true), retry = new Btn("Try again", true);
    private final Btn pause = new Btn("Pause", false), resume = new Btn("Resume", true), stop = new Btn("Stop", false);
    private final Btn collect = new Btn("Show on HUD", false);
    private final Btn seal = new Btn("Confirm seal", true);
    private final Scroll tableScroll = new Scroll(20);
    /** Where the "short on" rows were drawn last frame (dev screenshots put the mouse over it to scroll it). */
    private Box tableView;

    Box tableBox() {
        return tableView;
    }

    DashboardTab() {
        start.tip = "Plans the build from the real world, then builds the schematic by itself.";
        again.tip = "Checks the schematic against the world and builds whatever is still missing.";
        retry.tip = "Carries on after you put the missing items in your inventory.";
        pause.tip = "Stops where it is. Nothing is lost; Resume carries on.";
        resume.tip = "Carries on with the build.";
        stop.tip = "Ends this build. Blocks already placed stay where they are.";
        collect.tip = "Pins what the build is short of to your HUD, so you can go and gather it without opening this screen. "
            + "It counts what is in your inventory and in the shulker boxes you carry, ticks items off as you pick them up and hides itself when everything is collected.";
    }

    @Override
    public void opened() {
        tableScroll.reset();
    }

    @Override
    public void render(Px p, UiInput in, Box c, Tip tip) {
        UiModel model = UiModel.get();
        BuildView v = model.view();
        boolean loaded = v.loaded();
        tableView = null;

        // the lines of "what it is doing": Phase, Doing (or the last action while paused), and the reason / problem when there is one. A fact is said once: the state word
        // is the header's, so "Doing: Paused" is gone, and a phase that only repeats the state is left out.
        List<String[]> kv = new ArrayList<>();
        if (loaded) {
            if (!v.phase().isEmpty() && !v.phase().equalsIgnoreCase(v.state().label)) kv.add(new String[]{"Phase", v.phase()});
            boolean idle = v.state() == BuildView.State.PAUSED || v.state() == BuildView.State.FAILED;
            String doing = !v.action().isEmpty() ? v.action() : v.state() == BuildView.State.READY ? "Ready. Press Start." : "";
            if (!doing.isEmpty()) kv.add(new String[]{idle ? "Last action" : "Doing", doing});
            if (!v.note().isEmpty()) kv.add(new String[]{v.problem() ? "Problem" : v.state() == BuildView.State.PAUSED ? "Reason" : "Note", v.note()});
        }
        Layouts.Dash d = Layouts.dashboard(c.w(), c.h(), loaded ? Math.max(1, kv.size()) : 3);
        int ox = c.x(), oy = c.y();

        header(p, v, d, ox, oy);
        if (!d.sub().isEmpty() && loaded) {
            p.text(p.fit(sub(v), d.sub().w()), ox + d.sub().x(), oy + d.sub().y() + 1, Pal.DIM2, false);
        }
        stats(p, v, d, ox, oy);
        bar.draw(p, in.dt, ox + d.bar().x(), oy + d.bar().y(), d.bar().w(), loaded ? v.fraction() : 0);

        if (d.kvLines() > 0 && loaded) {
            List<String[]> shown = kv.subList(Math.max(0, kv.size() - d.kvLines()), kv.size());
            for (int i = 0; i < shown.size(); i++) {
                int y = oy + d.kv().y() + i * 11 + 1;
                boolean problem = shown.get(i)[0].equals("Problem");
                if (problem) p.bold(shown.get(i)[0], ox, y, Pal.TXT, false);
                else p.text(shown.get(i)[0], ox, y, Pal.DIM, false);
                p.text(p.fit(shown.get(i)[1], c.w() - LABEL_W), ox + LABEL_W, y, Pal.TXT, false);
            }
        } else if (!loaded && d.kvLines() > 0) {
            int y = oy + d.kv().y() + 1;
            List<String> lines = p.wrap("Load a schematic with Litematica, place it in the world, then open this screen again.", c.w());
            if (lines.size() > d.kvLines() && d.kvLines() > 0) { // not enough room for all of it: the last line ends in dots, it is never cut silently
                int last = d.kvLines() - 1;
                String rest = String.join(" ", lines.subList(last, lines.size()));
                lines = new ArrayList<>(lines.subList(0, last));
                lines.add(p.fit(rest, c.w()));
            }
            for (int i = 0; i < Math.min(d.kvLines(), lines.size()); i++) p.text(lines.get(i), ox, y + i * 11, Pal.DIM, false);
        }

        if (d.tableRows() > 0 && loaded) table(p, in, model, d, ox, oy, c.w(), tip);
        events(p, d, ox, oy);
        buttons(p, in, v, d, ox, oy, tip);
    }

    // ------------------------------------------------------------------------------------------------ rows

    private void header(Px p, BuildView v, Layouts.Dash d, int ox, int oy) {
        String state = v.state().label;
        int sw = p.width(state);
        String name = v.loaded() ? v.name() : "No schematic loaded";
        p.bold(p.fit(name, d.header().w() - sw - 10), ox, oy + 1, Pal.TXT, false);
        p.textRight(state, ox + d.header().w(), oy + 1, Pal.DIM, false);
    }

    private static String sub(BuildView v) {
        StringBuilder b = new StringBuilder();
        if (!v.size().isEmpty()) b.append(v.size()).append("  /  ");
        b.append(Fmt.count(v.total(), false)).append(" blocks  /  ").append(v.profile().isEmpty() ? "Careful" : v.profile());
        return b.toString();
    }

    private void stats(Px p, BuildView v, Layouts.Dash d, int ox, int oy) {
        boolean loaded = v.loaded();
        int color = loaded ? Pal.TXT : Pal.DIM2;
        String pct = v.state() == BuildView.State.DONE ? "100%" : Fmt.percent(loaded ? v.fraction() : 0);
        boolean finished = v.state() == BuildView.State.DONE;
        String clock = finished ? Fmt.clock(v.elapsedMs() / 1000.0) : Fmt.clock(v.state() == BuildView.State.RUNNING || v.state() == BuildView.State.PAUSED ? v.etaSeconds() : -1);
        String blocks = Fmt.count(loaded ? v.done() : 0, false) + "/" + Fmt.count(loaded ? v.total() : 0, false);
        int sy = oy + d.stats().y();
        if (d.big()) {
            int col = d.stats().w() / 3;
            String[] big = {pct, clock, blocks};
            String[] label = {"Complete", finished ? "Took" : "Time left", "Blocks"};
            for (int i = 0; i < 3; i++) {
                p.text2x(big[i], ox + i * col, sy, color, false);
                p.text(label[i], ox + i * col, sy + 17, Pal.DIM, false);
            }
        } else {
            int x = ox;
            x += p.bold(pct, x, sy + 1, color, false) + 10;
            x += p.text(clock + (finished ? " total" : " left"), x, sy + 1, loaded ? Pal.TXT : Pal.DIM2, false) + 10;
            p.text(blocks + " blocks", x, sy + 1, Pal.DIM, false);
        }
    }

    /**
     * The "short on" table: an 18 pixel slot, the name, and Need / Have / Shulker / Chest in columns of equal-width digits (narrower windows: Need / Have / Stored, or
     * Need / Have). It SCROLLS - the wheel and a slim bar in the lane at its right - instead of ending in "+8 more". Shulker boxes the owner carries count: what is
     * inside them is read from the item stacks, the same count the HUDs, {@code /sb materials} and the builder's start check use.
     */
    private void table(Px p, UiInput in, UiModel model, Layouts.Dash d, int ox, int oy, int w, Tip tip) {
        if (!model.sealCells().isEmpty()) {
            sealTable(p, in, model.sealCells(), d, ox, oy, w, tip);
            return;
        }
        List<MaterialRow> shortOnes = new ArrayList<>();
        for (MaterialRow r : MaterialRow.view(model.materials(), "", MaterialRow.Sort.MISSING_FIRST)) if (r.status() != MaterialRow.Status.ENOUGH) shortOnes.add(r);
        Layouts.Table t = Layouts.table(w);
        int hy = oy + d.tableHead().y();
        p.text("Short on", ox, hy + 2, Pal.DIM, false);
        collect.label = model.collectPinned() ? "Hide on HUD" : "Show on HUD";
        Box cb = Layouts.collectButton(t, collect.idealWidth(p));
        if (!cb.isEmpty() && collect.render(p, in, new Box(ox + cb.x(), hy + cb.y(), cb.w(), cb.h()), tip)) {
            UiHooks.clickSound();
            model.toggleCollect();
        }
        p.textRight("Need", ox + t.needR(), hy + 2, Pal.DIM2, false);
        p.textRight("Have", ox + t.haveR(), hy + 2, Pal.DIM2, false);
        if (t.cols() == 4) {
            p.textRight("Shulker", ox + t.shulkerR(), hy + 2, Pal.DIM2, false);
            p.textRight("Chest", ox + t.chestR(), hy + 2, Pal.DIM2, false);
        } else if (t.cols() == 3) {
            p.textRight("Stored", ox + t.storedR(), hy + 2, Pal.DIM2, false);
        }
        p.fill(ox, hy + 13, w, 1, Pal.LINE);
        if (shortOnes.isEmpty()) {
            p.text(model.materials().isEmpty() ? "Nothing more is needed." : "Nothing is missing: everything is in your inventory.", ox, oy + d.table().y() + 5, Pal.GOOD, false);
            return;
        }
        final int pitch = Layouts.ROW_PITCH;
        Box view = new Box(ox, oy + d.table().y(), w, d.table().h());
        tableView = view;
        int content = shortOnes.size() * pitch - 2;
        tableScroll.begin(p, in, view, content);
        MaterialRow hovered = null;
        for (int i = 0; i < shortOnes.size(); i++) {
            MaterialRow r = shortOnes.get(i);
            int ry = view.y() + i * pitch - tableScroll.offset();
            Box slot = new Box(ox, ry, Slots.SIZE, Slots.SIZE);
            if (!Scroll.visible(slot, view)) continue;
            boolean over = in.over(slot.intersect(view));
            if (over) hovered = r;
            Slots.draw(p, ox, ry, (Item) r.icon(), null, r.status(), over);
            int color = Slots.statusColor(r.status());
            p.text(p.fit(r.name(), t.nameRight() - 24), ox + 24, ry + 5, Pal.TXT, false);
            p.num(String.valueOf(r.needed()), ox + t.needR(), ry + 5, Pal.TXT, false);
            p.num(String.valueOf(r.have()), ox + t.haveR(), ry + 5, color, false);
            if (t.cols() == 4) {
                p.num(String.valueOf(r.inShulkers()), ox + t.shulkerR(), ry + 5, r.inShulkers() > 0 ? Pal.WARN : Pal.DIM2, false);
                p.num(String.valueOf(r.inChests()), ox + t.chestR(), ry + 5, r.inChests() > 0 ? Pal.WARN : Pal.DIM2, false);
            } else if (t.cols() == 3) {
                p.num(String.valueOf(r.stored()), ox + t.storedR(), ry + 5, r.stored() > 0 ? Pal.WARN : Pal.DIM2, false);
            }
        }
        tableScroll.end(p, in, view, content);
        if (hovered != null) tip.offer(hovered.name(), hovered.tooltip());
    }

    /** Review every permanent outside cell with the existing clipped, scrollable list. */
    private void sealTable(Px p, UiInput in, List<String> cells, Layouts.Dash d, int ox, int oy, int w, Tip tip) {
        int hy = oy + d.tableHead().y();
        String count = cells.size() + (cells.size() == 1 ? " cell" : " cells");
        p.text(p.fit("Outside seal", Math.max(0, w - Layouts.SCROLL_LANE - p.width(count) - 6)), ox, hy + 2, Pal.DIM, false);
        p.textRight(count, ox + w - Layouts.SCROLL_LANE, hy + 2, Pal.DIM2, false);
        p.fill(ox, hy + 13, w, 1, Pal.LINE);
        Box view = new Box(ox, oy + d.table().y(), w, d.table().h());
        tableView = view;
        int pitch = Layouts.ROW_PITCH, content = cells.size() * pitch - 2;
        tableScroll.begin(p, in, view, content);
        String hovered = null;
        for (int i = 0; i < cells.size(); i++) {
            Box row = new Box(ox, view.y() + i * pitch - tableScroll.offset(), w - Layouts.SCROLL_LANE, pitch - 2);
            if (!Scroll.visible(row, view)) continue;
            if (in.over(row.intersect(view))) hovered = cells.get(i);
            p.text(p.fit(cells.get(i), row.w()), row.x(), row.y() + 5, Pal.TXT, false);
        }
        tableScroll.end(p, in, view, content);
        if (hovered != null) tip.offer("Permanent block", hovered);
    }

    /**
     * The newest events, each in WHOLE words: an event that needs two lines gets two, and an event is never shown half (if the next one does not fit in the lines
     * left, it is left out). The first event always shows; when even that needs more than the room, its last line ends in "...".
     */
    private void events(Px p, Layouts.Dash d, int ox, int oy) {
        if (d.eventLines() == 0) return;
        List<EventFeed.Event> list = UiEvents.FEED.latest(4);
        long now = System.currentTimeMillis();
        int y = oy + d.events().y();
        if (list.isEmpty()) {
            p.text(p.fit("Events appear here while you build.", d.events().w()), ox, y + (d.events().h() - 8) / 2, Pal.DIM2, false);
            return;
        }
        int budget = d.eventLines(), used = 0, textW = d.events().w() - 26;
        for (EventFeed.Event e : list) {
            List<String> lines = p.wrapMax(e.text(), textW, Math.min(2, budget));
            if (used > 0 && used + lines.size() > budget) break;
            p.numLeft(EventFeed.agoShort(now, e.millis()), ox, y + used * 9, Pal.DIM2, false);
            for (int i = 0; i < lines.size(); i++) p.text(lines.get(i), ox + 26, y + (used + i) * 9, Pal.DIM, false);
            used += lines.size();
            if (used >= budget) break;
        }
    }

    private void buttons(Px p, UiInput in, BuildView v, Layouts.Dash d, int ox, int oy, Tip tip) {
        Btn first = null, second = null;
        switch (v.state()) {
            case NONE -> {
                start.enabled = false;
                first = start;
            }
            case READY -> {
                start.enabled = true;
                first = start;
            }
            case PLANNING, RUNNING -> {
                first = pause;
                second = stop;
            }
            case PAUSED -> {
                first = resume;
                second = stop;
            }
            case FAILED -> {
                first = retry;
                second = stop;
            }
            case DONE -> first = again;
        }
        if (!UiModel.get().sealCells().isEmpty()) {
            seal.label = d.buttons().w() < 120 ? "Seal" : "Confirm seal";
            first = seal;
            second = stop;
            seal.tip = "Approve the permanent outside blocks listed above. Scroll the list to review every cell. These blocks stay after the build.";
        }
        int right = ox + d.buttons().x() + d.buttons().w();
        int by = oy + d.buttons().y();
        if (second != null && first.idealWidth(p) + second.idealWidth(p) + 6 > d.buttons().w()) second = null;
        // right to left: the second button, then the first
        if (second != null) {
            int w = second.idealWidth(p);
            if (draw(p, in, second, right - w, by, w, tip)) act(second);
            right -= w + 6;
        }
        int w = first.idealWidth(p);
        if (draw(p, in, first, right - w, by, w, tip)) act(first);
    }

    private boolean draw(Px p, UiInput in, Btn b, int x, int y, int w, Tip tip) {
        boolean clicked = b.render(p, in, new Box(x, y, w, Layouts.BUTTONS_H), tip);
        if (clicked) UiHooks.clickSound();
        return clicked;
    }

    private void act(Btn b) {
        if (b == start || b == again) UiActions.start();
        else if (b == pause) UiActions.pause();
        else if (b == resume || b == retry) UiActions.resume();
        else if (b == stop) UiActions.stop();
        else if (b == seal) UiActions.confirmFluidSeal();
    }
}
