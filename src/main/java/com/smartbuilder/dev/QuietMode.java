package com.smartbuilder.dev;

import com.smartbuilder.SmartBuilder;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.CloudRenderMode;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.GraphicsMode;
import net.minecraft.client.option.ParticlesMode;
import net.minecraft.sound.SoundCategory;

/**
 * DEV ONLY (never in the released jar). The owner works on the same PC while the test runs, so a test run must be as quiet as a game can be:
 * <ul>
 * <li>an unobtrusive window: {@code WindowQuietMixin} creates it unfocused and sends it to the back (never invisible any more - see its
 *     own class comment); the tiny size (320 x 240) is a program argument of the Gradle task;</li>
 * <li>the LOWEST settings: render distance 2, simulation distance 5, fast graphics, minimal particles, no clouds, no smooth lighting, no biome blend,
 *     no mipmaps, no entity shadows, no vsync, 60 frames per second at most, the sound off (the same values are written into {@code options.txt}
 *     before the game starts, so the very first world already uses them).</li>
 * </ul>
 * On by default for {@code gradlew runSelftest} and {@code runServertest}; {@code -Pvisible=true} turns the small window and the lowest settings off (the
 * property {@code smartbuilder.quiet} is then not set) - but NOT the part that matters for the owner's mouse and focus: every test run sets
 * {@code smartbuilder.nofocus}, so even a visible run never takes the focus and never grabs the mouse (LESSONS.md S6-20).
 *
 * <p>NOT below-normal CPU priority any more, on purpose. An earlier version lowered it (a quiet run should never win a fight with the
 * owner's own programs), but two jstack thread dumps of a real, otherwise-correct build (2026-09-27, NEW AUTO BREWER selftest) showed
 * the render thread - the one thread every one of our tick handlers runs on - asleep for MINUTES at a time even at ~10 % system CPU
 * load and with the screen locked (nobody even at the keyboard): Windows appears to defer a below-normal-priority process's own timers
 * on its own schedule, not just when something else needs the CPU. Neither making the window invisible nor visible-but-unfocused-and-
 * sent-to-back changed this - only priority did. A quiet run's own footprint is already tiny (render distance 2, fast graphics, no
 * sound, a 320x240 window nobody sees) and this project's own timeouts (see {@code BuildSelfTest}) are the safety net against a run
 * that takes unusually long; keeping normal priority for the reliability of the run itself is the better trade.
 */
public final class QuietMode {
    private QuietMode() {
    }

    private static boolean applied;

    public static boolean enabled() {
        return Boolean.getBoolean("smartbuilder.quiet");
    }

    /** Called by SelfTest.install and ServerTest.install (inside the game). */
    public static void install() {
        if (!enabled()) return;
        SmartBuilder.LOG.info("QUIET MODE: a tiny unfocused window at the back, lowest settings (add -Pvisible=true to the gradlew command to watch the run)");
        ClientTickEvents.END_CLIENT_TICK.register(QuietMode::onTick);
    }

    private static void onTick(MinecraftClient mc) {
        if (applied || mc.options == null) return;
        applied = true;
        try {
            apply(mc.options);
            SmartBuilder.LOG.info("QUIET MODE settings applied: render distance 2, simulation distance 5, fast graphics, minimal particles, sound off, max 60 fps");
        } catch (Throwable t) {
            SmartBuilder.LOG.warn("QUIET MODE: could not apply every setting: {}", t.toString());
        }
    }

    private static void apply(GameOptions o) {
        o.getViewDistance().setValue(2);
        o.getSimulationDistance().setValue(5);
        o.getGraphicsMode().setValue(GraphicsMode.FAST);
        o.getParticles().setValue(ParticlesMode.MINIMAL);
        o.getCloudRenderMode().setValue(CloudRenderMode.OFF);
        o.getAo().setValue(false);
        o.getBiomeBlendRadius().setValue(0);
        o.getMipmapLevels().setValue(0);
        o.getEntityShadows().setValue(false);
        o.getEntityDistanceScaling().setValue(0.5);
        o.getEnableVsync().setValue(false);
        o.getMaxFps().setValue(60);
        o.getSoundVolumeOption(SoundCategory.MASTER).setValue(0.0);
        o.pauseOnLostFocus = false;
    }
}
