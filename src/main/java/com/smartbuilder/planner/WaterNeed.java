package com.smartbuilder.planner;

/** Water that must already exist before placing an aquatic block. */
public enum WaterNeed {
    NONE,
    /** Kelp/seagrass/coral fans: a source or a full falling water cell (fluid level 8). */
    FULL_CELL,
    /** A wet sea pickle's placement checks the still-water fluid itself. */
    SOURCE,
    /** A live coral block survives when water touches any of its six sides. */
    TOUCHING
}
