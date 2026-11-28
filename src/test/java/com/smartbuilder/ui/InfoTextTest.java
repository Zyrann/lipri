package com.smartbuilder.ui;

import com.smartbuilder.ui.model.BuildView;
import com.smartbuilder.ui.model.BuildView.State;
import com.smartbuilder.ui.model.InfoText;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the info panel and the Dashboard say about the build: each fact once, in plain words (item 8 of the 2026-10-03 fix pass). */
class InfoTextTest {
    private static BuildView view(State s, String phase, String action, String note, boolean problem, int total, int done) {
        return new BuildView(s, "Farm", "7 x 16 x 7", total, done, 60, phase, action, note, "Careful", problem, 90_000);
    }

    @Test
    void aRunningBuildSaysWhatItDoesAndInWhichPhase() {
        InfoText t = InfoText.of(view(State.RUNNING, "Observers", "Placing Observer", "", false, 153, 90));
        assertEquals("Placing Observer", t.headline());
        assertEquals("Observers", t.detail());
        assertFalse(t.problem());
    }

    @Test
    void aStuckBuildShowsTheProblemAsDetail() {
        InfoText t = InfoText.of(view(State.RUNNING, "Observers", "Placing Observer", "Stuck: nothing to click at 1, 2, 3 (try 2 of 3)", true, 153, 90));
        assertEquals("Placing Observer", t.headline());
        assertTrue(t.detail().startsWith("Stuck"), t.detail());
        assertTrue(t.problem());
    }

    @Test
    void aPausedBuildNeverSaysPausedTwice() {
        // the progress panel and the Dashboard header already say "Paused": the headline is the REASON, the detail what it was doing
        InfoText t = InfoText.of(view(State.PAUSED, "Observers", "Placing Observer", "Game menu open", false, 153, 90));
        assertEquals("Game menu open", t.headline());
        assertEquals("Was: placing Observer", t.detail());
        assertFalse(t.headline().toLowerCase().contains("paused"), t.headline());
        assertFalse(t.detail().toLowerCase().contains("paused"), t.detail());
    }

    @Test
    void aStoppedFinishedAndReadyBuildEachHaveOneWordHeadline() {
        InfoText stopped = InfoText.of(view(State.FAILED, "", "Placing Observer", "Missing materials: 4 x Hopper", true, 153, 90));
        assertEquals("Stopped", stopped.headline());
        assertEquals("Missing materials: 4 x Hopper", stopped.detail());
        assertTrue(stopped.problem());
        InfoText done = InfoText.of(view(State.DONE, "Finished", "", "", false, 153, 153));
        assertEquals("Finished", done.headline());
        assertEquals("153 of 153 blocks right", done.detail());
        assertEquals("Ready to build", InfoText.of(view(State.READY, "", "", "", false, 153, 0)).headline());
        assertEquals("", InfoText.of(BuildView.NONE).headline(), "no schematic: nothing to say");
    }

    @Test
    void lowerFirstKeepsNamesAndAcronyms() {
        assertEquals("placing Observer", InfoText.lowerFirst("Placing Observer"));
        assertEquals("TNT blocks", InfoText.lowerFirst("TNT blocks"));
        assertEquals("SmartBuilder menu open", InfoText.lowerFirst("SmartBuilder menu open"));
        assertEquals("Litematica menu open", InfoText.lowerFirst("Litematica menu open"));
        assertEquals("", InfoText.lowerFirst(null));
    }
}
