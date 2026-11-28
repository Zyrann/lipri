package com.smartbuilder.restock;

import com.smartbuilder.restock.RestockMath.Need;
import com.smartbuilder.restock.RestockMath.Picked;
import com.smartbuilder.restock.RestockMath.Room;
import com.smartbuilder.restock.RestockMath.Stack;
import com.smartbuilder.restock.RestockMath.Stop;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RestockMathTest {
    private static final ToIntFunction<String> SIZE = id -> id.endsWith("bucket") ? 16 : 64;

    @Test
    void tightRestockTakesScaffoldAndFirstStructuralStackBeforeLaterItems() {
        var slots = List.of(new Stack(0, "cobblestone", 3), new Stack(1, "dirt", 64),
            new Stack(2, "oak_stairs", 6), new Stack(3, "stone_bricks", 18));
        var order = new java.util.LinkedHashSet<>(List.of("dirt", "stone_bricks", "oak_stairs", "cobblestone"));
        var picked = RestockMath.pick(slots, map("stone_bricks", 18, "cobblestone", 3, "dirt", 6, "oak_stairs", 6),
            new Room(2, Map.of()), 0, SIZE, order);
        assertEquals(List.of(1, 3), picked.picks().stream().map(RestockMath.Pick::slot).toList());
        assertEquals(map("cobblestone", 3, "oak_stairs", 6), picked.stillWanted());
    }

    @Test
    void laterBucketsCannotTakeTheRoomNeededForTheFirstStructuralBlocks() {
        List<Stack> slots = List.of(new Stack(0, "water_bucket", 1), new Stack(1, "water_bucket", 1),
            new Stack(2, "water_bucket", 1), new Stack(3, "stone", 64), new Stack(4, "stone", 35), new Stack(5, "piston", 19));
        var wanted = map("water_bucket", 3, "stone", 99, "piston", 19);
        var picked = RestockMath.pick(slots, wanted, new Room(5, Map.of()), 1,
            id -> id.endsWith("bucket") ? 1 : 64, java.util.Set.of("stone", "piston"));
        assertEquals(List.of(3, 4, 5), picked.picks().stream().map(RestockMath.Pick::slot).toList());
        assertEquals(map("water_bucket", 3), picked.stillWanted());
        assertEquals(picked, RestockMath.pick(slots.reversed(), wanted, new Room(5, Map.of()), 1,
            id -> id.endsWith("bucket") ? 1 : 64, java.util.Set.of("piston", "stone")));
    }

    @Test
    void aPartialLoadLeavesRoomForMaterialsNeededOnTheFollowingTrip() {
        var slots = List.of(new Stack(0, "water_bucket", 1), new Stack(1, "water_bucket", 1),
            new Stack(2, "rail", 27), new Stack(3, "observer", 35));
        var wanted = map("water_bucket", 2, "rail", 27, "observer", 35);
        var first = RestockMath.pick(slots, wanted, new Room(3, Map.of()), 1,
            id -> id.endsWith("bucket") ? 1 : 64, java.util.Set.of("rail"));
        assertEquals(List.of(2), first.picks().stream().map(RestockMath.Pick::slot).toList());
        var second = RestockMath.pick(slots, first.stillWanted(), new Room(2, Map.of()), 1,
            id -> id.endsWith("bucket") ? 1 : 64, java.util.Set.of("observer"));
        assertEquals(List.of(3), second.picks().stream().map(RestockMath.Pick::slot).toList());
    }

    private static LinkedHashMap<String, Integer> map(Object... kv) {
        LinkedHashMap<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Integer) kv[i + 1]);
        return m;
    }

    @Test
    void transferOrderDoesNotDependOnEitherInputCollectionOrder() {
        List<Stack> slots = List.of(new Stack(9, "stone", 40), new Stack(2, "observer", 12), new Stack(6, "stone", 30));
        var forward = RestockMath.pick(slots, map("stone", 50, "observer", 12), new Room(3, Map.of()), 0, SIZE);
        var reverse = RestockMath.pick(slots.reversed(), map("observer", 12, "stone", 50), new Room(3, Map.of()), 0, SIZE);
        assertEquals(forward, reverse);
        assertEquals(List.of(2, 6, 9), forward.picks().stream().map(RestockMath.Pick::slot).toList());
    }

    @Test
    void carriedShulkerSlotsAreNumericAndWorldDistanceTiesAreStable() {
        Stop ten = new Stop("inventory:10", "ten", true, 0, 0, 0, true, Map.of("stone", 1));
        Stop two = new Stop("inventory:2", "two", true, 0, 0, 0, true, Map.of("stone", 1));
        Stop east = new Stop("world:1,0,0", "east", false, 1, 0, 0, true, Map.of("stone", 1));
        Stop west = new Stop("world:-1,0,0", "west", false, -1, 0, 0, true, Map.of("stone", 1));
        List<Stop> candidates = List.of(ten, east, two, west);
        var ordered = RestockMath.route(candidates, List.of("stone"), 0, 0, 0);
        assertEquals(List.of(two, ten, west, east), ordered);
        assertEquals(ordered, RestockMath.route(candidates.reversed(), List.of("stone"), 0, 0, 0));
    }

    @Test
    void needsAreSummedInTheOrderOfFirstUse() {
        List<List<Need>> steps = List.of(
            List.of(new Need("minecraft:stone", 1)), List.of(), List.of(new Need("minecraft:hopper", 1)), List.of(new Need("minecraft:stone", 1)),
            List.of(new Need("minecraft:observer", 2)));
        LinkedHashMap<String, Integer> n = RestockMath.needs(steps, 0, 5);
        assertEquals(List.of("minecraft:stone", "minecraft:hopper", "minecraft:observer"), List.copyOf(n.keySet()));
        assertEquals(2, n.get("minecraft:stone"));
        assertEquals(Map.of("minecraft:hopper", 1), RestockMath.needs(steps, 2, 3));
        assertEquals(Map.of(), RestockMath.needs(steps, 9, 20), "past the end: nothing");
    }

    @Test
    void whatRunsOutSoonIsOnlyWhatTheWindowPlacesAndTheInventoryLacks() {
        List<List<Need>> steps = List.of(List.of(new Need("a", 3)), List.of(new Need("b", 5)), List.of(new Need("c", 1)));
        assertEquals(map("a", 1, "b", 5), RestockMath.runsOutSoon(steps, 0, 2, Map.of("a", 2)));
        assertEquals(map(), RestockMath.runsOutSoon(steps, 0, 3, Map.of("a", 3, "b", 5, "c", 1)));
        assertEquals(map("c", 1), RestockMath.runsOutSoon(steps, 2, 40, Map.of()), "a window longer than the plan is cut at the plan's end");
    }

    @Test
    void missingEverywhereIsWhatNeitherTheInventoryNorAnySourceCovers() {
        LinkedHashMap<String, Integer> missing = RestockMath.missingEverywhere(map("stone", 100, "dirt", 30, "hopper", 5), Map.of("stone", 20, "hopper", 5), Map.of("stone", 50, "dirt", 40));
        assertEquals(map("stone", 30), missing);
    }

    @Test
    void takesStacksInSlotOrderAndStopsWhenTheCountIsReached() {
        List<Stack> chest = List.of(new Stack(0, "stone", 10), new Stack(1, "stone", 64), new Stack(2, "stone", 64), new Stack(5, "dirt", 64));
        Picked p = RestockMath.pick(chest, map("stone", 100), new Room(10, Map.of()), 1, SIZE);
        assertEquals(List.of(0, 1, 2), p.picks().stream().map(RestockMath.Pick::slot).toList(), "10 + 64 + 64 reach 100");
        assertTrue(p.stillWanted().isEmpty());
        assertTrue(!p.leftForRoom());
    }

    @Test
    void whatIsStillWantedIsReportedWhenTheContainerHasLess() {
        Picked p = RestockMath.pick(List.of(new Stack(0, "stone", 30)), map("stone", 100, "dirt", 5), new Room(10, Map.of()), 0, SIZE);
        assertEquals(map("stone", 70, "dirt", 5), p.stillWanted());
    }

    @Test
    void stacksThatDoNotFitAreLeftAndSaid() {
        // two free slots, one kept free: only one stack fits; the other is left for room (the build then says the inventory is full)
        List<Stack> chest = List.of(new Stack(0, "stone", 64), new Stack(1, "stone", 64));
        Picked p = RestockMath.pick(chest, map("stone", 128), new Room(2, Map.of()), 1, SIZE);
        assertEquals(1, p.picks().size());
        assertTrue(p.leftForRoom());
        assertEquals(map("stone", 64), p.stillWanted());
    }

    @Test
    void existingPartialStacksTakeWhatTheyCanBeforeAFreeSlotIsUsed() {
        // the inventory holds 40 stone (room for 24 more): a stack of 24 fits with NO free slot at all
        Picked p = RestockMath.pick(List.of(new Stack(3, "stone", 24)), map("stone", 24), new Room(0, Map.of("stone", 24)), 0, SIZE);
        assertEquals(1, p.picks().size());
        assertTrue(p.stillWanted().isEmpty());
        // 30 into room for 24: the 6 over need a slot, and there is none
        Picked q = RestockMath.pick(List.of(new Stack(3, "stone", 30)), map("stone", 30), new Room(0, Map.of("stone", 24)), 0, SIZE);
        assertTrue(q.picks().isEmpty());
        assertTrue(q.leftForRoom());
    }

    @Test
    void slotOrderAlsoDeterminesWhichStacksFitWhenRoomRunsOut() {
        List<Stack> chest = List.of(new Stack(0, "dirt", 64), new Stack(1, "observer", 64), new Stack(2, "stone", 64));
        // room for two stacks only: the first two matching slots get them, independently of the item-map order
        Picked p = RestockMath.pick(chest, map("stone", 64, "observer", 20, "dirt", 64), new Room(2, Map.of()), 0, SIZE);
        assertEquals(List.of("dirt", "observer"), p.picks().stream().map(RestockMath.Pick::item).toList());
        assertEquals(map("stone", 64), p.stillWanted());
    }

    @Test
    void stackSizesDifferPerItem() {
        // 40 water buckets (stack of 16) are 3 slots, not 1
        Picked p = RestockMath.pick(List.of(new Stack(0, "water_bucket", 16), new Stack(1, "water_bucket", 16), new Stack(2, "water_bucket", 8)), map("water_bucket", 40), new Room(2, Map.of()), 0, SIZE);
        assertEquals(2, p.picks().size());
        assertTrue(p.leftForRoom());
    }

    @Test
    void theRouteGoesToCarriedShulkersFirstThenNearestFirstAndSkipsContainersThatHoldNothingWanted() {
        Stop shulker = new Stop("inventory:4", "shulker box in slot 4", true, 0, 0, 0, true, Map.of("stone", 64));
        Stop far = new Stop("world:100,0,0", "chest", false, 100, 0, 0, true, Map.of("stone", 10));
        Stop near = new Stop("world:10,0,0", "barrel", false, 10, 0, 0, true, Map.of("stone", 10));
        Stop useless = new Stop("world:5,0,0", "chest", false, 5, 0, 0, true, Map.of("diamond", 10));
        Stop unknown = new Stop("world:20,0,0", "chest", false, 20, 0, 0, false, Map.of());
        List<Stop> r = RestockMath.route(List.of(far, useless, near, shulker, unknown), List.of("stone"), 0, 0, 0);
        assertEquals(List.of("inventory:4", "world:10,0,0", "world:20,0,0", "world:100,0,0"), r.stream().map(Stop::id).toList());
    }
}
