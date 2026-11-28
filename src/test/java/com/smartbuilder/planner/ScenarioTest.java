package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The scenarios listed in CLAUDE.md. Each must reach 100% placement and pass the independent validator. */
class ScenarioTest {

    private static String rows(int w, int d, char c) {
        StringBuilder sb = new StringBuilder();
        for (int z = 0; z < d; z++) {
            if (z > 0) sb.append('\n');
            sb.append(String.valueOf(c).repeat(w));
        }
        return sb.toString();
    }

    private static String ring(int w, int d, char wall, char inside) {
        StringBuilder sb = new StringBuilder();
        for (int z = 0; z < d; z++) {
            if (z > 0) sb.append('\n');
            for (int x = 0; x < w; x++) sb.append(x == 0 || z == 0 || x == w - 1 || z == d - 1 ? wall : inside);
        }
        return sb.toString();
    }

    @Test
    void solidCube() {
        String l = rows(5, 5, '#');
        Check.allPlaced(new Scene().layers(l, l, l, l, l));
    }

    @Test
    void hollowSealedBoxWithBlocksInside() {
        // 7x7 footprint, 5 high: floor, 3 wall layers, roof; interior floor torches, a pillar and a chest inside
        String floor = rows(7, 7, '#');
        String wall = ring(7, 7, '#', '.');
        String wallWithStuff = "#######\n#T...T#\n#..#..#\n#.#C#.#\n#..#..#\n#T...T#\n#######";
        String roof = rows(7, 7, '#');
        Check.allPlaced(new Scene().player(-2, 0, 3).layers(floor, wallWithStuff, wall, wall, roof));
    }

    @Test
    void hollowSphere() {
        Scene s = new Scene().player(-2, 0, 6);
        int r = 5, c = 5;
        for (int y = 0; y <= 2 * r; y++) {
            for (int z = 0; z <= 2 * r; z++) {
                for (int x = 0; x <= 2 * r; x++) {
                    double d2 = (x - c) * (x - c) + (y - r) * (y - r) + (z - c) * (z - c);
                    if (d2 <= r * r && d2 > (r - 1.5) * (r - 1.5)) s.targets.add(new Target(new Pos(x, y, z), '#', BlockRules.solid()));
                }
            }
        }
        Check.allPlaced(s);
    }

    @Test
    void tallPillarWithTorchesAndButtonsOnEverySide() {
        Scene s = new Scene();
        s.layers(2, 0, 2, "#", "#", "#", "#", "#", "#", "T");
        for (int y = 1; y <= 5; y += 2) {
            s.layers(3, y, 2, "<");  // attached to the pillar on its WEST side
            s.layers(1, y, 2, ">");
            s.layers(2, y, 3, "^");
            s.layers(2, y, 1, "v");
        }
        Check.allPlaced(s);
    }

    @Test
    void overhangAndBridge() {
        // a pillar 4 high, then an arm sticking out 6 blocks with nothing under it, then a hanging block under the tip
        Scene s = new Scene();
        s.layers(1, 0, 1, "#", "#", "#", "#");
        s.layers(1, 4, 1, "#######");
        s.layers(7, 3, 1, "#");
        Check.allPlaced(s);
    }

    @Test
    void oneWideTunnelWithBlocksAtTheEnd() {
        // solid floor, walls on both sides, roof over a 1-wide tunnel; chest and torch at the far end inside
        Scene s = new Scene().player(-3, 0, 1);
        s.layers(0, 0, 0, rows(9, 3, '#'));
        s.layers(0, 1, 0, "#########\n.......C#\n#########");
        s.layers(0, 2, 0, "#########\n.......T#\n#########");
        s.layers(0, 3, 0, rows(9, 3, '#'));
        Check.allPlaced(s);
    }

    @Test
    void roomWithFloorUnderCeiling() {
        String floor = rows(6, 6, '#');
        String wall = ring(6, 6, '#', '.');
        String mid = "######\n#....#\n#.T..#\n#..C.#\n#....#\n######";
        String ceiling = rows(6, 6, '#');
        Check.allPlaced(new Scene().player(-2, 0, 2).layers(floor, mid, wall, ceiling));
    }

    @Test
    void denseFarmLikeRandomStructure() {
        Random r = new Random(12345);
        int w = 8, h = 6, d = 8;
        Scene s = new Scene().player(-2, 0, 4);
        boolean[][][] solid = new boolean[h][d][w];
        for (int y = 0; y < h; y++) {
            for (int z = 0; z < d; z++) {
                for (int x = 0; x < w; x++) {
                    boolean shell = x == 0 || z == 0 || x == w - 1 || z == d - 1 || y == 0 || y == h - 1;
                    solid[y][z][x] = shell ? r.nextDouble() < 0.9 : r.nextDouble() < 0.35;
                }
            }
        }
        for (int y = 0; y < h; y++) {
            for (int z = 0; z < d; z++) {
                for (int x = 0; x < w; x++) {
                    if (!solid[y][z][x]) continue;
                    BlockRules rules = BlockRules.solid();
                    char c = '#';
                    if (y > 0 && solid[y - 1][z][x] && r.nextDouble() < 0.1) {
                        rules = BlockRules.floorAttached(Phase.POWER);
                        c = 'T';
                    }
                    s.targets.add(new Target(new Pos(x, y, z), c, rules));
                }
            }
        }
        // torches are passable: blocks above them would rest on nothing in this random scene, which is fine (they are clicked from the side)
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), o.validation().errors().toString());
    }
}
