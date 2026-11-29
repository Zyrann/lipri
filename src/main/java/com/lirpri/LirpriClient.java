package com.lirpri;

import com.lirpri.command.LirpriCommand;
import com.lirpri.event.Ev;
import com.lirpri.render.DebugRender;
import com.lirpri.ui.UiHooks;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;

/**
 * Lirpri's one entry point (Fabric's {@code client} entry, {@code fabric.mod.json}). Lirpri is a standalone Fabric mod: it needs only Fabric API,
 * Litematica and MaLiLib. This registers the {@code /lipri} commands, the key that opens the screen (it has to be registered before the game's options are built,
 * which this entry point is early enough for), the world and HUD drawing, and - for the development test runs only - starts the self-test harness.
 *
 * <p>The settings ({@code config/lirpri.json}) are NOT read here: they are read the first time something asks ({@code SbConfig.get()}), which is after every mod
 * has registered its blocks - an {@code ignore-blocks} entry of another mod must still be known when it is read.
 */
public class LirpriClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        Lirpri.LOG.info("Initializing Lipri {}", Lirpri.modVersion(Lirpri.MOD_ID));
        for (String line : Lirpri.environmentLines()) {
            Lirpri.LOG.info("  {}", line);
        }

        UiHooks.registerKey();
        Ev.init();
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> LirpriCommand.register(dispatcher));
        DebugRender.init();
        // The interface (screen on a key, the three HUD panels, toasts). See UI.md.
        UiHooks.init();
        com.lirpri.runtime.RuntimeClasses.start();

        // Development only: `gradlew runSelftest` sets this property. The class is not in the released jar.
        if (System.getProperty("lirpri.selftest") != null) {
            try {
                Class.forName("com.lirpri.dev.SelfTest").getMethod("install").invoke(null);
            } catch (ReflectiveOperationException e) {
                Lirpri.LOG.error("Could not start the development self-test", e);
            }
        }

        // Development only: `gradlew runServertest` (the Paper + GrimAC test server must be running)
        if (System.getProperty("lirpri.servertest") != null) {
            try {
                Class.forName("com.lirpri.dev.ServerTest").getMethod("install").invoke(null);
            } catch (ReflectiveOperationException e) {
                Lirpri.LOG.error("Could not start the development server test", e);
            }
        }

        Lirpri.LOG.info("Lipri loaded: command '/lipri' registered, key J opens the screen.");
    }
}
