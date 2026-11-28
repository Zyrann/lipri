package com.smartbuilder.execute;

import com.smartbuilder.SmartBuilder;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Counts and explains every position correction the server sends ({@code PlayerPositionLookS2CPacket}, handled by
 * {@code ClientPlayNetworkHandler.onPlayerPositionLook}): the client puts the player where the packet says, sets the velocity of the
 * corrected axes to zero and turns the view to the packet's look - the "rubber band" a player sees as a stutter. The server sends one
 * when it disagrees with the position the client claimed ({@code ServerPlayNetworkHandler.onPlayerMove}: "moved wrongly" / "moved too
 * quickly" / the claimed box collides with blocks the server knows), or for a real teleport (a command, an ender pearl).
 *
 * <p>During a build ANY correction is a bug: the walker and the executor only do what a person at a keyboard does. Each one is written
 * to the build log (and the movement trace) with the tick, where the player was and is put, and what the mod was doing at that moment,
 * so the cause can be found. The hooks are called from {@code ClientPlayNetworkHandlerMixin} on the game thread.
 */
public final class Corrections {
    private Corrections() {
    }

    private record Snapshot(double x, double y, double z, double vx, double vy, double vz, float yaw, float pitch, boolean onGround, long nanos) {
        static Snapshot of(ClientPlayerEntity p) {
            Vec3d v = p.getVelocity();
            return new Snapshot(p.getX(), p.getY(), p.getZ(), v.x, v.y, v.z, p.getYaw(), p.getPitch(), p.isOnGround(), System.nanoTime());
        }
    }

    private static Snapshot before;
    private static int during, other;
    private static final List<String> lines = Collections.synchronizedList(new ArrayList<>());

    /** Corrections received while a build was running (walking to it, planning, building). */
    public static synchronized int countDuringBuild() {
        return during;
    }

    /** Corrections at other times (a teleport command, joining a world). */
    public static synchronized int countOther() {
        return other;
    }

    /** One text line per correction during a build (the first 100). */
    public static List<String> linesDuringBuild() {
        synchronized (lines) {
            return new ArrayList<>(lines);
        }
    }

    /** A new build starts counting from zero (the older count stays in its own build log). */
    public static synchronized void reset() {
        during = 0;
        other = 0;
        lines.clear();
    }

    /** Just before the client applies the packet (game thread only: the same packet is also seen once on the network thread). */
    public static void before(PlayerPositionLookS2CPacket packet) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || !mc.isOnThread()) return;
        before = Snapshot.of(mc.player);
        lastTeleportId = packet.getTeleportId();
        flags = packet.getFlags().isEmpty() ? "none" : packet.getFlags().toString();
    }

    /** Just after. */
    public static void after(PlayerPositionLookS2CPacket packet) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || !mc.isOnThread() || before == null) return;
        Snapshot b = before;
        before = null;
        ClientPlayerEntity p = mc.player;
        BuildSession s = BuildSession.current();
        boolean building = s != null && s.isBusy() && s.mode() != BuildSession.Mode.PAUSED; // (a paused build holds no key: joining a world again puts the player where the server says)
        double moved = Math.sqrt((p.getX() - b.x) * (p.getX() - b.x) + (p.getY() - b.y) * (p.getY() - b.y) + (p.getZ() - b.z) * (p.getZ() - b.z));
        String doing = building ? s.activity() : "no build running";
        String line = String.format(Locale.ROOT,
            "SERVER CORRECTION at tick %s: the server put the player at %.3f,%.3f,%.3f (he was at %.3f,%.3f,%.3f, %.3f blocks away; velocity was %.3f,%.3f,%.3f%s, now %.3f,%.3f,%.3f)"
                + " look %.1f/%.1f (was %.1f/%.1f) relative %s, teleport id %d | doing: %s | keys: %s",
            building ? Long.toString(s.tickNow()) : "-", p.getX(), p.getY(), p.getZ(), b.x, b.y, b.z, moved, b.vx, b.vy, b.vz, b.onGround ? " on ground" : " in the air",
            p.getVelocity().x, p.getVelocity().y, p.getVelocity().z, p.getYaw(), p.getPitch(), b.yaw, b.pitch, packet(mc), lastTeleportId, doing,
            building ? s.keysNow() : "-");
        synchronized (Corrections.class) {
            if (building) {
                during++;
                if (lines.size() < 100) lines.add(line);
            } else {
                other++;
            }
        }
        if (building) {
            SmartBuilder.buildLog().warn(line + " | this is a bug: a player at a keyboard is never corrected");
            MoveTrace.note(line);
        } else {
            SmartBuilder.LOG.info("[SmartBuilder] {}", line);
        }
    }

    private static int lastTeleportId;
    private static String flags = "none";

    private static String packet(MinecraftClient mc) {
        return flags;
    }
}
