package com.smartbuilder.ui.widgets;

import com.smartbuilder.ui.core.Box;
import com.smartbuilder.ui.draw.Pal;
import com.smartbuilder.ui.draw.Px;
import org.lwjgl.glfw.GLFW;

/** A one-line text box: a 1 pixel outline, a placeholder, a caret, a small x to clear it. Its text is {@link #text()}. */
public final class Field {
    private final StringBuilder text = new StringBuilder();
    private boolean focused;
    private final String placeholder;
    private final int maxLength;

    public Field(String placeholder, int maxLength) {
        this.placeholder = placeholder;
        this.maxLength = maxLength;
    }

    public String text() {
        return text.toString();
    }

    public boolean focused() {
        return focused;
    }

    public void clear() {
        text.setLength(0);
    }

    /** Takes the focus away (something else is about to take the typed keys). */
    public void blur() {
        focused = false;
    }

    /** Sets the text and focuses the box, as if it had been typed (dev screenshots). */
    public void setText(String s) {
        text.setLength(0);
        text.append(s, 0, Math.min(s.length(), maxLength));
        focused = true;
    }

    /** Draws the box and handles typing; true when the text changed this frame. */
    public boolean render(Px p, UiInput in, Box b) {
        boolean changed = false;
        Box clear = new Box(b.right() - 12, b.y(), 12, b.h());
        boolean hasText = text.length() > 0;
        if (in.clicked && in.over(b) && !(hasText && in.over(clear))) {
            focused = true;
            in.takeClick(b);
        } else if (hasText && in.takeClick(clear)) {
            text.setLength(0);
            changed = true;
        } else if (in.clickFree()) {
            focused = false;
        }
        if (focused) {
            for (int i = 0; i < in.typed.length() && text.length() < maxLength; i++) {
                char ch = in.typed.charAt(i);
                if (ch >= 32 && ch != 127) {
                    text.append(ch);
                    changed = true;
                }
            }
            for (int key : in.keys) {
                if (key == GLFW.GLFW_KEY_BACKSPACE && text.length() > 0) {
                    if (in.ctrl) text.setLength(0);
                    else text.setLength(text.length() - 1);
                    changed = true;
                } else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_ESCAPE) {
                    focused = false;
                }
            }
        }
        p.fill(b.x() + 1, b.y() + 1, b.w() - 2, b.h() - 2, Pal.SIDE);
        p.border(b.x(), b.y(), b.w(), b.h(), focused ? Pal.BTN_LINE_HOVER : Pal.BTN_LINE);
        int tx = b.x() + 5, ty = b.y() + (b.h() - 8) / 2;
        int maxW = b.w() - 10 - (hasText ? 12 : 0);
        if (!hasText) {
            p.text(p.fit(placeholder, maxW), tx, ty, Pal.DIM2, false);
        } else {
            String shown = text.toString();
            while (shown.length() > 1 && p.width(shown) > maxW) shown = shown.substring(1); // long text keeps its END (where the caret is) in view
            p.text(shown, tx, ty, Pal.TXT, false);
            tx += p.width(shown);
            p.text("x", b.right() - 9, ty, in.over(clear) ? Pal.TXT : Pal.DIM, false);
        }
        if (focused && ((int) (in.time * 2) % 2 == 0)) p.fill(tx + 1, ty - 1, 1, 10, Pal.TXT);
        return changed;
    }
}
