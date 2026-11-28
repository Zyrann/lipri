package com.smartbuilder.dev;

import com.smartbuilder.SmartBuilder;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import com.smartbuilder.event.Ev;
import com.smartbuilder.execute.MoveTrace;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.packet.s2c.play.GameMessageS2CPacket;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * DEV ONLY (never in the released jar; started by {@code gradlew runServertest}). The same builds as the single-player self-test
 * ({@link BuildSelfTest}), but on a REAL server: the Paper + GrimAC test server of {@code testserver/} (start it first). The test
 * player {@code SBTester} joins through the quick-play argument and must be an operator (the server's ops.json: see
 * {@code testserver/setup.ps1 -Op SBTester}); the course, the build area and the items are made with commands. GrimAC watches
 * every tick and reports anything a vanilla client could not do; read the server console / {@code testserver/server/logs/latest.log}.
 */
public final class ServerTest {
    private ServerTest() {
    }

    private static BuildSelfTest build;
    private static int ticks, joinedTicks;
    private static boolean finished;
    private static final AtomicInteger grimFlags = new AtomicInteger();

    public static void install() {
        SmartBuilder.LOG.info("SERVERTEST installed: the game joins localhost, builds the test scenarios there and exits.");
        ClientTickEvents.END_CLIENT_TICK.register(ServerTest::onTick);
        // Every anti-cheat flag that reaches the chat is written into the movement trace at that moment (an E row "GRIM-FLAG"), so the ticks around it can be read
        // without lining up clocks by hand (Stage 8, the Simulation investigation). The packet arrives on the network thread; MoveTrace.event is synchronized.
        Ev.PACKET_RECEIVE.add(p -> {
            if (p instanceof GameMessageS2CPacket m) {
                String text = m.content().getString();
                if (text.contains("Grim") && text.contains("SBTester failed ")) {
                    grimFlags.incrementAndGet();
                    MoveTrace.event("GRIM-FLAG", text);
                }
            }
        });
        QuietMode.install(); // unfocused window, lowest settings, normal CPU priority (see QuietMode)
        BreakStartAudit.install();
    }

    private static void onTick(MinecraftClient mc) {
        if (finished) return;
        ticks++;
        try {
            String desktopFailure = DesktopSafety.observe(mc);
            if (desktopFailure != null) {
                mc.mouse.unlockCursor();
                fail(mc, desktopFailure);
                return;
            }
            if (BreakStartAudit.failure() != null) {
                fail(mc, BreakStartAudit.failure());
                return;
            }
            if (mc.world == null || mc.player == null) {
                if (ticks > 20 * 120) fail(mc, "did not get into the world within 2 minutes (is the test server running on localhost:25565?)");
                return;
            }
            mc.options.pauseOnLostFocus = false;
            if (++joinedTicks == 100 && Boolean.getBoolean("smartbuilder.grimdebug") && mc.getNetworkHandler() != null) {
                // GrimAC prints its prediction of EVERY tick (predicted velocity P, actual A, offset O) to the server console: lines the client trace can be matched with
                mc.getNetworkHandler().sendChatCommand("grim consoledebug " + mc.player.getName().getString());
            }
            if (joinedTicks < 200) return; // let the chunks arrive
            if (build == null) build = new BuildSelfTest(true);
            if (build.tick(mc)) {
                finished = true;
                write(mc, null);
            }
        } catch (Throwable t) {
            SmartBuilder.LOG.error("SERVERTEST exception", t);
            fail(mc, t.toString());
        }
        if (!finished && ticks > 20 * 60 * 90) fail(mc, "took longer than 90 minutes");
    }

    private static void fail(MinecraftClient mc, String why) {
        finished = true;
        write(mc, why);
    }

    private static void write(MinecraftClient mc, String failure) {
        List<String> lines = new ArrayList<>();
        lines.add(DesktopSafety.result());
        lines.add(BreakStartAudit.result());
        boolean ok = failure == null && DesktopSafety.failure() == null && BreakStartAudit.failure() == null;
        int flags = grimFlags.get();
        lines.add((flags == 0 ? "PASS  " : "FAIL  ") + "Grim: no anti-cheat flags during the run -> " + flags + " flag(s)");
        if (flags != 0) ok = false;
        if (build != null) {
            for (BuildSelfTest.Outcome o : build.outcomes()) {
                lines.add((o.ok() ? "PASS  " : "FAIL  ") + o.label() + (o.detail().isEmpty() ? "" : "  -> " + o.detail()));
                if (!o.ok()) ok = false;
            }
        }
        lines.add(0, ok ? "SERVERTEST RESULT: PASS" : "SERVERTEST RESULT: FAIL" + (failure == null ? "" : " - " + failure));
        if (build != null) {
            lines.add("");
            lines.add("Build report (ticks per placed block, retries, time):");
            for (String r : build.report()) lines.add("  " + r);
        }
        try {
            Path file = SmartBuilder.files().dataDir().resolve("servertest-result.txt");
            Files.write(file, lines);
            SmartBuilder.LOG.info("SERVERTEST {} - result written to {}", ok ? "PASSED" : "FAILED", file);
        } catch (IOException e) {
            SmartBuilder.LOG.error("SERVERTEST could not write the result file", e);
        }
        mc.scheduleStop();
    }
}
