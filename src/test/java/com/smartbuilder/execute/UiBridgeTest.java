package com.smartbuilder.execute;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The words of the toasts: the build's own sentences made plain (no codes, no class names). */
class UiBridgeTest {

    @Test
    void technicalReasonsBecomePlainSentences() {
        assertEquals("Missing items: 12 x Hopper", UiBridge.friendly("MISSING_ITEM: 12 x Hopper"));
        assertEquals("Restocking: no room in the inventory", UiBridge.friendly("RESTOCK: no room in the inventory"));
        assertEquals("Cannot walk there: no way", UiBridge.friendly("MOVE_STUCK: no way"));
        assertEquals("The server turned down actions: 6", UiBridge.friendly("SERVER_REJECTED: 6"));
        assertEquals("Foo bar: something", UiBridge.friendly("FOO_BAR: something"), "an unknown code is still turned into words");
    }

    @Test
    void ordinaryReasonsJustStartWithACapital() {
        assertEquals("You took damage (health 20.0 -> 17.0)", UiBridge.friendly("you took damage (health 20.0 -> 17.0)"));
        assertEquals("Game menu open", UiBridge.friendly("game menu open"));
        assertEquals("SmartBuilder menu open", UiBridge.friendly("SmartBuilder menu open"));
        assertEquals("You paused it", UiBridge.friendly("you paused it"));
    }

    @Test
    void emptyStaysEmpty() {
        assertEquals("", UiBridge.friendly(null));
        assertEquals("", UiBridge.friendly("   "));
    }

    @Test
    void aTextThatMerelyContainsAColonIsNotACode() {
        assertEquals("Plan: 12 steps", UiBridge.friendly("plan: 12 steps"), "lower-case words before a colon are not an error code");
        assertEquals("A long reason: with a colon", UiBridge.friendly("a long reason: with a colon"));
    }

    @Test
    void aRestockTripIsOneShortSentence() {
        assertEquals("64 x Stone Bricks and more from 2 containers", UiBridge.restockText("go to 2 container(s) for 64 x Stone Bricks, 12 x Hopper, 8 x Glass"));
        assertEquals("12 x Hopper from 1 container", UiBridge.restockText("go to 1 container(s) for 12 x Hopper"));
        assertEquals("something else", UiBridge.restockText("something else"), "a text that is not a trip stays as it is");
    }
}
