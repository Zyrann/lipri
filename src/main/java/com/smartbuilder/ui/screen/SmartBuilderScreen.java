package com.smartbuilder.ui.screen;

import com.smartbuilder.execute.BuildSession;
import com.smartbuilder.ui.UiClock;
import com.smartbuilder.ui.UiHooks;
import com.smartbuilder.ui.core.Box;
import com.smartbuilder.ui.core.Layouts;
import com.smartbuilder.ui.core.Smooth;
import com.smartbuilder.ui.draw.Pal;
import com.smartbuilder.ui.draw.Px;
import com.smartbuilder.ui.hud.ToastView;
import com.smartbuilder.ui.model.UiEvents;
import com.smartbuilder.ui.model.UiModel;
import com.smartbuilder.ui.widgets.Tip;
import com.smartbuilder.ui.widgets.UiInput;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * The SmartBuilder screen (opened with the key from Controls, J by default, or {@code /sb gui}). A flat dark panel with the game's own black-and-grey edge on a flat
 * veil over the game (no blur): a sidebar of text tabs (a strip along the top in a narrow window) and the tab's page. Everything sits on the GUI pixel grid; where
 * things go is decided by {@link Layouts}. Opening it fades in over about 120 ms and nothing else moves.
 *
 * <p>While it is open a running build is paused (a screen takes the keyboard and mouse, so the builder could not move anyway) and carries on by itself when the
 * screen closes: see {@link BuildSession#pauseForMenu}. The game itself does not pause (single-player stays live, like the inventory).
 */
public class SmartBuilderScreen extends Screen {
    private static final String[] TABS = {"Dashboard", "Materials", "Settings", "Problems", "Tweaks", "Presets", "History"};
    private static final String[] TABS_SHORT = {"Dash", "Items", "Setup", "Issues", "Edit", "Presets", "Log"};

    private final UiInput in = new UiInput();
    private final Tip tip = new Tip();
    private final Smooth open = new Smooth(0, 0.035);
    private final Smooth[] hover = new Smooth[TABS.length];
    private final ScreenTab[] tabs = {
        new DashboardTab(), new MaterialsTab(),
        new SettingsTab(this::enterLayoutMode),
        new ProblemsTab(),
        new TweaksTab(), new PresetsTab(),
        new PlaceholderTab("History", "Your past builds: how long they took and what was left for you.")};
    private int selected;
    /** The HUD layout mode (Settings > Edit HUD layout) while it is on; null otherwise. */
    private HudLayoutMode layout;
    private boolean opened;
    private long lastNanos;
    private double time;
    /** Dev screenshots: no opening fade. */
    private boolean instant;
    /** Dev screenshots only: the mouse is at this point (GUI pixels) instead of where the real cursor is. Null = the real cursor. */
    private double[] forcedMouse;
    private int scrollNotches;
    private boolean hoverTable;
    private int hoverRow = -1;
    private String hoverName;

    /** Dev screenshots: select a Tweaks subpage using real fixture data. */
    public Box tweakControl(String key) { return ((TweaksTab)tabs[4]).control(key); }
    public SmartBuilderScreen tweakPage(String page) { ((TweaksTab)tabs[4]).showPage(page); return this; }

    public SmartBuilderScreen() {
        super(Text.literal("Lipri"));
        for (int i = 0; i < hover.length; i++) hover[i] = new Smooth(0, 0.03);
    }

    /** Dev screenshots: put the (virtual) mouse over the first item tile of the materials tab, so its tooltip shows. */
    public SmartBuilderScreen hoverFirstTile() {
        Box t = ((MaterialsTab) tabs[1]).firstTile();
        forcedMouse = t == null ? null : new double[]{t.x() + t.w() / 2.0, t.y() + t.h() / 2.0};
        return this;
    }

    /** Dev screenshots: the (virtual) mouse over the Dashboard's "short on" table, which is scrolled down by this many wheel notches (one per frame). */
    public SmartBuilderScreen scrollingTable(int notches) {
        scrollNotches = notches;
        hoverTable = true;
        return this;
    }

    /** Dev screenshots: the (virtual) mouse over this row (0 = the first) of the Dashboard's "short on" table, so the tooltip of its item shows. */
    public SmartBuilderScreen hoverTableRow(int row) {
        hoverRow = row;
        return this;
    }

    /** Dev screenshots: the (virtual) mouse over the Materials tile of the item with this name, so its tooltip shows. */
    public SmartBuilderScreen hoverTile(String itemName) {
        hoverName = itemName;
        return this;
    }

    /** Dev screenshots: type into the materials tab's search box. */
    public SmartBuilderScreen searching(String text) {
        ((MaterialsTab) tabs[1]).typeSearch(text);
        return this;
    }

    /** Dev screenshots: type into the settings page's search box. */
    public SmartBuilderScreen searchingSettings(String text) {
        ((SettingsTab) tabs[2]).typeSearch(text);
        return this;
    }

    /** Dev screenshots: open the list page of a setting (a block list or the replace rules). */
    public SmartBuilderScreen settingsList(String name) {
        ((SettingsTab) tabs[2]).openList(name);
        return this;
    }

    /** Dev screenshots: the settings page scrolled down by this many rows. */
    public SmartBuilderScreen settingsScrolled(int pixels) {
        ((SettingsTab) tabs[2]).scrollTo(pixels);
        return this;
    }

    /** Dev tests: where a setting's control is on the settings page (GUI pixels), or null. */
    public Box settingControl(String name) {
        return ((SettingsTab) tabs[2]).controlOf(name);
    }

    /** Dev tests: option {@code i} of the open drop-down of the settings page. */
    public Box settingOption(int i) {
        return ((SettingsTab) tabs[2]).optionBox(i);
    }

    /** Dev tests: what the settings page's search box holds. */
    public String settingsSearchText() {
        return ((SettingsTab) tabs[2]).searchText();
    }

    /** Dev tests: the add box of the open list page of the settings, or null. */
    public Box settingListInput() {
        return ((SettingsTab) tabs[2]).listInputBox();
    }

    /** Dev tests: the (virtual) mouse is at this point (GUI pixels) from now on. */
    public SmartBuilderScreen pointAt(double x, double y) {
        forcedMouse = new double[]{x, y};
        return this;
    }

    /** Dev tests: is the HUD layout mode on? */
    public boolean inLayout() {
        return layout != null;
    }

    /** Dev screenshots: start in the HUD layout mode with this panel selected. */
    public SmartBuilderScreen inLayoutMode(com.smartbuilder.ui.core.HudPlacements.Id selected) {
        enterLayoutMode();
        layout.select(selected);
        return this;
    }

    private void enterLayoutMode() {
        layout = new HudLayoutMode();
        com.smartbuilder.ui.hud.HudStack.setLayoutMode(true);
    }

    private void leaveLayoutMode() {
        layout = null;
        com.smartbuilder.ui.hud.HudStack.setLayoutMode(false);
        com.smartbuilder.config.SbConfig.flush();
    }

    /** Dev screenshots: show tab {@code tab} without the opening fade. */
    public SmartBuilderScreen showing(int tab, boolean noAnimation) {
        selected = Math.max(0, Math.min(tabs.length - 1, tab));
        instant = noAnimation;
        return this;
    }

    @Override
    protected void init() {
        if (!opened) {
            opened = true;
            BuildSession.pauseForMenu();
            UiModel.get().touch();
            tabs[selected].opened();
        }
    }

    @Override
    public void removed() {
        com.smartbuilder.ui.hud.HudStack.setLayoutMode(false);
        com.smartbuilder.config.SbConfig.flush(); // the settings and the layout are saved when the screen closes
        UiHooks.menuClosed();
    }

    /** The game keeps running behind the screen (the build is paused, the world is not). */
    @Override
    public boolean shouldPause() {
        return false;
    }

    // ------------------------------------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            in.clicked = true;
            in.down = true;
        } else if (button == 1) {
            in.rightClicked = true;
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0) {
            in.down = false;
            in.released = true;
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        in.scroll += verticalAmount;
        return true;
    }

    @Override
    public boolean charTyped(char chr, int modifiers) {
        in.typed.append(chr);
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        in.keys.add(keyCode);
        in.ctrl = (modifiers & GLFW.GLFW_MOD_CONTROL) != 0;
        in.shift = (modifiers & GLFW.GLFW_MOD_SHIFT) != 0;
        if (layout != null) { // the layout mode: Escape leaves it, the arrow keys nudge a panel
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) leaveLayoutMode();
            return true;
        }
        if (tabs[selected].capturesKeys()) return true; // the search box has it (Escape unfocuses it first)
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && tabs[selected].handleEscape()) return true; // a drop-down or a list page closes first
        if (keyCode == GLFW.GLFW_KEY_ESCAPE || (UiHooks.openKey != null && UiHooks.openKey.matchesKey(keyCode, scanCode))) {
            close();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_RIGHT || keyCode == GLFW.GLFW_KEY_TAB && !in.shift) selectTab((selected + 1) % tabs.length);
        else if (keyCode == GLFW.GLFW_KEY_LEFT || keyCode == GLFW.GLFW_KEY_TAB) selectTab((selected + tabs.length - 1) % tabs.length);
        return true;
    }

    private void selectTab(int index) {
        if (index != selected) {
            selected = index;
            tabs[selected].opened();
            UiHooks.clickSound();
        }
    }

    // ------------------------------------------------------------------------------------------------ drawing

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();
        UiModel.get().touch();
        long now = System.nanoTime();
        double dt = lastNanos == 0 || instant ? 1.0 / 60 : UiClock.step(lastNanos, now);
        lastNanos = now;
        time += dt;
        in.dt = dt;
        in.time = time;
        UiHooks.advanceToasts();

        // the exact mouse position (not the whole-pixel one the game hands over), in GUI pixels
        double mx = mc.mouse.getX() * (double) mc.getWindow().getScaledWidth() / (double) mc.getWindow().getWidth();
        double my = mc.mouse.getY() * (double) mc.getWindow().getScaledHeight() / (double) mc.getWindow().getHeight();
        if (hoverTable && tabs[selected] instanceof DashboardTab d && d.tableBox() != null) {
            forcedMouse = new double[]{d.tableBox().x() + d.tableBox().w() / 2.0, d.tableBox().y() + d.tableBox().h() / 2.0};
            if (scrollNotches > 0) {
                in.scroll -= 1; // one wheel notch down per frame
                scrollNotches--;
            }
        }
        if (hoverRow >= 0 && tabs[selected] instanceof DashboardTab d && d.tableBox() != null) {
            forcedMouse = new double[]{d.tableBox().x() + 9, d.tableBox().y() + hoverRow * 20 + 9};
        }
        if (hoverName != null && tabs[selected] instanceof MaterialsTab m && m.tileOf(hoverName) != null) {
            Box t = m.tileOf(hoverName);
            forcedMouse = new double[]{t.x() + t.w() / 2.0, t.y() + t.h() / 2.0};
        }
        in.mx = forcedMouse != null ? forcedMouse[0] : mx;
        in.my = forcedMouse != null ? forcedMouse[1] : my;

        if (instant) open.snap(1);
        open.set(1);
        double o = open.update(dt);

        Px p = new Px(context);
        p.alpha(o);
        if (layout != null) {
            p.fill(0, 0, width, height, 0x38000000); // lighter: the game is what the panels are placed on
            p.alpha(1);
            if (layout.render(context, p, in, width, height, tip)) leaveLayoutMode();
            tip.draw(p, in, new Box(0, 0, width, height));
            p.flush();
            in.endFrame();
            return;
        }
        p.fill(0, 0, width, height, Pal.VEIL); // flat: no blur
        Layouts.Fit fit = Layouts.fit(width, height);
        panel(p, fit);
        p.alpha(1);
        tip.draw(p, in, new Box(0, 0, width, height));
        p.raise(600f);
        int k = Math.max(1, (int) Math.round(mc.getWindow().getScaleFactor()));
        com.smartbuilder.ui.core.HudLayout.ToastSpot spot = UiHooks.toastSpot(width, height, k);
        ToastView.render(p, UiEvents.TOASTS, spot.right(), spot.top());
        p.lower();
        p.flush();
        in.endFrame();
    }

    private void panel(Px p, Layouts.Fit f) {
        // the panel: a black outer edge, a grey inner edge, the flat fill
        p.fill(f.x(), f.y(), f.w(), f.h(), Pal.BLACK);
        p.fill(f.x() + 1, f.y() + 1, f.w() - 2, f.h() - 2, Pal.EDGE);
        p.fill(f.x() + 2, f.y() + 2, f.w() - 4, f.h() - 4, Pal.BG);
        Box t = f.tabs();
        if (f.sidebar()) sidebar(p, f, t);
        else strip(p, f, t);
        Box content = f.content();
        tabs[selected].render(p, in, content, tip);
        footer(p, f);
    }

    private void sidebar(Px p, Layouts.Fit f, Box t) {
        p.fill(t.x(), t.y(), t.w(), t.h(), Pal.SIDE);
        p.fill(t.right(), t.y(), 1, t.h(), Pal.LINE);
        p.bold("Lipri", t.x() + 10, t.y() + 10, Pal.TXT, false);
        for (int i = 0; i < TABS.length; i++) {
            Box row = new Box(t.x(), t.y() + 34 + i * 16, t.w(), 16);
            tabRow(p, i, row, TABS[i], 14, true);
        }
        // how to close it, and why a running build is quiet: dim, bottom of the sidebar, as many short lines as it needs
        java.util.List<String> lines = p.wrap(hint(), t.w() - 20);
        int y = t.bottom() - 10 - lines.size() * 9 + 1;
        for (String l : lines) {
            if (y > t.y() + 34 + TABS.length * 16 + 4) p.text(l, t.x() + 10, y, Pal.DIM2, false);
            y += 9;
        }
    }

    private static String hint() {
        String key = UiHooks.openKey == null ? "J" : UiHooks.openKey.getBoundKeyLocalizedText().getString();
        return BuildSession.menuHoldsBuild() ? "The build is paused while this is open. " + key + " or Esc closes it." : key + " or Esc closes this screen.";
    }

    private void strip(Px p, Layouts.Fit f, Box t) {
        p.fill(t.x(), t.y(), t.w(), t.h(), Pal.SIDE);
        p.fill(t.x(), t.bottom(), t.w(), 1, Pal.LINE);
        // as wide as it can be: full names with room, else the short names
        int full = 0, small = 0;
        for (int i = 0; i < TABS.length; i++) {
            full += p.width(TABS[i]);
            small += p.width(TABS_SHORT[i]);
        }
        boolean useFull = full + TABS.length * 12 <= t.w();
        String[] names = useFull ? TABS : TABS_SHORT;
        int sum = useFull ? full : small;
        int pad = Math.max(2, Math.min(8, (t.w() - sum) / (TABS.length * 2)));
        int x = t.x() + Math.max(0, (t.w() - sum - TABS.length * pad * 2) / 2);
        for (int i = 0; i < TABS.length; i++) {
            int w = p.width(names[i]) + pad * 2;
            tabRow(p, i, new Box(x, t.y(), w, t.h()), names[i], pad, false);
            x += w;
        }
    }

    private void tabRow(Px p, int i, Box row, String label, int pad, boolean vertical) {
        boolean sel = i == selected;
        boolean over = in.over(row);
        hover[i].set(over && !sel ? 1 : 0);
        double h = hover[i].update(in.dt);
        if (sel) p.fill(row, Pal.SEL);
        else p.fill(row, Pal.mulAlpha(Pal.SEL, h));
        if (sel) {
            if (vertical) p.fill(row.x(), row.y(), 2, row.h(), Pal.TXT);
            else p.fill(row.x(), row.bottom() - 1, row.w(), 1, Pal.TXT);
        }
        p.text(label, row.x() + pad, row.y() + (row.h() - 8) / 2, sel ? Pal.TXT : Pal.lerp(Pal.DIM, Pal.TXT, h), false);
        if (in.takeClick(row)) selectTab(i);
    }

    /** A narrow window (tabs in a strip): the one hint line along the bottom of the panel, when there is room for it. */
    private void footer(Px p, Layouts.Fit f) {
        if (f.sidebar()) return; // the sidebar carries it
        String hint = hint();
        Box c = f.content();
        int y = f.y() + f.h() - 2 - 10;
        int x = f.x() + 2 + Layouts.PAD_SMALL;
        if (c.bottom() + 2 <= y && p.width(hint) <= c.w()) p.text(hint, x, y, Pal.DIM2, false);
    }

    @Override
    public void close() {
        super.close();
    }
}
