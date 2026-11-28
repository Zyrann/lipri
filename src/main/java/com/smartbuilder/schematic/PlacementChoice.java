package com.smartbuilder.schematic;

/** Which of Litematica's schematic placements SmartBuilder reads. */
public enum PlacementChoice {
    /** The placement selected in Litematica if there is an enabled one; otherwise every enabled placement. */
    SELECTED_OR_ALL,
    /** Every enabled placement, whatever is selected. */
    ALL_ENABLED
}
