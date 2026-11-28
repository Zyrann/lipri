package com.smartbuilder.execute;

import com.smartbuilder.materials.BlockMaterials;
import com.smartbuilder.materials.InventoryCounter;
import com.smartbuilder.materials.MaterialMapper;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.restock.ContainerKind;
import com.smartbuilder.restock.RestockMath;
import com.smartbuilder.restock.ShulkerLedger;
import com.smartbuilder.restock.SourceBook;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Stage 7, the session's side of restocking: what the plan will place (per step), what the player carries, which containers there are, and WHEN to go.
 *
 * <p>A trip is planned, not forced by running out: the next {@code restock-lookahead} steps are looked at (extended over a whole run of redstone parts), and
 * when something they place is not in the inventory the session goes to the containers at the next good moment - on the ground (not on a scaffold pillar), no
 * follow-up click pending, not in the middle of a run of power sources / observers. It takes what is needed SOONEST first, scaffold blocks included, as much
 * as fits ({@link RestockMath#pick}), and never drops anything. The answer of {@link #decide} is a trip, nothing (carry on), or a problem the build must stop for.
 */
public final class Restocker {
    enum Kind { NONE, TRIP, PROBLEM }

    record Decision(Kind kind, String message, RestockAction action) {
        static final Decision NONE = new Decision(Kind.NONE, "", null);
    }

    private final MinecraftClient mc;
    private final ExecContext ctx;
    private final ExecSettings settings;
    private List<List<RestockMath.Need>> perStep = List.of();
    /** Per plan step: is it a power source / observer / TNT (a run of those is not left in the middle: the lookahead covers all of it)? */
    private boolean[] sensitive = new boolean[0];
    private Set<BlockPos> excluded = Set.of();
    private Set<BlockPos> clearCells = Set.of();
    private BlockPos boxMin = BlockPos.ORIGIN, boxMax = BlockPos.ORIGIN;
    private int trips, emptyTrips;
    private final List<String> tripLines = new ArrayList<>();
    private String lastWanted = "";
    /** The last trip took nothing although the containers had it: the inventory has no room (it is full of things the build does not need). */
    private boolean lastNoRoom;
    private int scaffoldReserve;
    private java.util.function.Predicate<Item> pendingRepair = item -> false;

    void pendingRepairs(java.util.function.Predicate<Item> predicate) { pendingRepair = predicate; }

    void requireScaffold(int reserve) { scaffoldReserve = Math.max(scaffoldReserve, reserve); }
    /** Free slots when that trip ended: more than that = room was made. */
    private int lastFree;

    Restocker(MinecraftClient mc, ExecContext ctx, ExecSettings settings) {
        this.mc = mc;
        this.ctx = ctx;
        this.settings = settings;
    }

    /** For the commands (no build running): only the questions about what there is. */
    public Restocker(MinecraftClient mc, ExecSettings settings) {
        this(mc, null, settings);
    }

    /** The schematic's own cells (every block of the placement, ignored ones too: never opened, never raided) and the box it stands in. */
    public void setSchematic(Set<BlockPos> cells, BlockPos min, BlockPos max) {
        this.excluded = cells;
        this.boxMin = min;
        this.boxMax = max;
    }

    void setClearCells(Set<BlockPos> cells) {
        this.clearCells = cells;
    }

    private boolean insideBox(BlockPos p) {
        return p.getX() >= boxMin.getX() && p.getX() <= boxMax.getX() && p.getY() >= boxMin.getY() && p.getY() <= boxMax.getY() && p.getZ() >= boxMin.getZ() && p.getZ() <= boxMax.getZ();
    }

    /** A shulker box must not be put down in the build's box (a margin of 2 around it, the cells to clear included). */
    private boolean inBuild(BlockPos p) {
        if (clearCells.contains(p)) return true;
        return p.getX() >= boxMin.getX() - 2 && p.getX() <= boxMax.getX() + 2 && p.getZ() >= boxMin.getZ() - 2 && p.getZ() <= boxMax.getZ() + 2
            && p.getY() >= boxMin.getY() - 2 && p.getY() <= boxMax.getY() + 4;
    }

    /** What each step consumes, with the largest climb's initial stock counted once on the first temporary placement. */
    void newPlan(Plan plan, Function<PlanStep, BlockState> stateOf, Block scaffold, int peak) {
        List<List<RestockMath.Need>> out = new ArrayList<>(plan.steps().size());
        boolean scaffoldCounted = false;
        sensitive = new boolean[plan.steps().size()];
        int idx = 0;
        for (PlanStep s : plan.steps()) {
            sensitive[idx++] = s.phase() == com.smartbuilder.planner.Phase.OBSERVERS || s.phase() == com.smartbuilder.planner.Phase.POWER || s.phase() == com.smartbuilder.planner.Phase.TNT;
            List<RestockMath.Need> needs = new ArrayList<>();
            if (s.type().consumesMaterials()) {
                BlockState st = stateOf.apply(s);
                if (st != null) for (BlockMaterials.ItemNeed n : MaterialMapper.forStep(st, s.type()).items()) needs.add(new RestockMath.Need(id(n.item()), n.count()));
            } else if (s.type() == StepType.PLACE_TEMP && !scaffoldCounted && scaffold != null && peak > 0) {
                scaffoldCounted = true;
                needs.add(new RestockMath.Need(id(scaffold.asItem()), peak));
            }
            out.add(needs);
        }
        perStep = out;
    }

    private static String id(Item item) {
        return Registries.ITEM.getId(item).toString();
    }

    private static Item item(String id) {
        return Registries.ITEM.get(Identifier.tryParse(id));
    }

    static boolean isShulker(ItemStack s) {
        return !s.isEmpty() && s.getItem() instanceof BlockItem bi && bi.getBlock() instanceof ShulkerBoxBlock;
    }

    /** What a shulker box in the inventory holds: the item stack carries it (the client knows, no screen needed). */
    static Map<String, Integer> shulkerContents(ItemStack stack) {
        Map<String, Integer> m = new LinkedHashMap<>();
        ContainerComponent comp = stack.get(DataComponentTypes.CONTAINER);
        if (comp != null) for (ItemStack s : comp.iterateNonEmpty()) m.merge(id(s.getItem()), s.getCount(), Integer::sum);
        return m;
    }

    // ================================================================== what there is

    /** One place to take from, with how the executor reaches it. */
    private record Cand(RestockMath.Stop info, RestockAction.StopSpec spec) {
    }

    private List<Cand> candidates() {
        List<Cand> out = new ArrayList<>();
        ClientPlayerEntity p = mc.player;
        for (SourceBook.Candidate c : SourceBook.get(mc).candidates(mc, excluded, settings.useNearbyContainers(), settings.nearbyRadius())) {
            // A container nobody marked that stands inside the box of the build (a chest the owner keeps in the build area, where the schematic has air) is the build's
            // business, not a source: the clear phase may break it. Marking it by hand is the way to say "take from this one".
            if (!c.marked() && insideBox(c.pos())) continue;
            RestockMath.Stop info = new RestockMath.Stop("world:" + c.pos().getX() + "," + c.pos().getY() + "," + c.pos().getZ(), c.label(), false,
                c.pos().getX() + 0.5, c.pos().getY() + 0.5, c.pos().getZ() + 0.5, c.looked(), c.seen());
            out.add(new Cand(info, new RestockAction.StopSpec(info, c.kind(), c.pos(), null)));
        }
        if (settings.useInventoryShulkers() && p != null) {
            for (int i = 0; i < 36; i++) {
                ItemStack st = p.getInventory().getStack(i);
                if (!isShulker(st)) continue;
                RestockMath.Stop info = new RestockMath.Stop("inventory:" + i, st.getName().getString() + " in your inventory (slot " + (i + 1) + ")", true, p.getX(), p.getY(), p.getZ(),
                    true, shulkerContents(st));
                out.add(new Cand(info, new RestockAction.StopSpec(info, ContainerKind.SHULKER_BOX, null, st.copy())));
            }
        }
        return out;
    }

    /** Is there any place to take from at all? */
    public boolean anySource() {
        return !candidates().isEmpty();
    }

    /** Containers whose contents the builder has never seen (they are looked into before anything is called "missing everywhere"). */
    public int unknownSources() {
        int n = 0;
        for (Cand c : candidates()) if (!c.info().looked()) n++;
        return n;
    }

    /**
     * What the sources hold, split by where it is: {@code shulkers} = inside the shulker boxes in the inventory (the item stack carries the contents: the client
     * knows without opening one), {@code containers} = what the marked / nearby containers held when the builder last looked inside. This is the ONE place that
     * answers "what is in my storage": the screen, the HUDs, {@code /sb materials} and the builder's own start check all read it (through
     * {@link com.smartbuilder.materials.MaterialStock}), so they cannot disagree.
     */
    public record Held(Map<Item, Integer> shulkers, Map<Item, Integer> containers) {
        /** Both together, summed per item. */
        public Map<Item, Integer> all() {
            Map<Item, Integer> out = new HashMap<>(shulkers);
            for (Map.Entry<Item, Integer> e : containers.entrySet()) out.merge(e.getKey(), e.getValue(), Integer::sum);
            return out;
        }
    }

    public Held held() {
        Map<Item, Integer> shulkers = new HashMap<>(), containers = new HashMap<>();
        for (Cand c : candidates()) {
            Map<Item, Integer> into = c.info().shulker() ? shulkers : containers;
            for (Map.Entry<String, Integer> e : c.info().seen().entrySet()) {
                Item it = item(e.getKey());
                if (it != null) into.merge(it, e.getValue(), Integer::sum);
            }
        }
        return new Held(shulkers, containers);
    }

    /** Everything the known containers (and the shulker boxes carried) hold, summed per item. */
    public Map<Item, Integer> sourceCounts() {
        return held().all();
    }

    /** Lines for the materials report / the build log: every source, what it held when the builder last looked. */
    public List<String> describeSources() {
        List<String> out = new ArrayList<>();
        for (Cand c : candidates()) {
            StringBuilder b = new StringBuilder(c.info().label()).append(": ");
            if (!c.info().looked()) b.append("never looked into (it is opened at the start of the build)");
            else if (c.info().seen().isEmpty()) b.append("empty");
            else {
                int n = 0;
                for (Map.Entry<String, Integer> e : c.info().seen().entrySet()) {
                    if (n++ > 0) b.append(", ");
                    b.append(e.getValue()).append(" x ").append(item(e.getKey()).getName().getString());
                    if (n >= 12) {
                        b.append(", ... ").append(c.info().seen().size() - 12).append(" more kind(s)");
                        break;
                    }
                }
            }
            out.add(b.toString());
        }
        return out;
    }

    // ================================================================== when to go

    /**
     * Should the session go to the containers now? {@code forceNow}: look beyond the window (the start of the build: whatever the plan lacks is fetched).
     * NONE = carry on; TRIP = the action to run; PROBLEM = the build must stop and say it.
     */
    Decision decide(int stepIndex, boolean forceNow, String why) {
        ClientPlayerEntity p = mc.player;
        if (p == null) return Decision.NONE;
        Map<String, Integer> inv = ids(InventoryCounter.count(p));
        LinkedHashMap<String, Integer> soon = RestockMath.runsOutSoon(perStep, stepIndex, window(stepIndex), inv);
        var remainingUses = RestockMath.needs(perStep, stepIndex, Integer.MAX_VALUE);
        LinkedHashMap<String, Integer> all = RestockMath.lacking(remainingUses, inv);
        capWaterShortage(soon, remainingUses, inv);
        capWaterShortage(all, remainingUses, inv);
        // A scheduled break/pickup comes before this item is consumed. Defer
        // fetching it, without adding an uncollected drop to inventory stock.
        soon.keySet().removeIf(id -> pendingRepair.test(item(id)));
        all.keySet().removeIf(id -> pendingRepair.test(item(id)));
        if (ctx != null && ctx.scaffold != null && scaffoldReserve > 0) {
            String scaffoldId = id(ctx.scaffold.asItem());
            int shortOf = Math.max(0, scaffoldReserve - inv.getOrDefault(scaffoldId, 0));
            if (shortOf > 0) {
                // The reserve must be carried before departure even if the first temp step is later.
                soon.putFirst(scaffoldId, Math.max(shortOf, soon.getOrDefault(scaffoldId, 0)));
                all.merge(scaffoldId, shortOf, Math::max);
            } else scaffoldReserve = 0;
        }
        if (all.isEmpty() || (soon.isEmpty() && !forceNow)) return Decision.NONE;
        List<Cand> cands = candidates();
        List<RestockMath.Stop> infos = new ArrayList<>();
        for (Cand c : cands) infos.add(c.info());
        List<RestockMath.Stop> route = RestockMath.route(infos, all.keySet(), p.getX(), p.getY(), p.getZ());
        String lacking = text(soon.isEmpty() ? all : soon);
        if (route.isEmpty()) {
            if (soon.isEmpty()) return Decision.NONE;
            return new Decision(Kind.PROBLEM, lacking + " will run out within the next " + settings.restockLookahead() + " steps and no container is known to hold it"
                + (cands.isEmpty() ? " (nothing to take from: mark a chest with /sb source add, turn on use-nearby-containers, or carry a shulker box)" : " (the containers looked into do not have it)"), null);
        }
        if (lastNoRoom) {
            // The last trip found what is needed and had no room to take it. Room made since (a stack used up, the owner took something out): try again. Otherwise carry on
            // as long as the build does not need it within the next 3 steps - slots free up as stacks are used - and STOP, saying so, when it does.
            if (freeSlots(p) > lastFree) lastNoRoom = false;
            else if (urgentShortage(stepIndex, remainingUses, inv)) {
                return new Decision(Kind.PROBLEM, "your inventory is full of things the build does not need: the containers hold " + text(all)
                    + " but there is no room to take it. Make room (store or drop stacks yourself - the builder never throws anything away), then it goes on", null);
            } else {
                return Decision.NONE;
            }
        }
        String key = all.toString();
        if (key.equals(lastWanted) && emptyTrips >= 2) {
            return new Decision(Kind.PROBLEM, "the containers do not hold what the build needs: " + text(all), null);
        }
        lastWanted = key;
        Map<String, RestockAction.StopSpec> byId = new HashMap<>();
        for (Cand c : cands) byId.put(c.info().id(), c.spec());
        List<RestockAction.StopSpec> specs = new ArrayList<>();
        for (RestockMath.Stop s : route) specs.add(byId.get(s.id()));
        LinkedHashMap<Item, Integer> wanted = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : all.entrySet()) wanted.put(item(e.getKey()), e.getValue());
        RestockAction a = new RestockAction(specs, wanted, SourceBook.get(mc), ShulkerLedger.get(mc), this::inBuild, settings.restockReserveSlots(), why);
        a.neededSoon = new LinkedHashSet<>(soon.keySet());
        return new Decision(Kind.TRIP, "go to " + route.size() + " container(s) for " + lacking, a);
    }

    private boolean urgentShortage(int stepIndex, Map<String, Integer> uses, Map<String, Integer> inventory) {
        var urgent = RestockMath.runsOutSoon(perStep, stepIndex, 3, inventory);
        capWaterShortage(urgent, uses, inventory);
        return !urgent.isEmpty();
    }

    private void capWaterShortage(Map<String, Integer> shortage, Map<String, Integer> uses, Map<String, Integer> inventory) {
        String water = id(net.minecraft.item.Items.WATER_BUCKET);
        int count = uses.getOrDefault(water, 0);
        if (!shortage.containsKey(water) || count == 0) return;
        var policy = com.smartbuilder.materials.WaterSupplyPolicy.carriedRequirements(
            Map.of(net.minecraft.item.Items.WATER_BUCKET, count), mc.world, boxMin, boxMax);
        int missing = Math.max(0, policy.getOrDefault(net.minecraft.item.Items.WATER_BUCKET, count) - inventory.getOrDefault(water, 0));
        if (missing == 0) shortage.remove(water); else shortage.put(water, missing);
    }

    /** The number of steps a trip looks ahead: the setting, extended to the end of a run of power sources / observers it reaches into (all of a redstone run is fetched before it starts). */
    private int window(int from) {
        int end = Math.min(perStep.size(), from + settings.restockLookahead());
        boolean touches = false;
        for (int i = from; i < end; i++) if (i < sensitive.length && sensitive[i]) touches = true;
        if (touches) while (end < sensitive.length && sensitive[end]) end++;
        return Math.max(1, end - from);
    }

    private static int freeSlots(ClientPlayerEntity p) {
        int n = 0;
        for (int i = 0; i < 36; i++) if (p.getInventory().getStack(i).isEmpty()) n++;
        return n;
    }

    /** Cheap: is there any chance of a source (the setting, a marked container, a shulker box carried), without scanning anything? */
    boolean anySourceCheap() {
        if (settings.useNearbyContainers() || !SourceBook.get(mc).marked().isEmpty()) return true;
        if (!settings.useInventoryShulkers() || mc.player == null) return false;
        for (int i = 0; i < 36; i++) if (isShulker(mc.player.getInventory().getStack(i))) return true;
        return false;
    }

    /** What the finished trip did (counted, logged, remembered for the final report). */
    void tripDone(RestockAction a) {
        trips++;
        lastNoRoom = a.noRoom && !a.tookSomething();
        if (mc.player != null) lastFree = freeSlots(mc.player);
        if (a.tookSomething()) emptyTrips = 0;
        else if (!lastNoRoom) emptyTrips++; // (a trip that found it and had no room is a room problem, not an empty container)
        tripLines.add("trip " + trips + " (" + a.describe() + "): took " + a.summary());
    }

    /** The owner resumed (or the harness did): what went wrong before is tried again. */
    void forgetProblems() {
        lastNoRoom = false;
        emptyTrips = 0;
        lastWanted = "";
    }

    int trips() {
        return trips;
    }

    List<String> report() {
        List<String> out = new ArrayList<>();
        if (trips > 0) {
            out.add("restocking: " + trips + " trip(s)");
            for (String l : tripLines) out.add("   " + l);
        }
        return out;
    }

    private static Map<String, Integer> ids(Map<Item, Integer> m) {
        Map<String, Integer> out = new HashMap<>();
        for (Map.Entry<Item, Integer> e : m.entrySet()) out.put(id(e.getKey()), e.getValue());
        return out;
    }

    private static String text(Map<String, Integer> m) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Integer> e : m.entrySet()) b.append(b.length() == 0 ? "" : ", ").append(e.getValue()).append(" x ").append(item(e.getKey()).getName().getString());
        return b.toString();
    }
}
