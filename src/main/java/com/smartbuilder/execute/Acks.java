package com.smartbuilder.execute;

import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractBlockC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;
import net.minecraft.network.packet.s2c.play.PlayerActionResponseS2CPacket;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Knows when the server has answered a click. In 1.21.1 every block click / dig / item-use packet carries a sequence number
 * ({@code PlayerInteractBlockC2SPacket.getSequence()}, {@code PlayerActionC2SPacket.getSequence()},
 * {@code PlayerInteractItemC2SPacket.getSequence()}); the server answers with
 * {@code PlayerActionResponseS2CPacket(sequence)} after it has handled it, and the client then replaces its own prediction with the
 * server's real block state ({@code ClientWorld.handlePlayerActionResponse} -> {@code PendingUpdateManager.processPendingUpdates}).
 * So "acknowledged, and one more tick" means the world we read is the server's truth. The packets are seen through
 * {@code Ev.PACKET_SEND / PACKET_RECEIVE} (our {@code ClientConnectionMixin}; the receive side fires on the network thread, hence the atomics).
 */
final class Acks {
    private final AtomicInteger lastSent = new AtomicInteger(-1);
    private final AtomicInteger acked = new AtomicInteger(-1);

    void onSend(Packet<?> packet) {
        if (packet instanceof PlayerInteractBlockC2SPacket p && p.getSequence() > 0) lastSent.set(p.getSequence());
        // Yarn ClientPlayerInteractionManager.interactItem sends a separate sequence:
        // the bucket exchange must await that use, not the preceding PASS block click.
        else if (packet instanceof PlayerInteractItemC2SPacket p && p.getSequence() > 0) lastSent.set(p.getSequence());
        else if (packet instanceof PlayerActionC2SPacket p && p.getSequence() > 0) lastSent.set(p.getSequence()); // 0 = not sequenced (abort, drop, swap hands)
    }

    void onReceive(Packet<?> packet) {
        if (packet instanceof PlayerActionResponseS2CPacket p) acked.accumulateAndGet(p.sequence(), Math::max);
    }

    /** Sequence number of the last click / dig packet sent. */
    int lastSent() {
        return lastSent.get();
    }

    boolean acked(int sequence) {
        return sequence >= 0 && acked.get() >= sequence;
    }

    /** A new world starts counting from zero again. */
    void reset() {
        lastSent.set(-1);
        acked.set(-1);
    }
}
