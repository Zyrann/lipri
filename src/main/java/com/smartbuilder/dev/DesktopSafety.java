package com.smartbuilder.dev;

import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;
import org.lwjgl.system.windows.User32;

/** DEV ONLY: prevention mixins and observed test results are separate safeguards. */
public final class DesktopSafety {
    private static final State STATE = new State();

    private DesktopSafety() {}

    public static void focused(long window) {
        if (STATE.failure == null) {
            long hwnd = GLFWNativeWin32.glfwGetWin32Window(window);
            long style = User32.GetWindowLongPtr(hwnd, User32.GWL_EXSTYLE);
            com.smartbuilder.SmartBuilder.LOG.error("TEST FOCUS VIOLATION: native styles NOACTIVATE={}, TOOLWINDOW={}, APPWINDOW={}, GLFW focused={}",
                (style & User32.WS_EX_NOACTIVATE) != 0, (style & User32.WS_EX_TOOLWINDOW) != 0,
                (style & User32.WS_EX_APPWINDOW) != 0, GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_FOCUSED));
        }
        STATE.observe(true, false, false, false);
    }

    public static String failure() { return STATE.failure; }

    public static String observe(MinecraftClient client) {
        // Exact Yarn 1.21.1 Window.getHandle and Mouse.isCursorLocked. Inspect
        // GLFW's actual cursor mode too: the Java field alone cannot prove that
        // another caller did not disable the operating-system cursor.
        long window = client.getWindow().getHandle();
        long hwnd = GLFWNativeWin32.glfwGetWin32Window(window);
        STATE.observe(GLFW.glfwGetWindowAttrib(window, GLFW.GLFW_FOCUSED) == GLFW.GLFW_TRUE,
            GLFW.glfwGetInputMode(window, GLFW.GLFW_CURSOR) == GLFW.GLFW_CURSOR_DISABLED,
            client.mouse.isCursorLocked(), (User32.GetWindowLongPtr(hwnd, User32.GWL_STYLE) & User32.WS_DISABLED) == 0);
        return STATE.failure;
    }

    public static String result() {
        return STATE.failure == null ? "PASS  test window never focused and cursor never captured (" + STATE.observations + " observations)"
            : "FAIL  desktop safety: " + STATE.failure;
    }

    /** The first violation remains failed even after focus/cursor is restored. */
    static final class State {
        private String failure;
        private long observations;

        void observe(boolean focused, boolean disabledCursor, boolean lockedMouse, boolean inputEnabled) {
            observations++;
            if (failure != null) return;
            if (focused) failure = "the test window took focus";
            else if (disabledCursor || lockedMouse) failure = "the test game captured the cursor";
            else if (inputEnabled) failure = "the test window accepted desktop input";
        }

        String failure() { return failure; }
    }
}
