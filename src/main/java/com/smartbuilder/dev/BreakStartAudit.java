package com.smartbuilder.dev;

import com.smartbuilder.event.Ev;
import com.smartbuilder.execute.BuildSession;
import com.smartbuilder.execute.MoveTrace;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;

/** DEV ONLY: independently observe the visible crosshair at each actual mining start. */
public final class BreakStartAudit {
    private static final State STATE = new State();
    private static boolean installed;

    private BreakStartAudit() {}

    static void install() {
        if (installed) return;
        installed = true;
        Ev.PACKET_SEND.add(packet -> {
            // Exact Yarn 1.21.1 PlayerActionC2SPacket.getAction/getPos and
            // MinecraftClient.crosshairTarget (the actual rendered crosshair).
            if (!(packet instanceof PlayerActionC2SPacket action)
                || action.getAction() != PlayerActionC2SPacket.Action.START_DESTROY_BLOCK) return;
            BuildSession build = BuildSession.current();
            if (build == null || build.mode() != BuildSession.Mode.RUNNING) return;
            HitResult shown = MinecraftClient.getInstance().crosshairTarget;
            boolean matches = shown instanceof BlockHitResult block && shown.getType() == HitResult.Type.BLOCK
                && action.getPos().equals(block.getBlockPos());
            STATE.observe(matches, "mining started at " + action.getPos().toShortString() + " while the visible ray was " + shown);
            MoveTrace.event("BREAK_START_AUDIT", (matches ? "PASS " : "FAIL ") + action.getPos().toShortString());
        });
    }

    static String failure() { return STATE.failure; }
    static String result() {
        return STATE.failure == null ? "PASS  every mining start had its target under the visible crosshair (" + STATE.starts + " starts)"
            : "FAIL  mining start crosshair: " + STATE.failure;
    }

    static final class State {
        private String failure;
        private int starts;

        void observe(boolean targetVisible, String detail) {
            starts++;
            if (!targetVisible && failure == null) failure = detail;
        }

        String failure() { return failure; }
    }
}
