package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The power model of {@link RedstoneGuard} against what vanilla 1.21.1 does (each case names the vanilla rule it comes from, read from the decompiled
 * game code: {@code RedstoneView.getEmittedRedstonePower}, {@code PistonBlock.shouldExtend}, {@code RedstoneWireBlock}, {@code RedstoneTorchBlock},
 * {@code ObserverBlock}, {@code AbstractRedstoneGateBlock}). The structure is the FINISHED build; the sources named are switched on.
 */
class RedstoneModelTest {
    private static Pos p(int x, int y, int z) {
        return new Pos(x, y, z);
    }

    private static Scene scene() {
        Scene s = new Scene();
        s.def('#', Rs.stone());
        s.def('G', Rs.glass());
        s.def('R', Rs.redstoneBlock());
        s.def('T', Rs.torch());
        s.def('D', Rs.dust());
        s.def('P', Rs.piston(Face.NORTH));
        s.def('X', Rs.dropper(Face.NORTH));
        s.def('N', Rs.tnt());
        return s;
    }

    private static boolean powered(Scene s, List<Pos> sources, Pos machine, boolean observersFire) {
        RedstoneGuard g = new Planner(s.input()).initForTest().redstone();
        return g.poweredAt(g.finishedPower(sources, observersFire), machine);
    }

    @Test
    void aTorchNextToAPistonPowersIt() {
        Scene s = scene().layers("TP");
        assertTrue(powered(s, List.of(p(0, 0, 0)), p(1, 0, 0), false));
    }

    @Test
    void aTorchOnTopOfAPistonDoesNotPowerItItPowersOnlyTheBlockAboveIt() {
        // RedstoneTorchBlock.getWeakRedstonePower: LIT && UP != direction (direction = from the receiver to the torch): never the block it stands on
        Scene s = scene().layers("P", "T");
        assertFalse(powered(s, List.of(p(0, 1, 0)), p(0, 0, 0), false));
    }

    @Test
    void aRedstoneBlockPowersAnAdjacentPistonButNotOneBehindAStoneBlock() {
        // a redstone block gives WEAK power only: a stone next to it is not strongly powered, so a piston on the far side stays off
        assertTrue(powered(scene().layers("RP"), List.of(p(0, 0, 0)), p(1, 0, 0), false));
        assertFalse(powered(scene().layers("R#P"), List.of(p(0, 0, 0)), p(2, 0, 0), false));
    }

    @Test
    void aTorchUnderAStoneStronglyPowersItAndThePistonNextToTheStoneFires() {
        // RedstoneTorchBlock.getStrongRedstonePower: direction == DOWN, the block above the torch
        Scene s = scene().layers("T.", "#P");
        assertTrue(powered(s, List.of(p(0, 0, 0)), p(1, 1, 0), false));
    }

    @Test
    void aLeverOnAStoneStronglyPowersThatStone() {
        // LeverBlock.getStrongRedstonePower: getDirection(state) == direction, the block it is attached to
        Scene s = scene();
        s.def('L', Rs.lever(Face.WEST));
        s.layers("#L", "P.");
        assertTrue(powered(s, List.of(p(1, 0, 0)), p(0, 1, 0), false), "the piston on top of the powered stone");
        // ... but the lever weakly powers only what touches it: a stone on its other side is not strongly powered
        Scene t = scene();
        t.def('L', Rs.lever(Face.WEST));
        t.layers("#L#P");
        assertFalse(powered(t, List.of(p(1, 0, 0)), p(3, 0, 0), false));
    }

    @Test
    void aDustLinePointingIntoAPistonPowersItAlongsideItDoesNot() {
        // RedstoneWireBlock.getPlacementState: a wire connected on one side only is stretched to the other end - the last dust points at the piston
        Scene s = scene().layers("RDDDP");
        assertTrue(powered(s, List.of(p(0, 0, 0)), p(4, 0, 0), false));
        // a piston BESIDE the middle of the line: the wire runs east-west, so it does not point at the side
        Scene t = scene().layers("RDDD.", "..P..");
        assertFalse(powered(t, List.of(p(0, 0, 0)), p(2, 0, 1), false));
    }

    @Test
    void dustStronglyPowersTheBlockUnderItSoAPistonBesideThatBlockFires() {
        // RedstoneWireBlock.getStrongRedstonePower == the weak power, and the block below always gets it (direction != UP: no connection needed)
        // stone at (1,0,0), piston at (2,0,0), dust at (1,1,0) on the stone, redstone block at (0,1,0)
        Scene s = scene().layers(".#P", "RD.");
        assertTrue(powered(s, List.of(p(0, 1, 0)), p(2, 0, 0), false));
    }

    @Test
    void anObserverPowersTheBlockBehindItWhenItFires() {
        // ObserverBlock.getWeakRedstonePower: POWERED && FACING == direction: the back; getStrongRedstonePower is the same, so a conductor behind it
        // is strongly powered and passes the power on
        Scene s = scene();
        s.def('O', Rs.observer(Face.EAST));
        s.layers("PO#");
        assertTrue(powered(s, List.of(), p(0, 0, 0), true), "the piston directly behind the observer");
        assertFalse(powered(s, List.of(), p(0, 0, 0), false), "an observer that does not fire powers nothing");
        Scene t = scene();
        t.def('O', Rs.observer(Face.EAST));
        t.layers("#O#", "P..");
        assertTrue(powered(t, List.of(), p(0, 1, 0), true), "through the conductor behind the observer");
    }

    @Test
    void aTorchBesideTheAirAbovePistonPowersItByQuasiConnectivity() {
        // PistonBlock.shouldExtend: a source next to the cell ABOVE the piston (not the one below) powers it; a dropper the same (DispenserBlock)
        Scene t = scene().layers("P#", ".T");
        assertTrue(powered(t, List.of(p(1, 1, 0)), p(0, 0, 0), false), "piston");
        Scene u = scene().layers("X#", ".T");
        assertTrue(powered(u, List.of(p(1, 1, 0)), p(0, 0, 0), false), "dropper");
    }

    @Test
    void aRepeaterPassesPowerOnlyFromItsInputToItsOutput() {
        Scene s = scene();
        s.def('r', Rs.repeater(Face.WEST)); // input on the west side, output east
        s.layers("RrP");
        // R (0,0,0) -> repeater (1,0,0) -> piston (2,0,0)
        assertTrue(powered(s, List.of(p(0, 0, 0)), p(2, 0, 0), false));
        Scene t = scene();
        t.def('r', Rs.repeater(Face.EAST)); // reversed: the input is on the piston's side
        t.layers("RrP");
        assertFalse(powered(t, List.of(p(0, 0, 0)), p(2, 0, 0), false));
    }

    @Test
    void tntIsPoweredOnlyDirectly() {
        // TntBlock: isReceivingRedstonePower(pos) - no quasi-connectivity
        Scene s = scene().layers("NT");
        assertTrue(powered(s, List.of(p(1, 0, 0)), p(0, 0, 0), false));
        Scene t = scene().layers("N#", ".T");
        assertFalse(powered(t, List.of(p(1, 1, 0)), p(0, 0, 0), false), "next to the cell above it is not enough for TNT");
    }

    @Test
    void theEmissionTableMatchesTheVanillaCode() {
        Redstone torch = Redstone.of(Redstone.Kind.TORCH, Face.DOWN);
        assertFalse(torch.weakToward(Face.DOWN));
        assertTrue(torch.weakToward(Face.UP) && torch.weakToward(Face.EAST));
        assertTrue(torch.strongToward(Face.UP));
        assertFalse(torch.strongToward(Face.EAST));
        Redstone wallTorch = Redstone.of(Redstone.Kind.TORCH, Face.WEST); // hangs on the block to its west
        assertFalse(wallTorch.weakToward(Face.WEST));
        assertTrue(wallTorch.weakToward(Face.EAST) && wallTorch.weakToward(Face.UP) && wallTorch.weakToward(Face.DOWN));
        Redstone lever = Redstone.of(Redstone.Kind.SWITCH, Face.NORTH);
        assertTrue(lever.weakToward(Face.SOUTH) && lever.strongToward(Face.NORTH) && !lever.strongToward(Face.SOUTH));
        Redstone repeater = Redstone.of(Redstone.Kind.REPEATER, Face.NORTH); // input north, output south
        assertTrue(repeater.weakToward(Face.SOUTH));
        assertFalse(repeater.weakToward(Face.NORTH) || repeater.weakToward(Face.EAST));
        Redstone observer = Redstone.of(Redstone.Kind.OBSERVER, Face.UP); // watches up, output down
        assertTrue(observer.weakToward(Face.DOWN) && observer.strongToward(Face.DOWN));
        assertFalse(observer.weakToward(Face.UP));
        assertEquals(Redstone.Kind.NONE, Redstone.CONDUCTOR.kind());
        assertTrue(Redstone.CONDUCTOR.conductor());
    }
}
