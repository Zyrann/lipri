package com.smartbuilder.dev;

import com.smartbuilder.SmartBuilder;
import com.smartbuilder.execute.BuildSession;
import com.smartbuilder.config.SbConfig;
import com.smartbuilder.ui.FrameCost;
import com.smartbuilder.ui.UiHooks;
import com.smartbuilder.ui.hud.HudStyle;
import com.smartbuilder.ui.model.Toast;
import com.smartbuilder.ui.model.UiEvents;
import com.smartbuilder.ui.screen.SmartBuilderScreen;
import net.minecraft.client.MinecraftClient;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * DEV ONLY (never in the released jar). Runs INSIDE the real farm build of {@code gradlew runSelftest -Pui=farm} (see {@code BuildSelfTest}) and proves, on the
 * live build, what the interface promises:
 * <ol>
 * <li>opening the SmartBuilder screen pauses the running build, nothing is placed while it is open, and closing it carries the build on by itself;</li>
 * <li>the HUD panels and the toasts cost well under 1 ms of drawing per frame, measured over four 20 second windows of the farm build
 *     (UI on, off, on, off), together with the game's own frames per second in each window;</li>
 * <li>screenshots of the screen and the HUD made from the REAL numbers of the running build.</li>
 * </ol>
 * The build itself is never touched: its own end checks (every block exact) are what proves the interface did not change it.
 */
final class UiFarmProbe {
    interface Check {
        void check(String name, boolean ok, String detail);
    }

    private enum S { WAIT, A_ON, B_OFF, C_ON, D_OFF, MENU_OPEN, MENU_WAIT, MENU_CLOSE, MENU_RESUMED, SHOTS_WINDOW, SHOTS_HUD, SHOTS_DASH, SHOTS_MAT, SHOTS_SMALL, DONE }

    /** Ticks per measuring window (20 seconds). */
    private static final int WINDOW = 400;
    private static final int[][] SHOT_WINDOWS = {{1920, 1080, 2}, {1280, 720, 3}};

    private S state = S.WAIT;
    private int t;
    private final Path shotDir = Path.of(System.getProperty("smartbuilder.shotdir", "docs/screenshots"));
    private final List<Double> fpsSamples = new ArrayList<>();
    private final double[] fps = new double[4];
    private final double[] hudMs = new double[4], toastMs = new double[4], hudMax = new double[4];
    private int placedAtOpen;
    private int shotWindow;
    private boolean reported;

    boolean done() {
        return state == S.DONE;
    }

    void tick(MinecraftClient mc, BuildSession s, Check check) {
        if (state == S.DONE || s == null) return;
        t++;
        switch (state) {
            case WAIT -> {
                if (s.mode() == BuildSession.Mode.RUNNING && s.stats()[1] >= 40 && t > 60) {
                    // Keep the owner's requested cap during profiling too; FrameCost measures drawing directly.
                    mc.options.getMaxFps().setValue(60);
                    mc.options.getEnableVsync().setValue(false);
                    UiShots.setWindow(mc, 1280, 720, 2);
                    start(S.A_ON, mc);
                }
            }
            case A_ON -> measure(mc, 0, S.B_OFF, check);
            case B_OFF -> measure(mc, 1, S.C_ON, check);
            case C_ON -> measure(mc, 2, S.D_OFF, check);
            case D_OFF -> measure(mc, 3, S.MENU_OPEN, check);
            case MENU_OPEN -> {
                setUi(mc, true);
                placedAtOpen = (int) s.stats()[1];
                UiHooks.open(mc);
                SmartBuilder.LOG.info("UI FARM PROBE: screen opened with {} blocks placed", placedAtOpen);
                state = S.MENU_WAIT;
                t = 0;
            }
            case MENU_WAIT -> {
                if (t >= 40) {
                    boolean paused = s.mode() == BuildSession.Mode.PAUSED && BuildSession.menuHoldsBuild();
                    check.check("UI: opening the screen pauses a running build", paused, "mode " + s.mode() + ", reason '" + s.reason() + "'");
                    int placed = (int) s.stats()[1];
                    check.check("UI: nothing is placed while the screen is open", placed == placedAtOpen, placedAtOpen + " -> " + placed + " blocks");
                    check.check("UI: the build stayed paused the whole time the screen was open", s.mode() == BuildSession.Mode.PAUSED, String.valueOf(s.mode()));
                    state = S.MENU_CLOSE;
                    t = 0;
                }
            }
            case MENU_CLOSE -> {
                mc.setScreen(null);
                state = S.MENU_RESUMED;
                t = 0;
            }
            case MENU_RESUMED -> {
                if (s.mode() == BuildSession.Mode.RUNNING) {
                    check.check("UI: closing the screen carries the build on by itself", true, "running again after " + t + " ticks");
                    nextShots(mc);
                } else if (t > 120) {
                    check.check("UI: closing the screen carries the build on by itself", false, "still " + s.mode() + ": '" + s.reason() + "'");
                    nextShots(mc);
                }
            }
            case SHOTS_WINDOW -> {
                if (t == 1) UiShots.setWindow(mc, SHOT_WINDOWS[shotWindow][0], SHOT_WINDOWS[shotWindow][1], SHOT_WINDOWS[shotWindow][2]);
                if (t >= 60) {
                    state = S.SHOTS_HUD;
                    t = 0;
                    UiShots.stack();
                    UiShots.setHud(HudStyle.DETAILED);
                }
            }
            case SHOTS_HUD -> {
                if (t >= 80) {
                    UiShots.capture(mc, shotDir, "farm_hud_stack", SHOT_WINDOWS[shotWindow][2]);
                    UiEvents.post(new Toast(Toast.Kind.RESTOCK, "Restock trip", "Fetching 64 x Stone Bricks from a chest", List.of()), null);
                    UiHooks.open(mc);
                    state = S.SHOTS_DASH;
                    t = 0;
                }
            }
            case SHOTS_DASH -> {
                if (t >= 70) {
                    UiShots.capture(mc, shotDir, "farm_screen_dashboard", SHOT_WINDOWS[shotWindow][2]);
                    mc.setScreen(new SmartBuilderScreen().showing(1, true));
                    state = S.SHOTS_MAT;
                    t = 0;
                }
            }
            case SHOTS_MAT -> {
                if (t >= 70) {
                    UiShots.capture(mc, shotDir, "farm_screen_materials", SHOT_WINDOWS[shotWindow][2]);
                    mc.setScreen(null);
                    shotWindow++;
                    state = S.SHOTS_SMALL;
                    t = 0;
                }
            }
            case SHOTS_SMALL -> {
                if (t >= 40) {
                    if (shotWindow < SHOT_WINDOWS.length) {
                        state = S.SHOTS_WINDOW;
                        t = 0;
                    } else {
                        finish(mc, check);
                    }
                }
            }
            default -> {
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ measuring

    private void start(S next, MinecraftClient mc) {
        state = next;
        t = 0;
        fpsSamples.clear();
        FrameCost.HUD.reset();
        FrameCost.TOASTS.reset();
        setUi(mc, next == S.A_ON || next == S.C_ON);
    }

    /** Switches the whole interface on (HUD panels, toasts) or off. */
    private void setUi(MinecraftClient mc, boolean on) {
        // the whole SmartBuilder HUD stack (progress, info, collect list): the cost of ALL its panels is what is measured
        com.smartbuilder.ui.core.HudPlacements hud = SbConfig.get().hud();
        for (com.smartbuilder.ui.core.HudPlacements.Id id : com.smartbuilder.ui.core.HudPlacements.Id.values()) hud.set(id, hud.get(id).withVisible(on));
        SbConfig m = SbConfig.get();
        m.setValue("toasts", on);
    }

    private void measure(MinecraftClient mc, int window, S next, Check check) {
        boolean on = state == S.A_ON || state == S.C_ON;
        if (on && t % 100 == 5) UiEvents.post(Toast.of(Toast.Kind.INFO, "A toast on the screen while the build goes on (frame cost test)"), null); // keeps a toast showing
        if (t % 20 == 0) fpsSamples.add((double) mc.getCurrentFps());
        if (t < WINDOW) return;
        double sum = 0;
        for (double f : fpsSamples) sum += f;
        fps[window] = fpsSamples.isEmpty() ? 0 : sum / fpsSamples.size();
        hudMs[window] = FrameCost.HUD.averageMs();
        hudMax[window] = FrameCost.HUD.maxMs();
        toastMs[window] = FrameCost.TOASTS.averageMs();
        SmartBuilder.LOG.info("UI FARM PROBE window {} ({}): {} fps average, HUD {} ms (max {}), toasts {} ms, {} frames drawn", window, on ? "UI on" : "UI off",
            String.format(Locale.ROOT, "%.0f", fps[window]), String.format(Locale.ROOT, "%.3f", hudMs[window]), String.format(Locale.ROOT, "%.3f", hudMax[window]),
            String.format(Locale.ROOT, "%.3f", toastMs[window]),
            FrameCost.HUD.frames());
        start(next, mc);
    }

    private void nextShots(MinecraftClient mc) {
        setUi(mc, true);
        shotWindow = 0;
        state = S.SHOTS_WINDOW;
        t = 0;
    }

    private void finish(MinecraftClient mc, Check check) {
        if (reported) return;
        reported = true;
        double onCost = (hudMs[0] + toastMs[0] + hudMs[2] + toastMs[2]) / 2;
        double hudCost = (hudMs[0] + hudMs[2]) / 2;
        String detail = String.format(Locale.ROOT, "HUD %.3f ms + toasts %.3f ms per frame (averages over the two 20 s windows with the UI on; worst single frame: HUD %.2f ms)",
            (hudMs[0] + hudMs[2]) / 2, (toastMs[0] + toastMs[2]) / 2, Math.max(hudMax[0], hudMax[2]));
        check.check("UI cost: the HUD panels draw in under 1 ms per frame", hudCost < 1.0, detail);
        check.check("UI cost: everything the interface draws on the game view (with toasts) stays under 1 ms per frame", onCost < 1.0, detail);
        double fpsOn = (fps[0] + fps[2]) / 2, fpsOff = (fps[1] + fps[3]) / 2;
        String fpsText = String.format(Locale.ROOT, "%.0f fps with the interface, %.0f fps without (windows on/off/on/off: %.0f / %.0f / %.0f / %.0f)", fpsOn, fpsOff, fps[0], fps[1], fps[2], fps[3]);
        // At the requested 60 fps cap, this A/B only detects large regressions; the draw meter measures actual UI cost.
        double addedMs = fpsOn > 0 && fpsOff > 0 ? 1000.0 / fpsOn - 1000.0 / fpsOff : 0;
        // The precise cost is the draw meter above (< 1 ms). This A/B is a noisy sanity bound (two runs gave 0.5 and 1.0 ms on the same code: the
        // frames of a window that is behind other windows vary by that much), so only something clearly wrong (> 2 ms) fails it.
        check.check("UI FPS: the interface adds less than 2 ms to a frame during the farm build (sanity bound; the meter above is the exact cost)", addedMs < 2.0,
            fpsText + String.format(Locale.ROOT, " = %.2f ms more per frame (%.1f %% of a 60 fps frame)", addedMs, addedMs / (1000.0 / 60) * 100));
        SmartBuilder.LOG.info("UI FARM PROBE FPS: {}", fpsText);
        check.check("UI profiling keeps the requested 60 FPS limit", mc.options.getMaxFps().getValue() == 60,
            "max FPS " + mc.options.getMaxFps().getValue());
        mc.options.getMaxFps().setValue(60);
        setUi(mc, true);
        state = S.DONE;
    }
}
