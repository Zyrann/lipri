package com.smartbuilder.watch;

import com.smartbuilder.planner.Pos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class ScaffoldLedgerTest {
    @Test
    void aNearbyPickupDoesNotConsumeTheOlderNeighbourAndStrandItsRolledDrop() {
        var ledger = new ScaffoldLedger(s -> { });
        Pos older = new Pos(0, 4, 0), newer = new Pos(1, 4, 0);
        ledger.placed(older, "dirt");
        ledger.broken(older);
        ledger.placed(newer, "dirt");
        ledger.broken(newer);
        ledger.picked("dirt", 1, 1.5, 0, 0.5);
        ledger.picked("dirt", 1, -1.52, 0, 0.5);
        assertEquals(0, ledger.uncreditedDrops());
        assertEquals(2, ledger.pickedCount());
    }

    @Test
    void rebuildingTheSameCellDoesNotOverwriteItsEarlierUncollectedDrops() {
        var ledger = new ScaffoldLedger(s -> { });
        Pos p = new Pos(0, 3, 0);
        for (int i = 0; i < 3; i++) {
            ledger.placed(p, "dirt");
            ledger.broken(p);
        }
        assertEquals(3, ledger.uncreditedDrops());
        ledger.picked("dirt", 2, 0.5, 0, 0.5);
        assertEquals(1, ledger.uncreditedDrops());
        ledger.recovered(p, "dirt");
        assertEquals(0, ledger.uncreditedDrops());
        assertEquals(1, ledger.standingCount());
    }

    @Test
    void replansAndDuplicateAcknowledgementsDoNotLoseOwnership() {
        var lines = new ArrayList<String>();
        var ledger = new ScaffoldLedger(lines::add);
        Pos p = new Pos(1, 8, 2);
        ledger.placed(p, "dirt");
        ledger.recovered(p, "dirt");
        ledger.placed(p, "dirt");
        assertEquals(1, ledger.standingCount());
        assertEquals(1, lines.size());
        ledger.broken(p);
        assertEquals(1, ledger.uncreditedDrops());
        assertEquals(0, ledger.pickedCount(), "breaking or despawning cannot count as pickup");
        ledger.picked("dirt", 1, 1.5, 0, 2.5);
        assertEquals(0, ledger.uncreditedDrops());
        assertEquals(1, ledger.pickedCount());
    }

    @Test
    void mergedDropsAndServerRejectedBreaksAreAccountedSeparately() {
        var ledger = new ScaffoldLedger(s -> { });
        Pos a = new Pos(0, 4, 0), b = new Pos(0, 5, 0);
        ledger.placed(a, "dirt");
        ledger.placed(b, "dirt");
        ledger.broken(a);
        ledger.broken(b);
        ledger.recovered(b, "dirt");
        assertEquals(1, ledger.standingCount());
        assertEquals(1, ledger.uncreditedDrops());
        ledger.picked("dirt", 2, 0.5, 0, 0.5);
        assertEquals(0, ledger.uncreditedDrops());
        assertEquals(2, ledger.pickedCount());
        ledger.rejected(b);
        assertEquals(0, ledger.standingCount());
    }

    @Test
    void pickingUpADistantOrDifferentItemDoesNotHideALostScaffoldDrop() {
        var ledger = new ScaffoldLedger(s -> { });
        Pos p = new Pos(0, 4, 0);
        ledger.placed(p, "dirt");
        ledger.broken(p);
        ledger.picked("stone", 1, 0.5, 0, 0.5);
        ledger.picked("dirt", 1, 20.5, 0, 0.5);
        assertEquals(1, ledger.uncreditedDrops());
    }
}
