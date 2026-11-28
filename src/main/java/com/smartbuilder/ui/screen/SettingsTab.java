package com.smartbuilder.ui.screen;

import com.smartbuilder.config.BlockListSetting;
import com.smartbuilder.config.BoolSetting;
import com.smartbuilder.config.ColorSetting;
import com.smartbuilder.config.DoubleSetting;
import com.smartbuilder.config.EnumSetting;
import com.smartbuilder.config.IntSetting;
import com.smartbuilder.config.Rgba;
import com.smartbuilder.config.SbConfig;
import com.smartbuilder.config.Setting;
import com.smartbuilder.config.StringListSetting;
import com.smartbuilder.filter.FilterRules;
import com.smartbuilder.ui.UiHooks;
import com.smartbuilder.ui.core.Box;
import com.smartbuilder.ui.core.Layouts;
import com.smartbuilder.ui.draw.Pal;
import com.smartbuilder.ui.draw.Px;
import com.smartbuilder.ui.widgets.Btn;
import com.smartbuilder.ui.widgets.Field;
import com.smartbuilder.ui.widgets.Scroll;
import com.smartbuilder.ui.widgets.Tip;
import com.smartbuilder.ui.widgets.UiInput;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * SETTINGS (MIGRATION.md section 2.1): every setting of SmartBuilder in sections - General, Filters, Debug render, Planner, Clearing, Build, Restocking, Interface, HUD - as
 * flat rows (UI.md section 1): the label on the left, the control on the right. A switch for yes / no, a slider with its value box for numbers (click the value to type an
 * exact number: the slider only covers the usual range, the typed value the whole allowed range), a drop-down for a choice, a swatch with "#RRGGBB" for a colour, and a
 * button that opens a list page for block lists and rules. A label that is not at its default is drawn brighter; the tooltip says what the setting does and what the default
 * is; a right click puts one setting back. At the top: a search box and "Reset all" (two clicks); at the bottom: "Edit HUD layout".
 *
 * <p>The page only edits the config ({@link SbConfig}); nothing here touches a running build (a build reads its settings when it starts).
 */
final class SettingsTab implements ScreenTab {
    private static final Box NONE = new Box(0, 0, 0, 0);

    private final Field search = new Field("Search settings...", 32);
    private final Btn resetAll = new Btn("Reset all", false);
    private final Btn editLayout = new Btn("Edit HUD layout", false);
    private final Scroll scroll = new Scroll(Layouts.SET_ROW);
    private final Runnable onEditLayout;

    /** The setting whose value is being typed, and what has been typed so far. */
    private Setting<?> editing;
    private final StringBuilder buf = new StringBuilder();
    private Box editBox = NONE;
    /** The slider being dragged. */
    private Setting<?> dragging;
    /** The open drop-down, and where its button was drawn last frame. */
    private Setting<?> dropdown;
    private Box dropdownBox = NONE;
    private long resetArmedUntil;
    private ListPage list;

    SettingsTab(Runnable onEditLayout) {
        this.onEditLayout = onEditLayout;
        editLayout.tip = "Drag the three HUD panels (progress, info, collect list) where you want them, change their size, switch them on or off. Esc or Done leaves it.";
    }

    @Override
    public void opened() {
        scroll.reset();
        list = null;
        editing = null;
        dropdown = null;
    }

    @Override
    public boolean capturesKeys() {
        return search.focused() || editing != null || (list != null && list.input.focused());
    }

    @Override
    public boolean handleEscape() {
        if (dropdown != null) {
            dropdown = null;
            return true;
        }
        if (list != null) {
            list = null;
            return true;
        }
        return false;
    }

    /** Dev tests: what the search box holds. */
    String searchText() {
        return search.text();
    }

    /** Dev screenshots: type into the search box. */
    void typeSearch(String text) {
        search.setText(text);
    }

    /** Dev screenshots: open the list page of a setting. */
    void openList(String name) {
        Setting<?> s = SbConfig.get().find(name);
        if (s instanceof BlockListSetting || s instanceof StringListSetting) list = new ListPage(s);
    }

    /** Dev tests: where a setting's control was drawn last frame (null when it is not on the screen). */
    Box controlOf(String name) {
        return controls.get(name);
    }

    /** Dev tests: option {@code i} of the open drop-down. */
    Box optionBox(int i) {
        Box b = dropdownBounds();
        return new Box(b.x() + 2, b.y() + 2 + i * OPTION_H, b.w() - 4, OPTION_H);
    }

    /** Dev tests: the add box of the open list page (null when no list page is open). */
    Box listInputBox() {
        return list == null ? null : list.inputBox;
    }

    private final java.util.Map<String, Box> controls = new java.util.HashMap<>();

    /** Dev screenshots: scroll to a section. */
    void scrollTo(int pixels) {
        pendingJump = pixels; // (the screen calls opened() when it is shown, which would put the list back to the top: the jump waits for the first frame)
    }

    private int pendingJump = -1;

    // ================================================================================================ the page

    private record Row(String header, Setting<?> setting) {
    }

    @Override
    public void render(Px p, UiInput in, Box c, Tip tip) {
        if (list != null) {
            list.render(p, in, c, tip);
            return;
        }
        Layouts.SettingsPage lay = Layouts.settings(c.w(), c.h());
        Box searchBox = lay.search().offset(c.x(), c.y()), resetBox = lay.resetAll().offset(c.x(), c.y());
        Box view = lay.list().offset(c.x(), c.y()), footer = lay.footer().offset(c.x(), c.y());

        // a click anywhere but on the search box takes the typing away from it (a click on a value box then types a number, not into the search box too)
        if (in.clicked && !in.over(searchBox)) search.blur();
        // a click anywhere but on the box being typed in ends the typing (the value is applied)
        if (editing != null && in.clicked && !editBox.contains(in.mx, in.my)) commitEdit();
        if (editing != null) feedEdit(in);
        // an open drop-down takes the click before the rows see it
        if (dropdown != null && in.clicked) clickDropdown(in);

        search.render(p, in, searchBox);
        boolean armed = System.nanoTime() < resetArmedUntil;
        resetAll.label = armed ? "Click again" : "Reset all";
        resetAll.tip = "Puts every setting back to its default. The HUD layout is separate (Edit HUD layout > Reset).";
        if (resetAll.render(p, in, resetBox, tip)) {
            if (armed) {
                SbConfig.get().resetAll();
                resetArmedUntil = 0;
                editing = null;
            } else {
                resetArmedUntil = System.nanoTime() + 3_000_000_000L;
            }
        }

        // ---- the list
        String q = search.text().trim().toLowerCase(Locale.ROOT);
        List<Row> rows = rows(q);
        controls.clear();
        int total = 0;
        for (int i = 0; i < rows.size(); i++) total += height(rows, i);
        if (pendingJump >= 0) {
            scroll.jump(pendingJump);
            pendingJump = -1;
        }
        scroll.begin(p, in, view, total);
        int y = view.y() - scroll.offset();
        boolean mouseOk = in.over(view);
        boolean openDropdownSeen = false;
        for (int i = 0; i < rows.size(); i++) {
            int h = height(rows, i);
            Row r = rows.get(i);
            Box rowBox = new Box(view.x(), y, view.w(), h);
            if (Scroll.visible(rowBox, view)) {
                if (r.header() != null) header(p, r.header(), rowBox, i == 0);
                else if (setting(p, in, tip, r.setting(), new Box(view.x(), y, view.w(), Layouts.SET_ROW), mouseOk)) openDropdownSeen = true;
            }
            y += h;
        }
        if (rows.isEmpty()) p.text("No setting matches \"" + search.text().trim() + "\".", view.x(), view.y() + 4, Pal.DIM2, false);
        scroll.end(p, in, view, total);
        if (!openDropdownSeen) dropdown = null;

        // ---- the footer
        if (editLayout.render(p, in, new Box(footer.x(), footer.y(), Math.min(editLayout.idealWidth(p), footer.w()), footer.h()), tip)) onEditLayout.run();
        String where = "config/smartbuilder.json";
        int wx = footer.x() + editLayout.idealWidth(p) + 10;
        if (footer.right() - wx >= p.width(where)) p.textRight(where, footer.right(), footer.y() + (footer.h() - 8) / 2, Pal.DIM2, false);

        if (dropdown != null) drawDropdown(p, in, c);
    }

    private List<Row> rows(String q) {
        List<Row> out = new ArrayList<>();
        for (var e : SbConfig.get().groups().entrySet()) {
            List<Row> mine = new ArrayList<>();
            for (Setting<?> s : e.getValue()) if (matches(s, q)) mine.add(new Row(null, s));
            if (mine.isEmpty()) continue;
            out.add(new Row(e.getKey(), null));
            out.addAll(mine);
        }
        return out;
    }

    private static boolean matches(Setting<?> s, String q) {
        return q.isEmpty() || s.name.contains(q) || s.label().toLowerCase(Locale.ROOT).contains(q) || s.description.toLowerCase(Locale.ROOT).contains(q);
    }

    private static int height(List<Row> rows, int i) {
        return rows.get(i).header() != null ? Layouts.SET_HEAD + (i == 0 ? 0 : Layouts.SET_SECTION_GAP) : Layouts.SET_ROW;
    }

    private void header(Px p, String title, Box row, boolean first) {
        int top = row.y() + (first ? 0 : Layouts.SET_SECTION_GAP);
        p.bold(title, row.x(), top + 2, Pal.TXT, false);
        p.fill(row.x(), top + Layouts.SET_HEAD - 3, Math.max(0, row.w() - Layouts.SCROLL_LANE), 1, Pal.LINE);
    }

    // ================================================================================================ one setting

    /** Draws and handles one row. True when this row's drop-down is the open one. */
    @SuppressWarnings("unchecked")
    private boolean setting(Px p, UiInput in, Tip tip, Setting<?> s, Box row, boolean mouseOk) {
        int controlW = controlWidth(p, s);
        Layouts.SettingRow lay = Layouts.settingRow(row, controlW);
        Box ctl = lay.control();
        controls.put(s.name, ctl);
        boolean changed = !s.isDefault();
        p.text(p.fit(s.label(), lay.label().w()), lay.label().x(), row.y() + (row.h() - 8) / 2, changed ? Pal.TXT : Pal.DIM, false);
        boolean overRow = mouseOk && in.over(row) && dropdown == null;
        if (overRow) {
            tip.offer(s.label() + "   (" + s.name + ")", s.description + "\nDefault: " + s.defaultText() + (changed ? "   Right-click to put it back." : ""));
            if (in.rightClicked && changed) {
                s.reset();
                if (editing == s) editing = null;
            }
        }
        boolean open = false;
        if (s instanceof BoolSetting b) {
            Box sw = new Box(ctl.right() - 30, ctl.y(), 30, ctl.h());
            boolean on = b.get();
            boolean over = mouseOk && in.over(sw);
            if (mouseOk && in.takeClick(sw)) {
                b.set(!on);
                on = !on;
                UiHooks.clickSound();
            }
            if (on) p.fill(sw.x() + 1, sw.y() + 1, sw.w() - 2, sw.h() - 2, Pal.SEL);
            p.border(sw.x(), sw.y(), sw.w(), sw.h(), over ? Pal.BTN_LINE_HOVER : Pal.BTN_LINE);
            if (on) p.fill(sw.x() + 1, sw.y() + 1, 2, sw.h() - 2, Pal.TXT);
            String t = on ? "On" : "Off";
            p.text(t, sw.x() + (sw.w() - p.width(t)) / 2 + (on ? 1 : 0), sw.y() + (sw.h() - 8) / 2, on ? Pal.TXT : Pal.DIM2, false);
        } else if (s instanceof IntSetting || s instanceof DoubleSetting) {
            number(p, in, s, ctl, mouseOk);
        } else if (s instanceof EnumSetting<?> e) {
            open = dropdownButton(p, in, e, ctl, mouseOk);
        } else if (s instanceof ColorSetting cs) {
            color(p, in, cs, ctl, mouseOk);
        } else if (s instanceof BlockListSetting || s instanceof StringListSetting) {
            Box b = new Box(ctl.right() - Math.min(ctl.w(), 84), ctl.y(), Math.min(ctl.w(), 84), ctl.h());
            boolean over = mouseOk && in.over(b);
            if (mouseOk && in.takeClick(b)) {
                list = new ListPage(s);
                UiHooks.clickSound();
            }
            p.fill(b.x() + 1, b.y() + 1, b.w() - 2, b.h() - 2, over ? Pal.BTN_HOVER : 0);
            p.border(b.x(), b.y(), b.w(), b.h(), over ? Pal.BTN_LINE_HOVER : Pal.BTN_LINE);
            String t = s.valueText();
            p.text(t, b.x() + 5, b.y() + (b.h() - 8) / 2, Pal.TXT, false);
            p.textRight(">", b.right() - 5, b.y() + (b.h() - 8) / 2, Pal.DIM, false);
        }
        return open;
    }

    private static int controlWidth(Px p, Setting<?> s) {
        if (s instanceof BoolSetting) return 30;
        if (s instanceof IntSetting || s instanceof DoubleSetting) return 150;
        if (s instanceof ColorSetting) return 74;
        if (s instanceof EnumSetting<?> e) {
            int w = 0;
            for (Enum<?> c : e.choices()) w = Math.max(w, p.width(EnumSetting.display(c)));
            return Math.max(70, w + 22);
        }
        return 84;
    }

    // ---- numbers

    private void number(Px p, UiInput in, Setting<?> s, Box ctl, boolean mouseOk) {
        boolean isInt = s instanceof IntSetting;
        double lo = isInt ? ((IntSetting) s).sliderMin : ((DoubleSetting) s).sliderMin;
        double hi = isInt ? ((IntSetting) s).sliderMax : ((DoubleSetting) s).sliderMax;
        double v = isInt ? ((IntSetting) s).get() : ((DoubleSetting) s).get();
        Box sl = Layouts.sliderBox(ctl), vb = Layouts.valueBox(ctl);
        double frac = hi <= lo ? 0 : Math.max(0, Math.min(1, (v - lo) / (hi - lo)));
        Box track = new Box(sl.x(), sl.y() + (sl.h() - 4) / 2, sl.w(), 4);
        p.fill(track, Pal.TRACK);
        p.fill(track.x(), track.y(), (int) Math.round(track.w() * frac), track.h(), Pal.BTN_LINE_HOVER);
        int hx = track.x() + (int) Math.round((track.w() - 3) * frac);
        boolean overSlider = mouseOk && in.over(sl);
        p.fill(hx, sl.y(), 3, sl.h(), overSlider || dragging == s ? Pal.TXT : Pal.DIM);
        if (mouseOk && in.clicked && in.over(sl) && editing == null) {
            dragging = s;
            in.takeClick(sl);
        }
        if (dragging == s) {
            if (!in.down) {
                dragging = null;
            } else {
                double f = Math.max(0, Math.min(1, (in.mx - track.x() - 1) / Math.max(1, track.w() - 3)));
                double raw = lo + f * (hi - lo);
                if (isInt) ((IntSetting) s).set((int) Math.round(raw));
                else {
                    double range = hi - lo;
                    double step = Math.pow(10, Math.floor(Math.log10(Math.max(1e-9, range / 100.0))));
                    ((DoubleSetting) s).set(Math.round(raw / step) * step);
                }
            }
        }
        // the value, typed on a click
        boolean editingThis = editing == s;
        boolean overValue = mouseOk && in.over(vb);
        if (!editingThis && mouseOk && in.takeClick(vb)) {
            beginEdit(s, s.valueText());
            editingThis = true;
        }
        if (editingThis) editBox = vb;
        p.fill(vb.x() + 1, vb.y() + 1, vb.w() - 2, vb.h() - 2, Pal.SIDE);
        p.border(vb.x(), vb.y(), vb.w(), vb.h(), editingThis ? Pal.BTN_LINE_HOVER : overValue ? Pal.BTN_LINE_HOVER : Pal.BTN_LINE);
        String shown = editingThis ? buf.toString() : s.valueText();
        int ty = vb.y() + (vb.h() - 8) / 2;
        if (editingThis) {
            String cut = shown;
            while (cut.length() > 1 && p.width(cut) > vb.w() - 8) cut = cut.substring(1);
            p.text(cut, vb.x() + 4, ty, Pal.TXT, false);
            if (((int) (in.time * 2)) % 2 == 0) p.fill(vb.x() + 4 + p.width(cut) + 1, ty - 1, 1, 10, Pal.TXT);
        } else {
            p.textRight(p.fit(shown, vb.w() - 8), vb.right() - 4, ty, Pal.TXT, false);
        }
    }

    // ---- colours

    private void color(Px p, UiInput in, ColorSetting cs, Box ctl, boolean mouseOk) {
        Box sw = new Box(ctl.x(), ctl.y(), 16, ctl.h());
        Box hex = new Box(ctl.x() + 20, ctl.y(), ctl.w() - 20, ctl.h());
        Box all = new Box(ctl.x(), ctl.y(), ctl.w(), ctl.h());
        boolean editingThis = editing == cs;
        boolean over = mouseOk && in.over(all);
        if (!editingThis && mouseOk && in.takeClick(all)) {
            beginEdit(cs, cs.get().hex());
            editingThis = true;
        }
        if (editingThis) editBox = all;
        Rgba c = cs.get();
        p.fill(sw.x() + 1, sw.y() + 1, sw.w() - 2, sw.h() - 2, 0xFF000000 | (c.r() << 16) | (c.g() << 8) | c.b());
        p.border(sw.x(), sw.y(), sw.w(), sw.h(), over || editingThis ? Pal.BTN_LINE_HOVER : Pal.BTN_LINE);
        p.fill(hex.x() + 1, hex.y() + 1, hex.w() - 2, hex.h() - 2, Pal.SIDE);
        p.border(hex.x(), hex.y(), hex.w(), hex.h(), over || editingThis ? Pal.BTN_LINE_HOVER : Pal.BTN_LINE);
        int ty = hex.y() + (hex.h() - 8) / 2;
        if (editingThis) {
            p.text(buf.toString(), hex.x() + 4, ty, Pal.TXT, false);
            if (((int) (in.time * 2)) % 2 == 0) p.fill(hex.x() + 4 + p.width(buf.toString()) + 1, ty - 1, 1, 10, Pal.TXT);
        } else {
            p.text(c.hex(), hex.x() + 4, ty, Pal.TXT, false);
        }
    }

    // ---- typed values

    private void beginEdit(Setting<?> s, String initial) {
        search.blur();
        editing = s;
        buf.setLength(0);
        buf.append(initial);
        dropdown = null;
    }

    private void feedEdit(UiInput in) {
        boolean color = editing instanceof ColorSetting;
        for (int i = 0; i < in.typed.length(); i++) {
            char ch = in.typed.charAt(i);
            boolean ok = color ? (Character.digit(ch, 16) >= 0 || ch == '#') : (Character.isDigit(ch) || ch == '.' || ch == '-');
            if (ok && buf.length() < (color ? 7 : 12)) buf.append(ch);
        }
        for (int key : new ArrayList<>(in.keys)) {
            if (key == GLFW.GLFW_KEY_BACKSPACE) {
                if (in.ctrl) buf.setLength(0);
                else if (buf.length() > 0) buf.setLength(buf.length() - 1);
            } else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                commitEdit();
                return;
            } else if (key == GLFW.GLFW_KEY_ESCAPE) {
                editing = null;
                return;
            }
        }
    }

    /** Applies what was typed (a value that cannot be read is dropped; one outside the allowed range is moved into it). */
    private void commitEdit() {
        Setting<?> s = editing;
        editing = null;
        if (s == null) return;
        String text = buf.toString().trim();
        try {
            if (s instanceof IntSetting i) i.set((int) Math.round(Double.parseDouble(text)));
            else if (s instanceof DoubleSetting d) d.set(Double.parseDouble(text));
            else if (s instanceof ColorSetting c) {
                Rgba v = Rgba.parseHex(text, c.get().a());
                if (v != null) c.set(v);
            }
        } catch (NumberFormatException ignored) {
            // not a number: the old value stays
        }
    }

    // ---- drop-downs

    private static final int OPTION_H = 12;

    @SuppressWarnings("unchecked")
    private boolean dropdownButton(Px p, UiInput in, EnumSetting<?> e, Box ctl, boolean mouseOk) {
        int w = ctl.w();
        Box b = new Box(ctl.right() - w, ctl.y(), w, ctl.h());
        boolean over = mouseOk && in.over(b);
        boolean open = dropdown == e;
        if (mouseOk && in.takeClick(b)) {
            dropdown = open ? null : e;
            open = dropdown == e;
            editing = null;
            UiHooks.clickSound();
        }
        if (open) dropdownBox = b;
        p.fill(b.x() + 1, b.y() + 1, b.w() - 2, b.h() - 2, over || open ? Pal.BTN_HOVER : 0);
        p.border(b.x(), b.y(), b.w(), b.h(), over || open ? Pal.BTN_LINE_HOVER : Pal.BTN_LINE);
        p.text(p.fit(EnumSetting.display(e.get()), b.w() - 18), b.x() + 5, b.y() + (b.h() - 8) / 2, Pal.TXT, false);
        triangle(p, b.right() - 10, b.y() + b.h() / 2 - 1, over || open ? Pal.TXT : Pal.DIM);
        return open;
    }

    /** A small 5 x 3 pixel arrow pointing down, drawn from pixels (the font has no reliable one). */
    private static void triangle(Px p, int x, int y, int color) {
        p.fill(x, y, 5, 1, color);
        p.fill(x + 1, y + 1, 3, 1, color);
        p.fill(x + 2, y + 2, 1, 1, color);
    }

    private Box dropdownBounds() {
        if (dropdown == null) return NONE;
        int n = ((EnumSetting<?>) dropdown).choices().length;
        return new Box(dropdownBox.x(), dropdownBox.bottom() + 1, dropdownBox.w(), n * OPTION_H + 2);
    }

    private void clickDropdown(UiInput in) {
        Box all = dropdownBounds();
        EnumSetting<?> e = (EnumSetting<?>) dropdown;
        if (all.contains(in.mx, in.my)) {
            int i = (int) ((in.my - all.y() - 1) / OPTION_H);
            Enum<?>[] choices = e.choices();
            if (i >= 0 && i < choices.length) {
                setEnum(e, choices[i]);
                UiHooks.clickSound();
            }
            in.takeClick(all);
            dropdown = null;
        } else if (!dropdownBox.contains(in.mx, in.my)) {
            dropdown = null; // a click elsewhere closes it (the click still goes on to what is under it)
        }
    }

    @SuppressWarnings("unchecked")
    private static void setEnum(EnumSetting<?> e, Enum<?> value) {
        ((Setting<Object>) (Setting<?>) e).set(value);
    }

    private void drawDropdown(Px p, UiInput in, Box page) {
        EnumSetting<?> e = (EnumSetting<?>) dropdown;
        Box b = dropdownBounds();
        if (b.bottom() > page.bottom() + 20) b = new Box(b.x(), dropdownBox.y() - b.h() - 1, b.w(), b.h()); // no room below: above
        p.raise(300f);
        p.fill(b.x(), b.y(), b.w(), b.h(), Pal.BLACK);
        p.fill(b.x() + 1, b.y() + 1, b.w() - 2, b.h() - 2, Pal.BG);
        p.border(b.x() + 1, b.y() + 1, b.w() - 2, b.h() - 2, Pal.BTN_LINE);
        Enum<?>[] choices = e.choices();
        for (int i = 0; i < choices.length; i++) {
            Box o = new Box(b.x() + 2, b.y() + 2 + i * OPTION_H, b.w() - 4, OPTION_H);
            boolean over = in.over(o);
            boolean current = choices[i] == e.get();
            if (over) p.fill(o, Pal.SEL);
            p.text(EnumSetting.display(choices[i]), o.x() + 4, o.y() + 2, current ? Pal.TXT : over ? Pal.TXT : Pal.DIM, false);
            if (current) p.fill(o.x(), o.y(), 2, o.h(), Pal.TXT);
        }
        p.lower();
    }

    // ================================================================================================ block lists and rules

    /** The page that edits one list: its entries (each with a remove x), a box to add one, and - for blocks - matching block ids to click. */
    private final class ListPage {
        private final Setting<?> setting;
        private final boolean blocks;
        final Field input;
        private final Btn back = new Btn("Back", false), add = new Btn("Add", false);
        private final Scroll entries = new Scroll(14);
        private String message = "";
        private boolean bad;
        private Box inputBox;

        ListPage(Setting<?> setting) {
            this.setting = setting;
            this.blocks = setting instanceof BlockListSetting;
            this.input = new Field(blocks ? "Block, e.g. cobblestone or minecraft:stone" : "from -> to, e.g. cobblestone -> stone", 80);
        }

        private List<String> lines() {
            if (blocks) return ((BlockListSetting) setting).ids();
            return new ArrayList<>(((StringListSetting) setting).get());
        }

        @SuppressWarnings("unchecked")
        private void store(List<String> lines) {
            if (blocks) {
                List<Block> out = new ArrayList<>();
                for (String id : lines) {
                    Identifier i = Identifier.tryParse(id);
                    if (i != null && Registries.BLOCK.containsId(i)) out.add(Registries.BLOCK.get(i));
                }
                ((BlockListSetting) setting).set(out);
            } else {
                ((StringListSetting) setting).set(lines);
            }
        }

        /** Adds what was typed (or clicked); sets {@link #message} when it cannot be added. */
        private void addText(String text) {
            String t = text.trim();
            if (t.isEmpty()) return;
            List<String> lines = lines();
            if (blocks) {
                String id = normalise(t);
                Identifier i = Identifier.tryParse(id);
                if (i == null || !Registries.BLOCK.containsId(i) || Registries.BLOCK.get(i) == Blocks.AIR) {
                    message = "\"" + t + "\" is not a block.";
                    bad = true;
                    return;
                }
                if (lines.contains(id)) {
                    message = id + " is in the list already.";
                    bad = true;
                    return;
                }
                lines.add(id);
            } else {
                String[] rule = FilterRules.parseRuleText(t);
                if (rule == null) {
                    message = "Write it as: from -> to";
                    bad = true;
                    return;
                }
                String from = normalise(rule[0]), to = normalise(rule[1]);
                for (String id : new String[]{from, to}) {
                    Identifier i = Identifier.tryParse(id);
                    if (i == null || !Registries.BLOCK.containsId(i)) {
                        message = "\"" + id + "\" is not a block.";
                        bad = true;
                        return;
                    }
                }
                lines.removeIf(l -> {
                    String[] r = FilterRules.parseRuleText(l);
                    return r != null && r[0].equals(from);
                });
                lines.add(FilterRules.ruleText(from, to));
            }
            store(lines);
            input.clear();
            message = "Added.";
            bad = false;
        }

        private String normalise(String id) {
            String t = id.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
            return t.contains(":") ? t : "minecraft:" + t;
        }

        void render(Px p, UiInput in, Box c, Tip tip) {
            int y = c.y();
            p.bold(setting.label(), c.x(), y + 3, Pal.TXT, false);
            Box backBox = new Box(c.right() - 44, y, 44, 14);
            if (back.render(p, in, backBox, tip)) {
                list = null;
                return;
            }
            y += 18;
            List<String> desc = p.wrap(setting.description, c.w());
            int shown = Math.min(3, desc.size());
            for (int i = 0; i < shown; i++) {
                String line = desc.get(i);
                if (i == shown - 1 && desc.size() > shown) line = p.fit(line + " ...", c.w());
                p.text(line, c.x(), y + i * 9, Pal.DIM2, false);
            }
            y += shown * 9 + 6;

            // the box to add one
            Box inBox = new Box(c.x(), y, c.w() - 44, 14), addBox = new Box(c.right() - 40, y, 40, 14);
            inputBox = inBox;
            boolean wasTyping = input.focused();
            if (input.render(p, in, inBox)) message = "";
            boolean submit = in.pressed(GLFW.GLFW_KEY_ENTER) || in.pressed(GLFW.GLFW_KEY_KP_ENTER); // (the box lets go of the focus on Enter, so it is asked before)
            if (add.render(p, in, addBox, tip) || (submit && wasTyping)) addText(input.text());
            y += 18;

            // block ids that match what is typed: click one to add it
            String q = input.text().trim().toLowerCase(Locale.ROOT);
            int suggestionRows = 0;
            if (blocks && !q.isEmpty()) {
                String needle = q.startsWith("minecraft:") ? q.substring(10) : q;
                List<String> found = new ArrayList<>();
                for (Identifier id : Registries.BLOCK.getIds()) {
                    if (id.getPath().contains(needle) && Registries.BLOCK.get(id) != Blocks.AIR) found.add(id.toString());
                    if (found.size() >= 4) break;
                }
                for (String id : found) {
                    Box row = new Box(c.x(), y, c.w(), 11);
                    boolean over = in.over(row);
                    if (in.takeClick(row)) {
                        addText(id);
                        UiHooks.clickSound();
                    }
                    p.text(p.fit(id, c.w() - 4), c.x() + 2, y + 1, over ? Pal.TXT : Pal.DIM, false);
                    y += 11;
                    suggestionRows++;
                }
            }
            if (suggestionRows == 0 && !message.isEmpty()) {
                p.text(p.fit(message, c.w()), c.x(), y + 1, bad ? Pal.BAD : Pal.DIM, false);
                y += 11;
            }
            y += 4;

            // the entries
            p.fill(c.x(), y, c.w(), 1, Pal.LINE);
            y += 4;
            Box view = new Box(c.x(), y, c.w(), Math.max(0, c.bottom() - y));
            List<String> lines = lines();
            if (lines.isEmpty()) {
                p.text("Nothing in the list yet.", view.x(), view.y() + 2, Pal.DIM2, false);
                return;
            }
            entries.begin(p, in, view, lines.size() * 14);
            int ry = view.y() - entries.offset();
            int removeAt = -1;
            for (int i = 0; i < lines.size(); i++, ry += 14) {
                Box row = new Box(view.x(), ry, view.w(), 14);
                if (!Scroll.visible(row, view)) continue;
                Box x = new Box(row.right() - Layouts.SCROLL_LANE - 14, ry, 14, 14);
                boolean overX = in.over(x) && in.over(view);
                if (in.over(view) && in.takeClick(x)) removeAt = i;
                String text = lines.get(i);
                String shownText = blocks ? name(text) : text;
                p.text(p.fit(shownText, row.w() - Layouts.SCROLL_LANE - 18), row.x() + 2, ry + 3, Pal.TXT, false);
                p.text("x", x.x() + 4, ry + 3, overX ? Pal.TXT : Pal.DIM2, false);
            }
            entries.end(p, in, view, lines.size() * 14);
            if (removeAt >= 0) {
                lines.remove(removeAt);
                store(lines);
            }
        }

        /** "Dirt (minecraft:dirt)" for a block id. */
        private String name(String id) {
            Identifier i = Identifier.tryParse(id);
            if (i == null || !Registries.BLOCK.containsId(i)) return id;
            return Registries.BLOCK.get(i).getName().getString() + "  " + id;
        }
    }
}
