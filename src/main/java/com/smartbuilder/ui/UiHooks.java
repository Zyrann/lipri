package com.smartbuilder.ui;

import com.smartbuilder.event.Ev;
import com.smartbuilder.execute.BuildSession;
import com.smartbuilder.render.RawGui;
import com.smartbuilder.ui.draw.Px;
import com.smartbuilder.ui.core.HudLayout;
import com.smartbuilder.ui.core.Smooth;
import com.smartbuilder.ui.hud.HudStack;
import com.smartbuilder.ui.hud.ToastView;
import com.smartbuilder.ui.model.Toast;
import com.smartbuilder.ui.model.UiEvents;
import com.smartbuilder.ui.model.UiModel;
import com.smartbuilder.ui.screen.SmartBuilderScreen;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.util.InputUtil;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import org.lwjgl.glfw.GLFW;

/**
 * Where the interface plugs into the game: the key that opens the screen, the per-tick model update, the HUD panels and the toasts on the game's
 * HUD pass, and the sounds. Everything here is look-and-feel: it reads {@link UiModel} and never changes what a build does
 * (the only build call is pausing a running build while the screen is open, and resuming it when the screen closes).
 */
public final class UiHooks {
    private UiHooks() {
    }

    /**
     * The key that opens the screen. DEFAULT J, not B: B is unused by vanilla, but Xaero's Minimap uses it for "New Waypoint" in the
     * owner's game (read from the mod's jar), and J is free in vanilla, Xaero's minimap and world map and Simple Voice Chat.
     */
    public static KeyBinding openKey;

    /**
     * The key that pins the collect list (the items the build is short of) to the HUD, or takes it off again. DEFAULT K: free in vanilla, Litematica, the
     * Xaero mods and Simple Voice Chat (the self-test checks the default against every binding of the running game).
     */
    public static KeyBinding collectKey;

    private static long lastAdvanceNanos;
    /** Set when the SmartBuilder screen closed: the paused build is resumed once no screen is open any more. */
    private static boolean menuClosedPending;

    /**
     * Registers the keys. Must run BEFORE the game's options exist (Fabric's key binding registry refuses afterwards: "GameOptions has already been initialised"),
     * which is why it is called from the {@code client} entry point ({@link com.smartbuilder.SmartBuilderClient}) as the first thing it does.
     */
    public static void registerKey() {
        if (openKey == null) {
            openKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.smartbuilder.open", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_J, "key.categories.smartbuilder"));
        }
        if (collectKey == null) {
            collectKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.smartbuilder.collect", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, "key.categories.smartbuilder"));
        }
    }

    public static void init() {
        ClientTickEvents.END_CLIENT_TICK.register(UiHooks::onTick);
        Ev.HUD.add(UiHooks::onHud);
        UiEvents.configure(true, 5.5, UiHooks::playSound);
    }

    // ------------------------------------------------------------------------------------------------ the tick

    private static void onTick(MinecraftClient mc) {
        UiEvents.configure(UiConfig.toasts(), UiConfig.toastSeconds() + 0.5, UiHooks::playSound);
        UiModel.get().tick();
        if (mc.world == null || mc.player == null) {
            if (menuClosedPending) menuClosedPending = false;
            return;
        }
        while (openKey != null && openKey.wasPressed()) {
            if (mc.currentScreen == null) open(mc);
        }
        while (collectKey != null && collectKey.wasPressed()) {
            if (mc.currentScreen == null) UiModel.get().toggleCollect();
        }
        if (menuClosedPending && mc.currentScreen == null) {
            menuClosedPending = false;
            BuildSession.resumeAfterMenu();
        }
    }

    /** Opens the SmartBuilder screen (pausing a running build until it closes). */
    public static void open(MinecraftClient mc) {
        UiModel.get().touch();
        mc.setScreen(new SmartBuilderScreen());
    }

    /** The screen was closed ({@code Screen.removed}): the build it paused goes on as soon as no screen is open. */
    public static void menuClosed() {
        menuClosedPending = true;
    }

    // ------------------------------------------------------------------------------------------------ drawing on the game view

    /** Real seconds since the last time the toasts were advanced (called once per frame by whoever draws them first). */
    public static double advanceToasts() {
        long now = System.nanoTime();
        double dt = lastAdvanceNanos == 0 ? 0 : UiClock.step(lastAdvanceNanos, now);
        lastAdvanceNanos = now;
        UiEvents.TOASTS.update(dt);
        return dt;
    }

    /**
     * The HUD pass (the end of {@code InGameHud.render}): the three panels and the toasts, all on raw window pixels
     * ({@link RawGui}).
     */
    private static void onHud(DrawContext context, RenderTickCounter tickCounter) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null || mc.player == null || mc.options.hudHidden) return;
        RawGui.run(mc, () -> {
            if (!HudStack.layoutMode()) HudStack.render(new Px(context), false); // (the layout mode of the screen draws the panels itself)
            drawToasts(mc, context);
        });
    }

    private static void drawToasts(MinecraftClient mc, DrawContext context) {
        if (mc.currentScreen instanceof SmartBuilderScreen) return; // the screen draws the toasts itself
        long t0 = System.nanoTime();
        advanceToasts();
        if (UiEvents.TOASTS.isEmpty()) return;
        int k = Math.max(1, (int) Math.round(mc.getWindow().getScaleFactor()));
        Px p = new Px(context);
        p.raise(600f);
        p.scaled(k);
        int guiW = mc.getWindow().getFramebufferWidth() / k, guiH = mc.getWindow().getFramebufferHeight() / k;
        HudLayout.ToastSpot spot = toastSpot(guiW, guiH, k);
        ToastView.render(p, UiEvents.TOASTS, spot.right(), spot.top());
        p.endScaled();
        p.lower();
        p.flush();
        FrameCost.TOASTS.add(System.nanoTime() - t0);
    }

    private static final Smooth TOAST_TOP = new Smooth(ToastView.MARGIN, 0.05), TOAST_RIGHT = new Smooth(0, 0.05);
    private static boolean toastSpotSet;
    private static long lastSpotNanos;

    /**
     * Where the toasts go (GUI pixels): below the SmartBuilder HUD stack when it is in the way (the top right, by default), beside it when there is no room below, at the
     * usual margin when the stack is elsewhere - gliding when the stack grows or shrinks or the owner moves it, so a toast never jumps and never sits on a panel.
     *
     * @param k real pixels per GUI pixel the caller draws at
     */
    public static HudLayout.ToastSpot toastSpot(int guiW, int guiH, int k) {
        HudLayout.Rect hud = HudStack.bounds();
        HudLayout.Rect g = hud.isEmpty() ? hud : new HudLayout.Rect(hud.x() / k, hud.y() / k, (hud.w() + k - 1) / k, (hud.h() + k - 1) / k);
        HudLayout.ToastSpot want = HudLayout.toastSpot(g, guiW, guiH, ToastView.WIDTH, ToastView.MARGIN, ToastView.GAP * 2, 56);
        if (!toastSpotSet) {
            TOAST_TOP.snap(want.top());
            TOAST_RIGHT.snap(want.right());
            toastSpotSet = true;
        }
        long now = System.nanoTime();
        double dt = lastSpotNanos == 0 ? 0 : UiClock.step(lastSpotNanos, now);
        lastSpotNanos = now;
        TOAST_TOP.set(want.top());
        TOAST_RIGHT.set(want.right());
        return new HudLayout.ToastSpot((int) Math.round(TOAST_RIGHT.update(dt)), (int) Math.round(TOAST_TOP.update(dt)));
    }

    /** The y the toasts start at now (see {@link #toastSpot}). */
    public static int toastTop(int guiW, int guiH, int k) {
        return toastSpot(guiW, guiH, k).top();
    }

    // ------------------------------------------------------------------------------------------------ sounds

    private static void playSound(Toast t) {
        if (!UiConfig.sounds()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        float v = (float) UiConfig.soundVolume();
        if (v <= 0.01f || mc.getSoundManager() == null) return;
        switch (t.kind()) {
            case STARTED -> play(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f, v);
            case FINISHED, COLLECTED -> play(SoundEvents.BLOCK_NOTE_BLOCK_CHIME.value(), 1.25f, v);
            case PROBLEM, MISSING -> play(SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), 0.6f, v);
            default -> {
            }
        }
    }

    private static void play(SoundEvent sound, float pitch, float volume) {
        MinecraftClient.getInstance().getSoundManager().play(PositionedSoundInstance.master(sound, pitch, volume));
    }

    /** A click for the buttons of the screen (same volume rule). */
    public static void clickSound() {
        if (!UiConfig.sounds()) return;
        float v = (float) UiConfig.soundVolume();
        if (v > 0.01f) play(SoundEvents.UI_BUTTON_CLICK.value(), 1.1f, v * 0.6f);
    }
}
