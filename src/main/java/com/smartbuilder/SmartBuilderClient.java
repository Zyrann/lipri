package com.smartbuilder;

import com.smartbuilder.command.SmartBuilderCommand;
import com.smartbuilder.event.Ev;
import com.smartbuilder.render.DebugRender;
import com.smartbuilder.ui.UiHooks;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;

/**
 * SmartBuilder's one entry point (Fabric's {@code client} entry, {@code fabric.mod.json}). SmartBuilder is a standalone Fabric mod: it needs only Fabric API,
 * Litematica and MaLiLib. This registers the {@code /sb} commands, the key that opens the screen (it has to be registered before the game's options are built,
 * which this entry point is early enough for), the world and HUD drawing, and - for the development test runs only - starts the self-test harness.
 *
 * <p>The settings ({@code config/smartbuilder.json}) are NOT read here: they are read the first time something asks ({@code SbConfig.get()}), which is after every mod
 * has registered its blocks - an {@code ignore-blocks} entry of another mod must still be known when it is read.
 */
public class SmartBuilderClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        SmartBuilder.LOG.info("Initializing SmartBuilder {}", SmartBuilder.modVersion(SmartBuilder.MOD_ID));
        for (String line : SmartBuilder.environmentLines()) {
            SmartBuilder.LOG.info("  {}", line);
        }

        UiHooks.registerKey();
        Ev.init();
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> SmartBuilderCommand.register(dispatcher));
        DebugRender.init();
        // The interface (screen on a key, the three HUD panels, toasts). See UI.md.
        UiHooks.init();
        com.smartbuilder.runtime.RuntimeClasses.start();

        // Development only: `gradlew runSelftest` sets this property. The class is not in the released jar.
        if (System.getProperty("smartbuilder.selftest") != null) {
            try {
                Class.forName("com.smartbuilder.dev.SelfTest").getMethod("install").invoke(null);
            } catch (ReflectiveOperationException e) {
                SmartBuilder.LOG.error("Could not start the development self-test", e);
            }
        }

        // Development only: `gradlew runServertest` (the Paper + GrimAC test server must be running)
        if (System.getProperty("smartbuilder.servertest") != null) {
            try {
                Class.forName("com.smartbuilder.dev.ServerTest").getMethod("install").invoke(null);
            } catch (ReflectiveOperationException e) {
                SmartBuilder.LOG.error("Could not start the development server test", e);
            }
        }

        SmartBuilder.LOG.info("SmartBuilder loaded: command '/sb' registered, key J opens the screen.");
    }
}
