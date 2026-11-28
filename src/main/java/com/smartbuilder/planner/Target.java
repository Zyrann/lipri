package com.smartbuilder.planner;

/** A block the schematic wants: where, which state (an opaque id, only compared for equality) and its rules. */
public record Target(Pos pos, int stateId, BlockRules rules, int dryStateId) {
    public Target(Pos pos, int stateId, BlockRules rules) { this(pos, stateId, rules, 0); }
}
