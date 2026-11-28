package com.smartbuilder.dev;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DesktopSafetyTest {
    @Test void enablingTheWatchOnlyWindowFailsEvenIfFocusHasNotChanged() {
        var state = new DesktopSafety.State();
        state.observe(false, false, false, true);
        assertEquals("the test window accepted desktop input", state.failure());
    }

    @Test void aBriefFocusViolationCannotDisappearBeforeTheResultIsWritten() {
        var state = new DesktopSafety.State();
        state.observe(false, false, false, false);
        assertNull(state.failure());
        state.observe(true, false, false, false);
        state.observe(false, false, false, false);
        assertEquals("the test window took focus", state.failure());
    }

    @Test void nativeCursorCaptureFailsEvenWhenTheJavaMouseFieldIsFalse() {
        var state = new DesktopSafety.State();
        state.observe(false, true, false, false);
        state.observe(false, false, false, false);
        assertEquals("the test game captured the cursor", state.failure());
    }

    @Test void javaMouseCaptureAlsoFailsWithAnOrdinaryNativeCursor() {
        var state = new DesktopSafety.State();
        state.observe(false, false, true, false);
        assertNotNull(state.failure());
    }
}
