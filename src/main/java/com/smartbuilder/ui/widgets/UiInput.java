package com.smartbuilder.ui.widgets;

import com.smartbuilder.ui.core.Box;

import java.util.ArrayList;
import java.util.List;

/**
 * What the player did since the last frame, in GUI pixels, handed to every widget while the screen draws. Collected by the screen's event
 * methods, cleared by {@link #endFrame}. A widget that uses the click calls {@link #takeClick} so the one underneath it does not.
 */
public final class UiInput {
    /** Mouse position in GUI pixels (fractions kept: the mouse is not on the grid); far away while the mouse is not over the screen. */
    public double mx = -1e9, my = -1e9;
    public boolean down;
    public boolean clicked, released, rightClicked;
    public double scroll;
    public final List<Integer> keys = new ArrayList<>();
    public final StringBuilder typed = new StringBuilder();
    public boolean ctrl, shift;
    /** Seconds since the last frame (clamped: a hitch must not make animations jump). */
    public double dt = 1.0 / 60.0;
    /** Seconds since the screen opened (blinking carets, shimmer). */
    public double time;

    private boolean clickTaken;

    public boolean over(Box r) {
        return r != null && r.contains(mx, my);
    }

    /** True when the mouse is over {@code r} and a click happened this frame and nobody took it yet; takes it. */
    public boolean takeClick(Box r) {
        if (!clicked || clickTaken || !over(r)) return false;
        clickTaken = true;
        return true;
    }

    /** A click happened this frame somewhere and no widget used it (used to drop the focus of a text box). */
    public boolean clickFree() {
        return clicked && !clickTaken;
    }

    public boolean pressed(int glfwKey) {
        return keys.contains(glfwKey);
    }

    public void endFrame() {
        clicked = false;
        released = false;
        rightClicked = false;
        scroll = 0;
        keys.clear();
        typed.setLength(0);
        clickTaken = false;
    }
}
