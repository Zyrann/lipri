package com.smartbuilder.execute;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The arithmetic of vanilla mining (see {@link BreakMath}): what Stage 3 printed as "about 3 ticks" for dirt with an iron shovel was only the progress;
 * the measured 9 ticks are 5 of cooldown + 1 start call + 3 progress calls.
 */
class BreakMathTest {
    @Test
    void multiplayerHasAMarginEvenAfterEightyMillisOfSendJitter() {
        long jitter = 80_000_000L;
        assertFalse(BreakMath.startAllowed(449_999_999L, 150));
        assertTrue(BreakMath.startAllowed(450_000_000L, 150));
        assertTrue(450_000_000L - jitter >= 275_000_000L + BreakMath.TICK_NANOS);
        for (float d : new float[]{0.4f, 0.1f, 0.3f, 0.02f, 0.999f}) {
            long predicted = (long) Math.ceil(1.0 / d) * BreakMath.TICK_NANOS;
            assertTrue(BreakMath.minProgressNanos(d, 150) - jitter >= predicted + BreakMath.TICK_NANOS);
            assertEquals(BreakMath.minProgressNanos(d), BreakMath.minProgressNanos(d, 0));
        }
        assertEquals(0, BreakMath.minProgressNanos(1.5f, 150));
        assertEquals(0, BreakMath.minProgressNanos(0, 150));
    }

    /** delta = tool speed / hardness / 30 for the tool that can harvest the block (AbstractBlock.calcBlockBreakingDelta). */
    private static float delta(float speed, float hardness) {
        return speed / hardness / 30;
    }

    @Test
    void ironShovelOnDirtIsNineTicksPerBlock() {
        float d = delta(6.0f, 0.5f); // 0.4
        assertEquals(3, BreakMath.progressCalls(d));
        assertEquals(4, BreakMath.callsToBreak(d));
        assertEquals(5, BreakMath.cooldownAfter(d));
        assertEquals(9, BreakMath.steadyFloor(d));
    }

    @Test
    void ironPickaxeOnNetherrackAndCobblestone() {
        assertEquals(1 + 2 + 5, BreakMath.steadyFloor(delta(6.0f, 0.4f))); // 0.5: two progress calls, 5 cooldown, 1 start = 8
        assertEquals(1 + 10 + 5, BreakMath.steadyFloor(delta(6.0f, 2.0f))); // 0.1: ten progress calls = 16
    }

    @Test
    void anInstantBreakHasNoProgressAndNoCooldown() {
        float d = delta(34.0f, 0.5f); // Efficiency V on a diamond shovel: (8 + 26) / 0.5 / 30
        assertTrue(BreakMath.instant(d));
        assertEquals(0, BreakMath.progressCalls(d));
        assertEquals(1, BreakMath.callsToBreak(d));
        assertEquals(0, BreakMath.cooldownAfter(d));
        assertEquals(1, BreakMath.steadyFloor(d));
        assertTrue(BreakMath.instant(1.0f), "exactly 1.0 breaks on the first call (attackBlock: delta >= 1.0F)");
    }

    @Test
    void anInstantBlockAfterABlockBrokenByProgressWaitsForThatCooldown() {
        assertEquals(5 + 1, BreakMath.floorTicks(2.0f, 0.4f));
        assertEquals(1, BreakMath.floorTicks(2.0f, 2.0f));
        assertEquals(0 + 4, BreakMath.floorTicks(0.4f, 2.0f), "after an instant break nothing is left of the cooldown");
    }

    @Test
    void theFloatSumDecidesLikeTheGame() {
        // 0.1f added ten times is 1.0000001 in float, so ten calls suffice; 0.3f needs four (0.3, 0.6, 0.9, 1.2)
        assertEquals(10, BreakMath.progressCalls(0.1f));
        assertEquals(4, BreakMath.progressCalls(0.3f));
        assertEquals(BreakMath.NEVER, BreakMath.progressCalls(0f));
        assertEquals(BreakMath.NEVER, BreakMath.callsToBreak(0f));
    }

    @Test
    void theServerAlwaysAcceptsABreakTheClientFinishesByTheVanillaRule() {
        // ServerPlayerInteractionManager: STOP_DESTROY_BLOCK is accepted when delta * (ticks since START + 1) >= 0.7. A faster client could never send it;
        // the vanilla client breaks at call 1 + N, one call per tick, so ticks since START = N and delta * N >= 1.
        Random rnd = new Random(7);
        for (int i = 0; i < 20_000; i++) {
            float d = 0.002f + rnd.nextFloat() * 0.997f;
            int n = BreakMath.progressCalls(d);
            assertTrue(BreakMath.serverAccepts(d, n), "delta " + d + " after " + n + " ticks");
        }
    }

    @Test
    void sendingTheStopOneTickEarlyWouldNotAlwaysBeAccepted() {
        // the reason the clock is never "sped up" on the wire: with delta 0.2 the vanilla break is at N = 5; at N - 1 = 4 ticks the server wants 0.2 * 5 = 1.0 >= 0.7 (accepted),
        // but at 2 ticks 0.6 is refused - so the only safe speed-ups are the ones that cost the server nothing: overlapping the cooldown, the turn and the walk
        assertTrue(BreakMath.serverAccepts(0.2f, 4));
        assertFalse(BreakMath.serverAccepts(0.2f, 2));
    }

    @Test
    void theVanillaGapBetweenAFinishAndTheNextStartIsNeverUnderTheAntiCheatLimit() {
        // GrimAC FastBreak: every start under 275 ms after the last finish adds (300 - delay) to a balance that flags at 1000. Vanilla: 5 ticks of cooldown, then the
        // start call = 6 ticks = 300 ms. The client's own ticks can bunch up after a stall, so the start call is held back on REAL time (MiningFlow.tooSoonToStart).
        assertTrue(BreakMath.startAllowed(6 * BreakMath.TICK_NANOS), "6 ticks of 50 ms is the vanilla gap");
        assertFalse(BreakMath.startAllowed(5 * BreakMath.TICK_NANOS), "5 ticks (250 ms: what the overlap used to allow in the finishing tick) must wait");
        assertFalse(BreakMath.startAllowed(235_000_000L), "the 235 ms the first Grim run flagged");
        assertTrue(BreakMath.MIN_START_GAP_NANOS >= 275_000_000L + 10_000_000L, "a margin over Grim's 275 ms for the network");
        assertTrue(BreakMath.MIN_START_GAP_NANOS <= 6 * BreakMath.TICK_NANOS, "never waits for a 7th tick when the ticks are on time");
    }

    @Test
    void theTimeFromStartToStopStaysClearOfTheAntiCheatsFastBreakMargin() {
        // FastBreak: predicted = ceil(1 / delta) * 50 ms; it adds (predicted - real) to its balance only when that is 25 ms or more
        Random rnd = new Random(11);
        for (int i = 0; i < 20_000; i++) {
            float d = 0.01f + rnd.nextFloat() * 0.98f;
            double predictedMs = Math.ceil(1.0 / d) * 50.0;
            double leastRealMs = BreakMath.minProgressNanos(d) / 1_000_000.0;
            assertTrue(predictedMs - leastRealMs < 25.0, "delta " + d + ": predicted " + predictedMs + " ms, least real " + leastRealMs + " ms");
        }
        assertEquals(0L, BreakMath.minProgressNanos(1.5f), "an instant block has no STOP packet");
    }
}
