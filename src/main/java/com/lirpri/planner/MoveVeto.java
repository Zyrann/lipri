package com.lirpri.planner;

/** A target and floor that the live walker failed to reach in this build. */
public record MoveVeto(Pos target, Pos stand) {
}
