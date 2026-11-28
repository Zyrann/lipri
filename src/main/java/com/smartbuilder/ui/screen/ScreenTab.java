package com.smartbuilder.ui.screen;

import com.smartbuilder.ui.core.Box;
import com.smartbuilder.ui.draw.Px;
import com.smartbuilder.ui.widgets.Tip;
import com.smartbuilder.ui.widgets.UiInput;

/** One page of the SmartBuilder screen. It draws itself inside {@code content} (whole GUI pixels) and reacts to {@code in}. */
interface ScreenTab {
    void render(Px p, UiInput in, Box content, Tip tip);

    /** Called when the page becomes the shown one (reset a scroll position). */
    default void opened() {
    }

    /** True while the page takes typed keys (a focused search box): Escape and the open key then do not close the screen. */
    default boolean capturesKeys() {
        return false;
    }

    /** Escape was pressed while the page was not typing: true when the page used it (closing a drop-down or a sub-page) instead of the screen closing. */
    default boolean handleEscape() {
        return false;
    }
}
