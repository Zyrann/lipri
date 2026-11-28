package com.smartbuilder.ui.screen;

import com.smartbuilder.restock.Source;
import com.smartbuilder.ui.UiHooks;
import com.smartbuilder.ui.UiPrefs;
import com.smartbuilder.ui.core.Box;
import com.smartbuilder.ui.core.Fmt;
import com.smartbuilder.ui.core.Layouts;
import com.smartbuilder.ui.core.MaterialRow;
import com.smartbuilder.ui.draw.Pal;
import com.smartbuilder.ui.draw.Px;
import com.smartbuilder.ui.model.UiActions;
import com.smartbuilder.ui.model.UiModel;
import com.smartbuilder.ui.widgets.Btn;
import com.smartbuilder.ui.widgets.Field;
import com.smartbuilder.ui.widgets.Scroll;
import com.smartbuilder.ui.widgets.Slots;
import com.smartbuilder.ui.widgets.Tip;
import com.smartbuilder.ui.widgets.UiInput;
import net.minecraft.item.Item;

import java.util.List;
import java.util.Locale;

/**
 * MATERIALS. Every item the rest of the build needs, as the game's own inventory slots in a grid: a red tint behind the icon = missing, yellow = only in a shulker box
 * you carry or a marked chest (the builder fetches it), no tint = in your inventory; search, three sort orders, a tooltip with the numbers by place. Under it: the
 * marked chests, with a button to mark the one you are looking at and a remove button for each, the "Show on HUD" button for the collect list, and the scaffold
 * block with how fast it comes down.
 */
final class MaterialsTab implements ScreenTab {
    private final Field search = new Field("Search items...", 32);
    private final Btn sortButton = new Btn("", false);
    private final Btn markButton = new Btn("Mark looked-at chest as source", true);
    private final Btn collectButton = new Btn("Show on HUD", false);
    private final Scroll gridScroll = new Scroll(Slots.SIZE + 2);
    private final Scroll sourceScroll = new Scroll(11);
    private MaterialRow.Sort sort;
    private Box firstTile;
    /** The tiles drawn last frame by item name (dev screenshots hover one of them). */
    private final java.util.Map<String, Box> tileByName = new java.util.HashMap<>();
    private Source removeNext;

    MaterialsTab() {
        MaterialRow.Sort s = MaterialRow.Sort.MISSING_FIRST;
        try {
            s = MaterialRow.Sort.valueOf(UiPrefs.get("materialsSort", "MISSING_FIRST"));
        } catch (IllegalArgumentException ignored) {
            // an old or damaged preference: the default order
        }
        sort = s;
        markButton.tip = "Look at a chest, barrel, ender chest or shulker box, open this screen and press this. The build takes materials from marked containers and walks there to restock.";
        sortButton.tip = "Click to change the order: missing first, most needed, name.";
        collectButton.tip = "Pins what the build is short of to your HUD, so you can go and gather it without opening this screen (the key in Controls does the same). "
            + "Items in your shulker boxes count; it ticks items off as you pick them up and hides itself when everything is collected.";
    }

    @Override
    public void opened() {
        gridScroll.reset();
    }

    @Override
    public boolean capturesKeys() {
        return search.focused();
    }

    void typeSearch(String text) {
        search.setText(text);
    }

    Box firstTile() {
        return firstTile;
    }

    Box tileOf(String name) {
        return tileByName.get(name);
    }

    @Override
    public void render(Px p, UiInput in, Box c, Tip tip) {
        UiModel model = UiModel.get();
        Layouts.Mat m = Layouts.materials(c.w(), c.h());
        int ox = c.x(), oy = c.y();

        // search and sort
        search.render(p, in, at(m.search(), ox, oy));
        sortButton.label = sort.label;
        if (sortButton.render(p, in, at(m.sort(), ox, oy), tip)) {
            sort = sort.next();
            UiPrefs.set("materialsSort", sort.name());
            UiHooks.clickSound();
            gridScroll.reset();
        }

        // the legend: what the colours mean, with the counts
        List<MaterialRow> all = model.materials();
        int enough = 0, inStorage = 0, missing = 0;
        for (MaterialRow r : all) {
            switch (r.status()) {
                case ENOUGH -> enough++;
                case IN_STORAGE -> inStorage++;
                case MISSING -> missing++;
            }
        }
        int lx = ox + m.legend().x(), ly = oy + m.legend().y() + 1;
        lx += p.text("Enough " + enough, lx, ly, Pal.GOOD, false) + 12;
        lx += p.text("In shulker / chest " + inStorage, lx, ly, Pal.WARN, false) + 12;
        p.text("Missing " + missing, lx, ly, Pal.BAD, false);

        grid(p, in, model, at(m.grid(), ox, oy), all, tip);

        // the chests and the scaffold
        if (markButton.render(p, in, markBox(p, m, ox, oy), tip)) {
            UiHooks.clickSound();
            UiActions.markLookedAtContainer();
        }
        if (!m.collect().isEmpty()) {
            collectButton.label = model.collectPinned() ? "Hide on HUD" : "Show on HUD";
            if (collectButton.render(p, in, at(m.collect(), ox, oy), tip)) {
                UiHooks.clickSound();
                model.toggleCollect();
            }
        }
        sources(p, in, m, ox, oy, tip);
        scaffold(p, model, m, ox, oy);
        if (removeNext != null) {
            UiHooks.clickSound();
            UiActions.removeSource(removeNext);
            removeNext = null;
        }
    }

    private static Box at(Box b, int ox, int oy) {
        return new Box(ox + b.x(), oy + b.y(), b.w(), b.h());
    }

    // ------------------------------------------------------------------------------------------------ the grid

    private void grid(Px p, UiInput in, UiModel model, Box view, List<MaterialRow> all, Tip tip) {
        firstTile = null;
        tileByName.clear();
        if (view.isEmpty()) return;
        List<MaterialRow> rows = MaterialRow.view(all, search.text(), sort);
        if (all.isEmpty() || rows.isEmpty()) {
            p.fill(view, Pal.EDGE);
            p.fill(view.inset(1), Pal.SIDE);
            view = view.inset(4);
        }
        if (all.isEmpty()) {
            boolean loaded = model.placementLoaded() || model.view().loaded();
            p.text(loaded ? "Nothing more is needed." : "No schematic loaded.", view.x(), view.y() + 4, Pal.DIM, false);
            if (!loaded) p.text(p.fit("Load one with Litematica and its materials appear here.", view.w()), view.x(), view.y() + 15, Pal.DIM2, false);
            return;
        }
        if (rows.isEmpty()) {
            p.text("No item matches.", view.x(), view.y() + 4, Pal.DIM, false);
            return;
        }
        // the grid sits in a recessed frame (like the slots of a chest), so its empty part reads as room for more items
        p.fill(view, Pal.EDGE);
        p.fill(view.inset(1), Pal.SIDE);
        view = view.inset(3);
        final int pitch = Slots.SIZE + 2;
        int cols = Math.max(1, (view.w() - 6 + 2) / pitch);
        int lines = (rows.size() + cols - 1) / cols;
        int content = lines * pitch - 2;
        gridScroll.begin(p, in, view, content);
        MaterialRow hovered = null;
        for (int i = 0; i < rows.size(); i++) {
            MaterialRow r = rows.get(i);
            int x = view.x() + (i % cols) * pitch, y = view.y() + (i / cols) * pitch - gridScroll.offset();
            Box t = new Box(x, y, Slots.SIZE, Slots.SIZE);
            if (!Scroll.visible(t, view)) continue;
            if (firstTile == null) firstTile = t;
            tileByName.put(r.name(), t);
            boolean over = in.over(t.intersect(view));
            if (over) hovered = r;
            Slots.draw(p, x, y, (Item) r.icon(), Fmt.badge(r.needed()), r.status(), over);
        }
        gridScroll.end(p, in, view, content);
        if (hovered != null) tip.offer(hovered.name(), hovered.tooltip());
    }

    // ------------------------------------------------------------------------------------------------ chests

    /** The full label if it fits, else a shorter one. */
    private Box markBox(Px p, Layouts.Mat m, int ox, int oy) {
        Box b = at(m.mark(), ox, oy);
        String full = "Mark looked-at chest as source";
        markButton.label = p.width(full) + 16 <= b.w() ? full : p.width("Mark looked-at chest") + 16 <= b.w() ? "Mark looked-at chest" : "Mark this chest";
        return new Box(b.x(), b.y(), Math.min(b.w(), p.width(markButton.label) + 24), b.h()); // as wide as its words, not a bar across the page
    }

    private void sources(Px p, UiInput in, Layouts.Mat m, int ox, int oy, Tip tip) {
        Box box = at(m.sources(), ox, oy);
        if (box.isEmpty()) return;
        List<Source> list = UiActions.sources();
        p.text("Marked chests", box.x(), box.y() + 2, Pal.DIM, false);
        p.textRight(String.valueOf(list.size()), box.right(), box.y() + 2, Pal.DIM2, false);
        p.fill(box.x(), box.y() + 11, box.w(), 1, Pal.LINE);
        Box view = new Box(box.x(), box.y() + 14, box.w(), Math.max(0, box.h() - 14));
        if (list.isEmpty()) {
            int y = view.y() + 1;
            for (String l : p.wrap("None yet. Look at a chest, open this screen and press the button above.", view.w())) {
                if (y + 8 > view.bottom() + 1) break;
                p.text(l, view.x(), y, Pal.DIM2, false);
                y += 10;
            }
            return;
        }
        int content = list.size() * 11;
        sourceScroll.begin(p, in, view, content);
        int y = view.y() - sourceScroll.offset();
        for (Source s : list) {
            Box row = new Box(view.x(), y, view.w() - 4, 10);
            y += 11;
            if (!Scroll.visible(row, view)) continue;
            String kind = s.kind().replace('_', ' ');
            boolean over = in.over(row.intersect(view));
            p.text(p.fit(kind.substring(0, 1).toUpperCase(Locale.ROOT) + kind.substring(1) + " " + s.where(), row.w() - 12), row.x(), row.y() + 1, over ? Pal.TXT : Pal.DIM, false);
            Box x = new Box(row.right() - 8, row.y(), 9, 10);
            boolean overX = in.over(x.intersect(view));
            p.text("x", x.x() + 1, row.y() + 1, overX ? Pal.BAD : Pal.DIM2, false);
            if (over) tip.offer(kind + " at " + s.where(), contents(s) + (overX ? "\nClick the x to stop using it." : ""));
            if (overX && in.takeClick(x.intersect(view))) removeNext = s;
        }
        sourceScroll.end(p, in, view, content);
    }

    private static String contents(Source s) {
        if (!s.looked()) return "Not looked inside yet.";
        int items = 0;
        for (int n : s.seen().values()) items += n;
        return items == 0 ? "Empty when last seen." : Fmt.count(items, false) + " items when last seen.";
    }

    private void scaffold(Px p, UiModel model, Layouts.Mat m, int ox, int oy) {
        Box box = at(m.scaffold(), ox, oy);
        if (box.isEmpty()) return;
        UiModel.ScaffoldView sv = model.scaffold();
        String line = sv == null ? "Scaffold: not chosen yet" : "Scaffold: " + sv.name() + " x" + Fmt.count(sv.have(), false)
            + (sv.need() > 0 ? " / " + Fmt.count(sv.need(), false) + " needed" : " - " + sv.speed());
        p.text(p.fit(line, box.w()), box.x(), box.y() + 1, Pal.DIM, false); // neutral: yellow only ever means "in a chest"
    }
}
