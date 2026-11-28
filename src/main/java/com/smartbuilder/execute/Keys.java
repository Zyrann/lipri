package com.smartbuilder.execute;

import com.smartbuilder.walk.Controls;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;

/**
 * The movement keys, pressed like a person presses them: the REAL key bindings (the game's own input reads
 * {@code KeyBinding.isPressed()} every tick, computes the movement from them, and sends the sneak / sprint state to the server itself:
 * {@code ClientPlayerEntity.sendMovementPackets} -> {@code ClientCommandC2SPacket}), never a packet-only state and never a change of
 * position or velocity. Everything pressed here is released on pause / stop.
 *
 * <p>Sneak and sprint are {@code StickyKeyBinding}s: with the player's "toggle sneak / sprint" option on, {@code setPressed(true)}
 * FLIPS the key instead of pressing it (and {@code setPressed(false)} does nothing), so those two are set through
 * {@link #setSticky}, which only flips when the state differs from the wanted one.
 */
final class Keys {
    private boolean sneakHeld;
    private int jumpTicks;
    private boolean driving;

    /** Hold or release sneak (re-asserted every tick while wanted: a window focus change can reset key states). */
    void sneak(MinecraftClient mc, boolean on) {
        if (on || sneakHeld) setSticky(mc.options.sneakKey, on, mc.options.getSneakToggled().getValue());
        sneakHeld = on;
    }

    boolean sneaking() {
        return sneakHeld;
    }

    /**
     * Press jump for one tick, and say why (counted and traced, see {@link MoveTrace#jump}). A press that comes while the key is already
     * down (a jump asked for two ticks in a row) is not a new jump: it holds the key, which the trace shows as a second 'J'.
     */
    void jump(MinecraftClient mc, MoveTrace.Jump why, String detail) {
        if (jumpTicks == 0 && !mc.options.jumpKey.isPressed()) MoveTrace.jump(why, detail);
        else MoveTrace.event("JUMP-HELD", why + " " + detail);
        mc.options.jumpKey.setPressed(true);
        jumpTicks = 1;
    }

    /** Called every tick: lets go of a jump press after its tick. */
    void tick(MinecraftClient mc) {
        if (jumpTicks > 0 && --jumpTicks == 0) mc.options.jumpKey.setPressed(false);
        if (sneakHeld) setSticky(mc.options.sneakKey, true, mc.options.getSneakToggled().getValue());
    }

    /**
     * Presses exactly the keys the walker wants for this tick (and releases the others). Sneak is only touched when the walker asks
     * for it or when it was asked for before (an action that holds sneak itself keeps it).
     */
    void drive(MinecraftClient mc, Controls c) {
        driving = true;
        mc.options.forwardKey.setPressed(c.forward);
        mc.options.backKey.setPressed(c.back);
        mc.options.leftKey.setPressed(c.left);
        mc.options.rightKey.setPressed(c.right);
        setSticky(mc.options.sprintKey, c.sprint, mc.options.getSprintToggled().getValue());
        if (c.jump) jump(mc, c.jumpReason.startsWith("stuck") ? MoveTrace.Jump.STUCK : c.jumpReason.startsWith("step-up") ? MoveTrace.Jump.STEP_UP : MoveTrace.Jump.OTHER, c.jumpReason);
        if (c.sneak != sneakHeld) sneak(mc, c.sneak);
        last = c;
    }

    /** What the walker last asked for (for the trace and the correction log). */
    private Controls last = new Controls();

    /** The keys as vanilla will read them this tick: forward, back, left, right, jump, sprint, sneak ('-' = not pressed). */
    String pressed(MinecraftClient mc) {
        return (mc.options.forwardKey.isPressed() ? "F" : "-") + (mc.options.backKey.isPressed() ? "B" : "-") + (mc.options.leftKey.isPressed() ? "L" : "-")
            + (mc.options.rightKey.isPressed() ? "R" : "-") + (mc.options.jumpKey.isPressed() ? "J" : "-") + (mc.options.sprintKey.isPressed() ? "P" : "-")
            + (mc.options.sneakKey.isPressed() ? "N" : "-");
    }

    /** The walker's last note ("edge guard: braking", "sprinting", "jump"...). */
    String lastNote() {
        return last.note;
    }

    /** Lets go of the movement keys (not sneak: the actions manage that). */
    void releaseMovement(MinecraftClient mc) {
        if (!driving) return;
        driving = false;
        mc.options.forwardKey.setPressed(false);
        mc.options.backKey.setPressed(false);
        mc.options.leftKey.setPressed(false);
        mc.options.rightKey.setPressed(false);
        setSticky(mc.options.sprintKey, false, mc.options.getSprintToggled().getValue());
    }

    void releaseAll(MinecraftClient mc) {
        releaseMovement(mc);
        if (sneakHeld) setSticky(mc.options.sneakKey, false, mc.options.getSneakToggled().getValue());
        if (jumpTicks > 0) mc.options.jumpKey.setPressed(false);
        sneakHeld = false;
        jumpTicks = 0;
    }

    private static void setSticky(KeyBinding key, boolean on, boolean toggleMode) {
        if (toggleMode) {
            if (key.isPressed() != on) key.setPressed(true); // a toggle key: a press flips it
        } else {
            key.setPressed(on);
        }
    }
}
