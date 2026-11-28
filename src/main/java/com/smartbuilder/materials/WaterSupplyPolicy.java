package com.smartbuilder.materials;

import com.smartbuilder.execute.WaterRefillSites;
import com.smartbuilder.planner.WaterBudget;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import java.util.LinkedHashMap;
import java.util.Map;

/** One carried-bucket requirement shared by the builder and every material report. Uses remain separate. */
public final class WaterSupplyPolicy {
    private WaterSupplyPolicy() { }
    private record Certificate(java.lang.ref.WeakReference<World> world, BlockPos min, BlockPos max, BlockPos source, Map<Item, Integer> structures) { }
    private static Certificate certificate;

    public static void certify(World world, BlockPos min, BlockPos max, BlockPos source) {
        certificate = new Certificate(new java.lang.ref.WeakReference<>(world), min.toImmutable(), max.toImmutable(), source.toImmutable(), Map.of());
    }

    public static void certifyPool(World world, BlockPos min, BlockPos max, BlockPos source, Item solid, int plugs) {
        certificate = new Certificate(new java.lang.ref.WeakReference<>(world), min.toImmutable(), max.toImmutable(), source.toImmutable(), plugs > 0 ? Map.of(solid, plugs) : Map.of());
    }

    public static void planPool(World world, BlockPos min, BlockPos max, Item solid, int walls) {
        certificate = new Certificate(new java.lang.ref.WeakReference<>(world), min.toImmutable(), max.toImmutable(), null, Map.of(solid, walls));
    }

    public static Map<Item, Integer> carriedRequirements(Map<Item, Integer> uses, World world, BlockPos min, BlockPos max) {
        Certificate proof = certificate;
        if (proof == null || world == null || min == null || max == null || proof.world().get() != world
            || !inside(min, proof.min(), proof.max()) || !inside(max, proof.min(), proof.max())
            || proof.source() != null && !WaterRefillSites.regenerates(world, proof.source())) return uses;
        Integer water = uses.get(Items.WATER_BUCKET);
        Map<Item, Integer> result = new LinkedHashMap<>(uses);
        if (water != null) result.put(Items.WATER_BUCKET, WaterBudget.filledBuckets(water, proof.source() != null, proof.source() == null));
        proof.structures().forEach((item, count) -> result.merge(item, count, Integer::sum));
        return result;
    }

    private static boolean inside(BlockPos p, BlockPos min, BlockPos max) {
        return p.getX() >= min.getX() && p.getX() <= max.getX() && p.getY() >= min.getY() && p.getY() <= max.getY()
            && p.getZ() >= min.getZ() && p.getZ() <= max.getZ();
    }
}
