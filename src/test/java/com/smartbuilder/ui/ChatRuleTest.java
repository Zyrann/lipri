package com.smartbuilder.ui;

import com.smartbuilder.ui.Chat.Level;
import com.smartbuilder.ui.Chat.Mode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** "No chat spam" (2026-10-03): the whole truth table of what SmartBuilder may write to the chat by itself. */
class ChatRuleTest {
    @Test
    void theDefaultIsOff() {
        assertEquals(Mode.OFF, Mode.values()[0], "OFF is the first (and default) mode");
        assertFalse(Chat.allowedNow(Level.WARNING), "without the module (a unit test, early startup) nothing is written by itself");
    }

    @Test
    void offWritesNothingByItself() {
        for (Level l : Level.values()) assertFalse(Chat.allowed(l, false, Mode.OFF, false), l + " with the HUD visible");
        assertFalse(Chat.allowed(Level.INFO, false, Mode.OFF, true), "an INFO line is never critical, HUD or no HUD");
        assertFalse(Chat.allowed(Level.WARNING, false, Mode.OFF, true));
    }

    @Test
    void offStillWritesACriticalErrorWhenNoPanelIsOnTheScreen() {
        assertTrue(Chat.allowed(Level.ERROR, false, Mode.OFF, true), "the owner would not see it anywhere else");
        assertFalse(Chat.allowed(Level.ERROR, false, Mode.OFF, false), "the HUD shows it: no chat line");
    }

    @Test
    void errorsModeWritesOnlyErrors() {
        assertTrue(Chat.allowed(Level.ERROR, false, Mode.ERRORS, false));
        assertFalse(Chat.allowed(Level.WARNING, false, Mode.ERRORS, false));
        assertFalse(Chat.allowed(Level.INFO, false, Mode.ERRORS, false));
    }

    @Test
    void allWritesEverything() {
        for (Level l : Level.values()) assertTrue(Chat.allowed(l, false, Mode.ALL, false), l.toString());
    }

    @Test
    void theAnswerToATypedCommandIsAlwaysWritten() {
        for (Mode m : Mode.values()) for (Level l : Level.values()) assertTrue(Chat.allowed(l, true, m, false), m + " " + l);
    }

    @Test
    void whatACommandHandlerWritesIsAReplyAndNothingElseIs() {
        // (Chat.allowed(Level) reads the module setting, which a unit test does not have: it falls back to OFF, so only a reply can pass)
        assertFalse(Chat.allowedNow(Level.INFO), "outside a command: silent");
        boolean[] inside = new boolean[1];
        Chat.asReply(() -> inside[0] = Chat.allowedNow(Level.INFO));
        assertTrue(inside[0], "inside a command handler: it is the reply");
        assertFalse(Chat.allowedNow(Level.INFO), "and silent again afterwards");
        try {
            Chat.asReply(() -> {
                throw new IllegalStateException("boom");
            });
        } catch (IllegalStateException expected) {
            // the handler failed: the reply mode must not stay on
        }
        assertFalse(Chat.allowedNow(Level.INFO), "a failing command does not leave the chat open");
    }
}
