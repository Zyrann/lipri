package com.smartbuilder.event;

import com.smartbuilder.config.SbConfig;
import com.smartbuilder.render.Boxes;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.network.packet.Packet;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Where SmartBuilder hears about the game (it replaced Meteor's event bus; MIGRATION.md section 2.3). Fabric API's events cannot be unregistered, and a build
 * subscribes only while it runs, so this registers with Fabric ONCE ({@link #init}) and hands on to listeners that can be added and removed.
 *
 * <table>
 * <tr><td>{@link #PRE_TICK}</td><td>{@code ClientTickEvents.START_CLIENT_TICK}: the head of {@code MinecraftClient.tick()}, before input, the world and the entities tick -
 * so the executor's click still comes BEFORE the tick's movement packet</td></tr>
 * <tr><td>{@link #POST_TICK}</td><td>{@code END_CLIENT_TICK}: the end of the same method</td></tr>
 * <tr><td>{@link #WORLD_BOXES}</td><td>{@code WorldRenderEvents.LAST}: boxes drawn into the world, through walls ({@link Boxes})</td></tr>
 * <tr><td>{@link #HUD}</td><td>{@code HudRenderCallback}: the end of {@code InGameHud.render}</td></tr>
 * <tr><td>{@link #PACKET_SEND} / {@link #PACKET_RECEIVE}</td><td>our mixin {@code ClientConnectionMixin} (Fabric API has no packet-level event): the head of
 * {@code ClientConnection.send(Packet, PacketCallbacks)}; and {@code channelRead0} just before the packet is handed to the game thread - so <b>receive runs on the
 * network thread</b>, listeners must be thread-safe</td></tr>
 * <tr><td>{@link #GAME_LEFT}</td><td>our mixin {@code MinecraftClientMixin}: the head of {@code MinecraftClient.disconnect(Screen, boolean)} while a world is loaded - before the
 * world and the player are gone (Fabric's {@code ClientPlayConnectionEvents.DISCONNECT} fires when the connection is closed, which is after that)</td></tr>
 * </table>
 */
public final class Ev {
    private Ev() {
    }

    /** A list of listeners that can be added and removed; safe to change while it is being run. */
    public static final class Listeners<T> {
        private final CopyOnWriteArrayList<T> list = new CopyOnWriteArrayList<>();

        /** Adds a listener; the returned handle removes it again. */
        public Runnable add(T listener) {
            list.add(listener);
            return () -> list.remove(listener);
        }

        public void each(Consumer<T> call) {
            for (T l : list) {
                try {
                    call.accept(l);
                } catch (RuntimeException e) {
                    com.smartbuilder.SmartBuilder.LOG.error("A SmartBuilder listener failed: {}", e.toString(), e);
                }
            }
        }

        public boolean isEmpty() {
            return list.isEmpty();
        }
    }

    public static final Listeners<Runnable> PRE_TICK = new Listeners<>();
    public static final Listeners<Runnable> POST_TICK = new Listeners<>();
    public static final Listeners<Consumer<Boxes>> WORLD_BOXES = new Listeners<>();

    /** The HUD pass: the draw context and the frame's tick delta. */
    public interface HudListener {
        void render(DrawContext context, RenderTickCounter tickCounter);
    }

    public static final Listeners<HudListener> HUD = new Listeners<>();
    public static final Listeners<Consumer<Packet<?>>> PACKET_SEND = new Listeners<>();
    public static final Listeners<Consumer<Packet<?>>> PACKET_RECEIVE = new Listeners<>();
    public static final Listeners<Runnable> GAME_LEFT = new Listeners<>();

    private static boolean started;

    /** Registers with Fabric API (once). Called from the {@code client} entry point. */
    public static synchronized void init() {
        if (started) return;
        started = true;
        ClientTickEvents.START_CLIENT_TICK.register(mc -> PRE_TICK.each(Runnable::run));
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            SbConfig.tick();
            POST_TICK.each(Runnable::run);
        });
        WorldRenderEvents.LAST.register(ctx -> {
            if (WORLD_BOXES.isEmpty()) return;
            Boxes boxes = new Boxes(ctx.camera().getPos());
            WORLD_BOXES.each(l -> l.accept(boxes));
            boxes.draw();
        });
        HudRenderCallback.EVENT.register((context, tickCounter) -> HUD.each(l -> l.render(context, tickCounter)));
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> SbConfig.flush());
    }

    // ---- called by the mixins

    public static void packetSent(Packet<?> packet) {
        if (!PACKET_SEND.isEmpty()) PACKET_SEND.each(l -> l.accept(packet));
    }

    public static void packetReceived(Packet<?> packet) {
        if (!PACKET_RECEIVE.isEmpty()) PACKET_RECEIVE.each(l -> l.accept(packet));
    }

    public static void gameLeft() {
        GAME_LEFT.each(Runnable::run);
    }
}
