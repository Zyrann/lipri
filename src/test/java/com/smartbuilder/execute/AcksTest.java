package com.smartbuilder.execute;

import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket;
import net.minecraft.network.packet.s2c.play.PlayerActionResponseS2CPacket;
import net.minecraft.util.Hand;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AcksTest {
    @Test void aBreakCannotBeConfirmedByAClientTimeoutDuringAServerStall() {
        Acks acks = new Acks();
        AckWait broken = new AckWait(12, 100);
        for (int tick = 100; tick <= 250; tick++) assertFalse(broken.confirmed(acks, tick));
        acks.onReceive(new PlayerActionResponseS2CPacket(11));
        assertFalse(broken.confirmed(acks, 251));
        acks.onReceive(new PlayerActionResponseS2CPacket(12));
        assertFalse(broken.confirmed(acks, 252), "allow the native prediction replacement to run");
        assertTrue(broken.confirmed(acks, 253));
    }
    @Test void bucketUseWaitsForItsOwnSequenceAndResetDropsOldAcknowledgements() {
        Acks acks = new Acks();
        acks.onSend(new PlayerInteractItemC2SPacket(Hand.MAIN_HAND, 12, 0, 0));
        assertEquals(12, acks.lastSent());
        acks.onReceive(new PlayerActionResponseS2CPacket(11));
        assertFalse(acks.acked(12));
        acks.onReceive(new PlayerActionResponseS2CPacket(12));
        assertTrue(acks.acked(12));
        acks.reset();
        assertEquals(-1, acks.lastSent());
        assertFalse(acks.acked(12));
        assertFalse(acks.acked(-1));
    }
}
