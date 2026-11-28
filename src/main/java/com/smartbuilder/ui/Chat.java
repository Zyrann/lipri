package com.smartbuilder.ui;

import com.smartbuilder.SmartBuilder;
import com.smartbuilder.ui.core.EventFeed;
import com.smartbuilder.ui.hud.HudStack;
import com.smartbuilder.ui.model.UiEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.Locale;

/**
 * The ONE place SmartBuilder writes to the chat of its own accord (2026-10-03: the owner asked for no chat spam - the toasts, the HUD and the events list replace
 * the messages; everything still goes to the build log). The line itself is written with the game's own chat hud (MIGRATION.md section 2.9).
 *
 * <ul>
 * <li><b>A reply to a command the owner typed</b> ({@code /sb status}, {@code /sb materials}, ... - see {@link #asReply}) is always written: somebody asked.</li>
 * <li><b>Anything else the build says by itself</b> follows the module setting "chat-messages": OFF (the default) writes nothing, ERRORS only the errors, ALL
 * everything. With OFF a CRITICAL ERROR is still written when no SmartBuilder panel is on the screen (the HUD panels are hidden in the layout mode, F1 hides the HUD, or no schematic is loaded):
 * the owner would not see it anywhere else.</li>
 * </ul>
 *
 * <p>{@link #say} also puts the line into the events list of the Dashboard (the messages are replaced, not lost); {@link #chatOnly} is for lines whose event already
 * went out through a toast ({@code UiBridge}).
 */
public final class Chat {
    private Chat() {
    }

    public enum Level { INFO, WARNING, ERROR }

    /** The module setting "chat-messages". */
    public enum Mode { OFF, ERRORS, ALL }

    private static final String PREFIX = "Lipri";
    /** > 0 while a command the owner typed is being handled (main thread only). */
    private static int commandDepth;

    /** Runs the handler of a command the owner typed: everything written meanwhile is a reply and always shown. */
    public static void asReply(Runnable handler) {
        commandDepth++;
        try {
            handler.run();
        } finally {
            commandDepth--;
        }
    }

    /** A line for the events list AND (when the setting allows) the chat. */
    public static void say(Level level, String format, Object... args) {
        String text = text(format, args);
        UiEvents.note(mood(level), text);
        write(level, text, true);
    }

    /** Only the chat (when the setting allows): the same news already reached the owner as a toast / events line. */
    public static void chatOnly(Level level, String format, Object... args) {
        write(level, text(format, args), true);
    }

    /** A line that does not go to the events list (a long path, a clickable line) but is chat-only text. */
    public static void chatText(Text message) {
        if (allowedNow(Level.INFO)) send(prefixed(Formatting.GRAY).append(message));
    }

    /** Shows {@code text} in the chat no matter what the setting says (the HUD cannot say it: it is off). */
    public static void always(Level level, String text) {
        write(level, text, false);
    }

    private static String text(String format, Object[] args) {
        try {
            return args == null || args.length == 0 ? format : String.format(Locale.ROOT, format, args);
        } catch (java.util.IllegalFormatException e) {
            return format;
        }
    }

    private static EventFeed.Mood mood(Level level) {
        return switch (level) {
            case INFO -> EventFeed.Mood.INFO;
            case WARNING -> EventFeed.Mood.WARN;
            case ERROR -> EventFeed.Mood.BAD;
        };
    }

    /** May a line of this level go to the chat now? (The setting and the HUD are asked only when they matter; outside the game they read as OFF / not visible.) */
    static boolean allowedNow(Level level) {
        Mode mode;
        try {
            mode = UiConfig.chatMode();
        } catch (RuntimeException | LinkageError e) {
            mode = Mode.OFF;
        }
        return allowed(level, commandDepth > 0, mode, level == Level.ERROR && !hudVisible());
    }

    /** The rule, pure (unit-tested): a reply always; else ALL everything, ERRORS the errors, OFF only a critical error nobody could see on a HUD. */
    public static boolean allowed(Level level, boolean reply, Mode mode, boolean errorWithHudHidden) {
        if (reply) return true;
        return switch (mode) {
            case ALL -> true;
            case ERRORS -> level == Level.ERROR;
            case OFF -> level == Level.ERROR && errorWithHudHidden;
        };
    }

    private static boolean hudVisible() {
        try {
            return HudStack.anyVisible();
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    private static void write(Level level, String text, boolean checkSetting) {
        try {
            if (checkSetting && !allowedNow(level)) return;
            Formatting color = switch (level) {
                case INFO -> Formatting.GRAY;
                case WARNING -> Formatting.YELLOW;
                case ERROR -> Formatting.RED;
            };
            send(prefixed(color).append(Text.literal(text).formatted(color)));
        } catch (RuntimeException e) {
            SmartBuilder.LOG.warn("Could not write to the chat: {}", e.toString());
        }
    }

    /** "[SmartBuilder] " (grey brackets, the name in aqua), ready for the message to be appended. */
    private static MutableText prefixed(Formatting bracket) {
        return Text.literal("[").formatted(Formatting.GRAY).append(Text.literal(PREFIX).formatted(Formatting.AQUA)).append(Text.literal("] ").formatted(Formatting.GRAY));
    }

    /** Adds a line to the chat window (a message that is only for this player: nothing is sent to the server). */
    private static void send(Text message) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.inGameHud == null) return;
        mc.inGameHud.getChatHud().addMessage(message);
    }
}
