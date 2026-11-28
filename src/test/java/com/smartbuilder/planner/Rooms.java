package com.smartbuilder.planner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Builds sealed rooms for tests: a floor, wall rings, one horizontally-facing block 'P' inside (with a stub to click), and a roof. */
final class Rooms {
    private Rooms() {
    }

    static String rows(int w, int d, char c) {
        return String.join("\n", Collections.nCopies(d, String.valueOf(c).repeat(w)));
    }

    static Scene room(int w, int d, int wallLayers, int pLayer, int px, int pz) {
        List<String> layers = new ArrayList<>();
        layers.add(rows(w, d, '#'));
        for (int l = 1; l <= wallLayers; l++) {
            StringBuilder sb = new StringBuilder();
            for (int z = 0; z < d; z++) {
                if (z > 0) sb.append('\n');
                for (int x = 0; x < w; x++) {
                    boolean ring = x == 0 || z == 0 || x == w - 1 || z == d - 1;
                    char c = ring ? '#' : '.';
                    if (!ring && x == px - 1 && z == pz) c = '#';
                    if (!ring && l == pLayer && x == px && z == pz) c = 'P';
                    sb.append(c);
                }
            }
            layers.add(sb.toString());
        }
        layers.add(rows(w, d, '#'));
        return new Scene().player(-2, 0, d / 2).layers(layers.toArray(new String[0]));
    }
}
