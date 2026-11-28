package com.smartbuilder.execute;

import com.smartbuilder.walk.MovementProfile;
import net.minecraft.block.Block;

import java.util.List;

/**
 * The executor's settings, read from {@code SbConfig} when a build starts (so a change in the SETTINGS tab applies to the
 * next {@code /sb start} / {@code /sb resume}).
 *
 * @param reach              the ONE reach (4.5 minus the reach margin): planner, validator, re-solver and executor use the same value
 * @param profile            how fast and how carefully to move, turn and click (all the numbers are in {@link MovementProfile})
 * @param verifyTicks        how long to wait for the server to confirm a block change before retrying
 * @param pauseOnFocusLoss   pause when the game window loses focus
 * @param scaffoldBlocks     blocks allowed as temporary scaffold, in order of preference
 * @param pickupDrops        walk over dropped scaffold blocks to pick them up
 * @param pickupDetour       most blocks out of his way the player walks for one drop
 * @param allowBreakContainersWithItems Stage 5: may break a container (chest, barrel, hopper, furnace, dispenser/dropper, brewing stand) that still
 *                           holds items; off (default) pauses the build and asks first instead of breaking it
 * @param stuckSeconds       Stage 6: the stuck watchdog trips when no block of the build was placed or mined for this many seconds
 * @param useNearbyContainers Stage 7: also take materials from any chest, barrel, ender chest or shulker box within {@code nearbyRadius} blocks of the player
 * @param useInventoryShulkers Stage 7: shulker boxes in the inventory are put down, emptied of what the build needs and picked up again
 * @param restockLookahead   Stage 7: how many steps ahead a trip is planned (what the next steps place and the inventory lacks is fetched at the next good moment)
 * @param restockReserveSlots Stage 7: inventory slots a trip leaves free (for the drops of the scaffold, and for a shulker box that comes back)
 * @param serverSafetyMarginMillis extra real time around multiplayer mining; at least one tick, unused in single-player
 */
public record ExecSettings(double reach, MovementProfile profile, int verifyTicks, boolean pauseOnFocusLoss, List<Block> scaffoldBlocks,
                           boolean pickupDrops, double pickupDetour, boolean allowBreakContainersWithItems,
                           int stuckSeconds, boolean useNearbyContainers, int nearbyRadius, boolean useInventoryShulkers, int restockLookahead, int restockReserveSlots,
                           int serverSafetyMarginMillis) {

    public ExecSettings {
        serverSafetyMarginMillis = Math.max(50, serverSafetyMarginMillis);
    }

    /** The watchdog's limit in ticks. */
    public long stuckTicks() {
        return Math.max(1, stuckSeconds) * 20L;
    }

    /** Retries of one failed action (a click the server reverted, a jump that missed) before the build stops. */
    public static final int MAX_RETRIES = 3;

    /** Shortest pause between two clicks (ticks). */
    public int minDelayTicks() {
        return profile.minClickDelayTicks();
    }

    /** Longest pause between two clicks (ticks). */
    public int maxDelayTicks() {
        return Math.max(profile.minClickDelayTicks(), profile.maxClickDelayTicks());
    }

    /** Turn speed of an aim: degrees per tick on average (see {@link MovementProfile#turnDegPerTick}). */
    public double turnDegPerTick() {
        return profile.turnDegPerTick();
    }
}
