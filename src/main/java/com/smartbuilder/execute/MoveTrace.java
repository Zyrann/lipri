package com.smartbuilder.execute;

import com.smartbuilder.SmartBuilder;
import com.smartbuilder.log.SmartBuilderFiles;
import com.smartbuilder.walk.PathFollower;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.common.CommonPongC2SPacket;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractBlockC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.Box;
import net.minecraft.util.shape.VoxelShape;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * The movement trace: {@code smartbuilder/logs/trace-<timestamp>.csv} (module setting "movement-trace", or
 * {@code -Dsmartbuilder.trace=true} for the self-test), written while a build is running. It answers "what did the camera show, what
 * did the player press and what did he do" for every RENDER FRAME and every TICK, so a stutter can be MEASURED instead of guessed:
 * the owner sends it when the movement or the aim looks wrong, and {@code tools/analyze_trace.py} turns it into numbers.
 *
 * <p>One row per line, one header, one file. The first column says what the row is:
 * <ul>
 * <li>{@code F} - a render FRAME (from a mixin on {@code Camera.update}, i.e. exactly what the picture is drawn with): the camera's yaw and
 *     pitch, the player's render position (interpolated with the partial tick), the time since the previous frame, the partial tick, and
 *     the entity's own yaw / pitch and previous yaw / pitch (which are what Minecraft interpolates between).</li>
 * <li>{@code T} - a TICK, written at the end of the executor's part of the client tick (this is what vanilla will act on THIS tick):
 *     yaw and pitch, previous yaw and pitch, position and velocity left by the previous tick, ground, the keys as vanilla reads them
 *     (forward, back, left, right, jump, sprint, sneak; '-' = not pressed), the walker's phase, current waypoint (index, x, z), steering
 *     point ("carrot") and wanted yaw, the running count of server position corrections, the ms since the previous tick and the ms our
 *     part of this tick took.</li>
 * <li>{@code P} - the same entity values right AFTER the tick (position, velocity, yaw / pitch and previous yaw / pitch after
 *     {@code baseTick} copied yaw into previous yaw).</li>
 * <li>{@code S} - a movement packet sent to the server (the yaw / pitch / position the server was told).</li>
 * <li>{@code E} - an event with its explanation (jump with its reason, drop, route, re-route, stuck, correction, leg end).</li>
 * <li>{@code K} - any OTHER packet sent to the server (sprint / sneak commands, block actions, interactions, slot changes, ping replies...): the packets of a
 *     tick are then readable in the order they went out (Stage 8: the Grim {@code Simulation} investigation).</li>
 * </ul>
 *
 * <p>The {@code state} column of T / P rows: {@code HC} horizontal collision, {@code VC} vertical collision, {@code SP} sprinting, {@code SN} sneaking, {@code CR} crawling,
 * {@code WA} touching water, {@code CL} climbing, {@code SO} collided softly, {@code JP} jump input. {@code epoch_ms} is the wall clock (on every row but F), to line
 * the trace up with the server console and with the anti-cheat debug output.
 *
 * <p>Jumps are also counted by reason for the build's report ({@link #jumpSummary}).
 */
public final class MoveTrace {
    private MoveTrace() {
    }

    /** Why a jump key was pressed. */
    public enum Jump {
        /** the route says: a real 1-block step up (the walker's JUMP move) */
        STEP_UP,
        /** the walker's stuck handler (no progress for 3 seconds) */
        STUCK,
        /** a pillar: the block is placed under the feet at the top of the jump (JUMP_PLACE_BELOW) */
        PILLAR,
        /** anything else (should stay at 0) */
        OTHER
    }

    private static final String[] COLS = {"kind", "t_ms", "tick", "frame_ms", "partial", "cam_yaw", "cam_pitch", "x", "y", "z", "vx", "vy", "vz", "ground",
        "yaw", "pitch", "prev_yaw", "prev_pitch", "keys", "phase", "wp", "wx", "wz", "carrot_x", "carrot_z", "tyaw", "corr", "dt_ms", "our_ms", "note", "state", "epoch_ms",
        "input_forward", "input_sideways", "pose", "body_box", "block_collisions", "cpu_ms", "mining_progress", "crack_stage", "crack_target"};
    private static final int KIND = 0, T_MS = 1, TICK = 2, FRAME_MS = 3, PARTIAL = 4, CAM_YAW = 5, CAM_PITCH = 6, X = 7, Y = 8, Z = 9, VX = 10, VY = 11, VZ = 12,
        GROUND = 13, YAW = 14, PITCH = 15, PREV_YAW = 16, PREV_PITCH = 17, KEYS = 18, PHASE = 19, WP = 20, WX = 21, WZ = 22, CARROT_X = 23, CARROT_Z = 24,
        TYAW = 25, CORR = 26, DT_MS = 27, OUR_MS = 28, NOTE = 29, STATE = 30, EPOCH = 31,
        INPUT_FORWARD = 32, INPUT_SIDEWAYS = 33, POSE = 34, BODY_BOX = 35, BLOCK_COLLISIONS = 36, CPU_MS = 37, MINING_PROGRESS = 38, CRACK_STAGE = 39, CRACK_TARGET = 40;

    private static final java.lang.management.ThreadMXBean CPU = java.lang.management.ManagementFactory.getThreadMXBean();

    /** Wall time also includes GC pauses and time Windows gives to other games; don't mistake those for route CPU cost. */
    static long cpuNanos() {
        return enabled && CPU.isCurrentThreadCpuTimeSupported() && CPU.isThreadCpuTimeEnabled() ? CPU.getCurrentThreadCpuTime() : -1L;
    }

    private static volatile boolean enabled;
    private static BufferedWriter out;
    private static Path file;
    private static long startNanos;
    private static long lastFrameNanos;
    private static long lastFlushNanos;
    private static final Map<Jump, Integer> jumps = new EnumMap<>(Jump.class);
    private static int drops;
    private static int slowTicks;
    private static double maxMs;

    public static boolean enabled() {
        return enabled;
    }

    /** Starts or stops writing the trace (a new file at every start of a build). */
    public static synchronized void begin(boolean on) {
        close();
        jumps.clear();
        drops = 0;
        slowTicks = 0;
        maxMs = 0;
        lastFrameNanos = 0;
        enabled = on;
        if (!on) return;
        try {
            file = SmartBuilderFiles.uniqueFile(SmartBuilder.files().logsDir(), "trace", ".csv");
            out = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            out.write(String.join(",", COLS));
            out.write('\n');
            startNanos = System.nanoTime();
            lastFlushNanos = startNanos;
            SmartBuilder.buildLog().info("Movement trace: " + file);
            write(new Row("E", -1).text(NOTE, "EPOCH trace started at wall clock " + System.currentTimeMillis() + " ms (the epoch_ms column of every row is the wall clock)"), true);
        } catch (IOException e) {
            enabled = false;
            file = null;
            out = null;
        }
    }

    public static synchronized Path file() {
        return file;
    }

    public static synchronized void close() {
        if (out != null) {
            try {
                out.flush();
                out.close();
            } catch (IOException ignored) {
            }
        }
        out = null;
    }

    // ================================================================== rows

    /** One row under construction: a cell per column, empty unless set. */
    private static final class Row {
        private final String[] cell = new String[COLS.length];

        Row(String kind, long tick) {
            cell[KIND] = kind;
            if (!kind.equals("F")) cell[EPOCH] = Long.toString(System.currentTimeMillis());
            cell[T_MS] = fixed((System.nanoTime() - startNanos) / 1e6, 3);
            cell[TICK] = Long.toString(tick);
            cell[CORR] = Integer.toString(Corrections.countDuringBuild() + Corrections.countOther());
        }

        Row num(int col, double v, int decimals) {
            cell[col] = fixed(v, decimals);
            return this;
        }

        Row text(int col, String v) {
            cell[col] = v;
            return this;
        }

        Row bool(int col, boolean v) {
            cell[col] = v ? "1" : "0";
            return this;
        }

        Row mining() {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.interactionManager instanceof com.smartbuilder.mixin.ClientPlayerInteractionManagerAccessor acc && acc.smartbuilder$breaking()) {
                // Actual vanilla progress is distinct from the displayed, interpolated cracks.
                num(MINING_PROGRESS, acc.smartbuilder$progress(), 4);
                // Read the renderer entry, rather than assuming it drew our requested stage.
                var info = ((com.smartbuilder.mixin.WorldRendererAccessor) mc.worldRenderer).smartbuilder$breakingInfos().get(mc.player.getId());
                num(CRACK_STAGE, info == null ? -1 : info.getStage(), 0);
                if (info != null) {
                    var pos = info.getPos();
                    text(CRACK_TARGET, pos.getX() + ":" + pos.getY() + ":" + pos.getZ());
                }
            }
            return this;
        }

        Row state(Entity e) {
            if (e instanceof ClientPlayerEntity p) {
                cell[STATE] = stateOf(p);
                // Yarn 1.21.1 ClientPlayerEntity.tickMovement -> KeyboardInput.tick: P rows carry the
                // inputs vanilla actually used; T rows still have last tick's inputs plus this tick's keys.
                num(INPUT_FORWARD, p.input.movementForward, 9).num(INPUT_SIDEWAYS, p.input.movementSideways, 9);
                text(POSE, p.getPose().name()).text(BODY_BOX, boxText(p.getBoundingBox()));
                StringBuilder collisions = new StringBuilder();
                // Yarn CollisionView.getBlockCollisions / BlockCollisionSpliterator returns world-space
                // collision boxes. A tiny expansion includes the touching floor and wall, without scanning
                // a whole neighborhood or changing the player, world, keys, or packets.
                for (VoxelShape shape : p.getWorld().getBlockCollisions(p, p.getBoundingBox().expand(1e-5))) {
                    shape.forEachBox((x0, y0, z0, x1, y1, z1) -> {
                        if (!collisions.isEmpty()) collisions.append(';');
                        collisions.append(boxText(new Box(x0, y0, z0, x1, y1, z1)));
                    });
                }
                text(BLOCK_COLLISIONS, collisions.toString());
            }
            return this;
        }

        Row entity(Entity e, boolean position, boolean velocity) {
            if (position) num(X, e.getX(), 9).num(Y, e.getY(), 9).num(Z, e.getZ(), 9);
            if (velocity) {
                Vec3d v = e.getVelocity();
                num(VX, v.x, 9).num(VY, v.y, 9).num(VZ, v.z, 9);
            }
            return bool(GROUND, e.isOnGround()).num(YAW, e.getYaw(), 3).num(PITCH, e.getPitch(), 3).num(PREV_YAW, e.prevYaw, 3).num(PREV_PITCH, e.prevPitch, 3);
        }

        String line() {
            StringBuilder sb = new StringBuilder(160);
            for (int i = 0; i < cell.length; i++) {
                if (i > 0) sb.append(',');
                String v = cell[i];
                if (v == null) continue;
                if (i == NOTE || i == PHASE || i == KEYS || i == STATE || i == POSE || i == BODY_BOX || i == BLOCK_COLLISIONS) {
                    sb.append('"').append(v.replace("\"", "\"\"").replace('\n', ' ')).append('"');
                } else {
                    sb.append(v);
                }
            }
            return sb.toString();
        }
    }

    /** What vanilla knows about the player that decides the next tick's physics (see the class comment). */
    private static String stateOf(ClientPlayerEntity p) {
        StringBuilder sb = new StringBuilder(24);
        if (p.horizontalCollision) sb.append("HC ");
        if (p.verticalCollision) sb.append("VC ");
        if (p.collidedSoftly) sb.append("SO ");
        if (p.isSprinting()) sb.append("SP ");
        if (p.isSneaking()) sb.append("SN ");
        if (p.isCrawling()) sb.append("CR ");
        if (p.isTouchingWater()) sb.append("WA ");
        if (p.isClimbing()) sb.append("CL ");
        if (p.input != null && p.input.jumping) sb.append("JP ");
        return sb.toString().trim();
    }

    /** {@code v} with a fixed number of decimals ("NaN" as an empty cell): cheaper than String.format, which the frame rows would call hundreds of times a second. */
    private static String fixed(double v, int decimals) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "";
        double scale = decimals == 9 ? 1_000_000_000.0 : decimals == 3 ? 1000.0 : decimals == 4 ? 10000.0 : decimals == 2 ? 100.0 : 10.0;
        long n = Math.round(Math.abs(v) * scale);
        long whole = (long) (n / scale), frac = n - (long) (whole * scale);
        StringBuilder sb = new StringBuilder(16);
        if (v < 0 && n != 0) sb.append('-');
        sb.append(whole).append('.');
        String f = Long.toString(frac);
        for (int i = f.length(); i < decimals; i++) sb.append('0');
        return sb.append(f).toString();
    }

    private static String boxText(Box b) {
        return fixed(b.minX, 9) + " " + fixed(b.minY, 9) + " " + fixed(b.minZ, 9) + " / "
            + fixed(b.maxX, 9) + " " + fixed(b.maxY, 9) + " " + fixed(b.maxZ, 9);
    }

    private static void write(Row r, boolean flush) {
        if (out == null) return;
        try {
            out.write(r.line());
            out.write('\n');
            long now = System.nanoTime();
            if (flush || now - lastFlushNanos > 250_000_000L) {
                out.flush();
                lastFlushNanos = now;
            }
        } catch (IOException e) {
            enabled = false;
        }
    }

    /**
     * A render frame (called from the mixin on {@code Camera.update}, after the camera took the player's interpolated look and position):
     * what the picture of this frame is drawn with.
     */
    public static synchronized void frame(Camera camera, Entity focused, float partial) {
        BuildSession s = BuildSession.current();
        if (!enabled || out == null || s == null || !s.isBusy() || focused == null) return;
        long now = System.nanoTime();
        double frameMs = lastFrameNanos == 0 ? 0 : (now - lastFrameNanos) / 1e6;
        lastFrameNanos = now;
        Vec3d pos = focused.getLerpedPos(partial);
        Row r = new Row("F", s.tickNow()).num(FRAME_MS, frameMs, 3).num(PARTIAL, partial, 4).num(CAM_YAW, camera.getYaw(), 3).num(CAM_PITCH, camera.getPitch(), 3)
            .num(X, pos.x, 3).num(Y, pos.y, 3).num(Z, pos.z, 3);
        r.num(YAW, focused.getYaw(), 3).num(PITCH, focused.getPitch(), 3).num(PREV_YAW, focused.prevYaw, 3).num(PREV_PITCH, focused.prevPitch, 3);
        write(r.mining(), false);
    }

    /** One tick of the trace (called at the end of the executor's tick, before vanilla's own tick runs). */
    static synchronized void tick(BuildSession s, MinecraftClient mc, long tick, double ms, double dtMs, double cpuMs) {
        if (ms > maxMs) maxMs = ms;
        if (!enabled || out == null) return;
        ClientPlayerEntity p = mc.player;
        PathFollower.Trace st = s.steerNow();
        Row r = new Row("T", tick).num(DT_MS, dtMs, 1).num(OUR_MS, ms, 2).entity(p, true, true).state(p).text(KEYS, s.keysNow()).text(PHASE, st.phase());
        if (cpuMs >= 0) r.num(CPU_MS, cpuMs, 2);
        if (st.index() >= 0) {
            r.text(WP, Integer.toString(st.index())).num(WX, st.wx(), 3).num(WZ, st.wz(), 3);
            r.num(CARROT_X, st.carrotX(), 3).num(CARROT_Z, st.carrotZ(), 3).num(TYAW, st.targetYaw(), 2);
        }
        r.text(NOTE, s.activity() + " | " + s.walkDebug());
        write(r, false);
    }

    /** The player right after the tick (position, velocity and the yaw / previous yaw the frames after it interpolate between). */
    static synchronized void post(BuildSession s, MinecraftClient mc, long tick) {
        if (!enabled || out == null) return;
        write(new Row("P", tick).entity(mc.player, true, true).state(mc.player), false);
    }

    /** A movement packet on its way to the server: what the server is told this tick. */
    static synchronized void sent(BuildSession s, PlayerMoveC2SPacket packet, long tick) {
        if (!enabled || out == null) return;
        Row r = new Row("S", tick);
        if (packet.changesPosition()) r.num(X, packet.getX(0), 9).num(Y, packet.getY(0), 9).num(Z, packet.getZ(0), 9);
        if (packet.changesLook()) r.num(YAW, packet.getYaw(0), 3).num(PITCH, packet.getPitch(0), 3);
        r.bool(GROUND, packet.isOnGround()).text(NOTE, (packet.changesPosition() ? "pos" : "") + (packet.changesLook() ? "look" : "") + (packet.changesPosition() || packet.changesLook() ? "" : "ground"));
        write(r, false);
    }

    /**
     * Any other packet the client sends (not a movement packet): its class and, for the ones that matter to an anti-cheat, what it says. Written in the order the
     * packets go out, between the tick's rows, so "sprint command, then position" is visible as such.
     */
    static synchronized void sentOther(Packet<?> packet, long tick) {
        if (!enabled || out == null) return;
        String name = packet.getClass().getSimpleName();
        String detail = "";
        if (packet instanceof ClientCommandC2SPacket c) detail = " " + c.getMode();
        else if (packet instanceof PlayerActionC2SPacket a) detail = " " + a.getAction() + " " + a.getPos().toShortString() + " " + a.getDirection();
        else if (packet instanceof PlayerInteractBlockC2SPacket b) detail = " " + b.getHand() + " " + b.getBlockHitResult().getBlockPos().toShortString() + " " + b.getBlockHitResult().getSide();
        else if (packet instanceof UpdateSelectedSlotC2SPacket u) detail = " " + u.getSelectedSlot();
        else if (packet instanceof CommonPongC2SPacket pong) detail = " " + pong.getParameter();
        // Yarn HandSwingC2SPacket: record when the actual animation is sent,
        // so transition-only cooldown calls cannot hide premature mining swings.
        if (packet instanceof net.minecraft.network.packet.c2s.play.HandSwingC2SPacket) {
            BuildSession session = BuildSession.current();
            if (session != null) detail += " | " + session.activity();
            detail += " | visible " + Clicks.describe(MinecraftClient.getInstance().crosshairTarget);
        }
        write(new Row("K", tick).text(NOTE, name + detail), false);
    }

    /** An event line ("JUMP", "DROP", "REROUTE", "STUCK", "CORRECTION", ...) with its explanation. */
    public static synchronized void event(String kind, String text) {
        if (!enabled || out == null) return;
        BuildSession s = BuildSession.current();
        write(new Row("E", s == null ? -1 : s.tickNow()).text(NOTE, kind + " " + text), true);
    }

    /** A free line (used for corrections). */
    public static synchronized void note(String text) {
        event("NOTE", text);
    }

    /** A jump key was pressed: counted by reason (always) and written to the trace and the build log. */
    public static synchronized void jump(Jump why, String detail) {
        jumps.merge(why, 1, Integer::sum);
        BuildSession s = BuildSession.current();
        MinecraftClient mc = MinecraftClient.getInstance();
        String where = mc.player == null ? "" : String.format(Locale.ROOT, " at %.2f,%.2f,%.2f", mc.player.getX(), mc.player.getY(), mc.player.getZ());
        String line = "JUMP #" + total() + " [" + why.name().toLowerCase(Locale.ROOT).replace('_', '-') + "] " + detail + where + (s == null ? "" : " | " + s.activity());
        SmartBuilder.buildLog().info(line);
        event("JUMP", why + " " + detail + where);
    }

    /** The player walked off an edge on purpose (a planned drop). */
    public static synchronized void drop(String detail) {
        drops++;
        event("DROP", detail);
    }

    /** A tick in which our part took long enough to be seen as a hitch (over 12 ms): counted and logged. */
    static synchronized void slow(double ms, String what) {
        slowTicks++;
        SmartBuilder.buildLog().warn(String.format(Locale.ROOT, "SLOW TICK: our part of the tick took %.1f ms while %s", ms, what));
    }

    public static synchronized int jumpCount(Jump why) {
        return jumps.getOrDefault(why, 0);
    }

    public static synchronized int total() {
        int n = 0;
        for (int c : jumps.values()) n += c;
        return n;
    }

    /** "12 step-up, 35 pillar, 0 stuck" for the end-of-build report. */
    public static synchronized String jumpSummary() {
        return String.format(Locale.ROOT, "%d jump(s): %d step-up, %d pillar, %d stuck handler, %d other; %d planned drop(s); %d slow tick(s) (worst %.1f ms)",
            total(), jumpCount(Jump.STEP_UP), jumpCount(Jump.PILLAR), jumpCount(Jump.STUCK), jumpCount(Jump.OTHER), drops, slowTicks, maxMs);
    }
}
