package com.smartbuilder.event;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The listener lists the events fan out to: a build adds itself when it starts and removes itself when it ends. */
class ListenersTest {
    @Test
    void aListenerHearsEventsUntilItIsRemoved() {
        Ev.Listeners<Runnable> l = new Ev.Listeners<>();
        List<String> heard = new ArrayList<>();
        Runnable remove = l.add(() -> heard.add("a"));
        l.each(Runnable::run);
        remove.run();
        l.each(Runnable::run);
        assertEquals(List.of("a"), heard);
        assertTrue(l.isEmpty());
    }

    @Test
    void aListenerThatFailsDoesNotSilenceTheOthersAndTheOrderIsKept() {
        Ev.Listeners<Runnable> l = new Ev.Listeners<>();
        List<String> heard = new ArrayList<>();
        l.add(() -> heard.add("first"));
        l.add(() -> {
            throw new IllegalStateException("boom");
        });
        l.add(() -> heard.add("last"));
        l.each(Runnable::run);
        assertEquals(List.of("first", "last"), heard);
    }

    @Test
    void aListenerMayRemoveItselfWhileTheEventIsBeingRun() {
        Ev.Listeners<Runnable> l = new Ev.Listeners<>();
        List<String> heard = new ArrayList<>();
        Runnable[] self = new Runnable[1];
        self[0] = l.add(() -> {
            heard.add("once");
            self[0].run();
        });
        l.each(Runnable::run);
        l.each(Runnable::run);
        assertEquals(List.of("once"), heard);
    }
}
