package com.smartbuilder.execute;

import com.smartbuilder.execute.solve.Click;
import com.smartbuilder.execute.solve.ClickSolver;
import com.smartbuilder.materials.InventoryCounter;
import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Phase;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.restock.ContainerKind;
import com.smartbuilder.restock.RestockMath;
import com.smartbuilder.restock.ShulkerLedger;
import com.smartbuilder.restock.SourceBook;
import net.minecraft.block.BlockState;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * A restock trip (Stage 7): go to the containers the builder may use, open each one the way a player does, shift-click the stacks the build needs into the
 * inventory, close it, and go on to the next - then the session walks back and plans again from where the player really is.
 *
 * <p><b>Opening</b> is an ordinary right-click: a spot to stand on that the walker can reach, a click the game's own ray confirms (reach and line of sight, no
 * sneaking), the click made in the executor's tick at the start of the client tick like every other click ({@link Clicks}). <b>Inventory clicks</b> happen only
 * while the screen is open and the player stands still, one shift-click at a time with a human pause (3 - 8 ticks, and a reaction time after the screen
 * showed), whole stacks only ({@link RestockMath#pick}: matching slots in ascending order, each only if it fits), then the screen is closed with the close packet like a player
 * closing it. The session does not pause for this screen ({@link ExecContext#ownScreen}).
 *
 * <p><b>A shulker box in the inventory</b> is put down on a safe spot (outside the build, flat, room for the lid - {@link RestockSpots#shulkerSpot}), opened and
 * emptied of what is needed like a chest, broken with the best tool and picked up again. It is written to the {@link ShulkerLedger} BEFORE it is placed and
 * crossed out only when it is back in the inventory; if it cannot be found after breaking, the trip stops and says where it should be. One free slot is always
 * kept for it. A shulker is never left behind: once it stands in the world, every path of this action leads to breaking it.
 *
 * <p>Never touched here: anything that is not in the stop list the session made (marked containers, nearby containers when the setting is on, shulker boxes in the
 * inventory - never a container of the schematic, an ignored cell, or an unmarked trapped chest: {@link SourceBook#candidates}). Nothing is ever dropped or thrown.
 */
final class RestockAction extends Action {
    /** One place to take from: a container in the world, or a shulker box carried in the inventory ({@code shulker}). */
    record StopSpec(RestockMath.Stop info, ContainerKind kind, BlockPos pos, ItemStack shulker, boolean recover) {
        StopSpec(RestockMath.Stop info, ContainerKind kind, BlockPos pos, ItemStack shulker) {
            this(info, kind, pos, shulker, false);
        }
    }

    private enum Phase2 {
        NEXT, STAND, WALK, OPEN_SOLVE, OPEN_AIM, OPEN_CLICK, OPEN_WAIT, READ, TAKE, CLOSE, CLOSED,
        SH_SPOT, SH_WALK, SH_HAND, SH_SOLVE, SH_AIM, SH_CLICK, SH_WAIT, SH_TOOL, SH_BSOLVE, SH_BAIM, SH_MINE, SH_FETCH, END
    }

    private static final int READ_TICKS = 8, SCREEN_TICKS = 40, MAX_PHASES_PER_TICK = 10, FETCH_TICKS = 220;
    private static final double EXACT_TOLERANCE = 0.04;

    private final List<StopSpec> stops;
    /** What is still needed (item -> count): shrinks as stacks are taken. */
    private final LinkedHashMap<Item, Integer> wanted;
    /** Only capacity allocation uses urgency; the selected slots are clicked in ascending order. */
    Set<String> neededSoon = Set.of();
    private final SourceBook book;
    private final ShulkerLedger ledger;
    private final Predicate<BlockPos> inBuild;
    private final int reserveSlots;
    private final String purpose;

    private int stopIdx;
    private StopSpec cur;
    private Phase2 phase = Phase2.NEXT;
    private boolean again;
    private BlockPos opened;
    private StandHint stand;
    private Click click;
    private Clicks.Pending pending;
    private int ticks, noView, exactWalks, tries;
    private List<RestockMath.Pick> picks = List.of();
    private int pickIdx, nextClickAt, syncId;
    private Map<Item, Integer> inventoryBefore = Map.of();
    private int stopStartTick;
    // the shulker box of the current stop
    private RestockSpots.ShulkerSpot spot;
    private BlockPos shulkerCell;
    private Item shulkerItem;
    private int shulkerBefore, mineTicks, aimFails, fetchTicks, fetchWalks;
    /** Real time of the start call of the shulker box's break (see MiningFlow.tooSoonToFinish). */
    private long shulkerStartNanos;
    private net.minecraft.util.math.Direction side;

    // what the trip did (read by the session)
    final Map<Item, Integer> got = new LinkedHashMap<>();
    final List<String> lines = new ArrayList<>();
    private final List<String> looks = new ArrayList<>();
    /** Set when the trip cannot go on and the build must stop with this message (a shulker box that could not be found, an inventory full of other things...). */
    String problem;
    /** Items the containers had but the inventory had no room for. */
    boolean noRoom;
    private int startTick = -1;

    RestockAction(List<StopSpec> stops, LinkedHashMap<Item, Integer> wanted, SourceBook book, ShulkerLedger ledger, Predicate<BlockPos> inBuild, int reserveSlots, String purpose) {
        super(-3, dummyStep(), BlockPos.ORIGIN, null);
        this.stops = stops;
        this.wanted = wanted;
        this.book = book;
        this.ledger = ledger;
        this.inBuild = inBuild;
        this.reserveSlots = reserveSlots;
        this.purpose = purpose;
    }

    private static PlanStep dummyStep() {
        return new PlanStep(StepType.PLACE, new Pos(0, 0, 0), -1, Phase.STRUCTURE, null, false, false, null, null, 0, 0, 0, null, "restock trip");
    }

    @Override
    String describe() {
        return "Restocking (" + purpose + ")" + (cur == null ? "" : ": " + cur.info().label());
    }

    @Override
    String phaseName() {
        return phase.name();
    }

    /** Did the trip take anything at all? */
    boolean tookSomething() {
        return !got.isEmpty();
    }

    String summary() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<Item, Integer> e : got.entrySet()) b.append(b.length() == 0 ? "" : ", ").append(e.getValue()).append(" x ").append(e.getKey().getName().getString());
        return b.length() == 0 ? "nothing" : b.toString();
    }

    @Override
    Status tick(ExecContext c) {
        rec.ticks++;
        if (startTick < 0) startTick = c.tick;
        ClientPlayerEntity p = c.player();
        Status s;
        int phases = 0;
        do {
            again = false;
            s = run(c, p);
        } while (again && s.kind() == Status.Kind.RUNNING && ++phases < MAX_PHASES_PER_TICK);
        return s;
    }

    private Status next(Phase2 ph) {
        phase = ph;
        ticks = 0;
        return Status.RUNNING;
    }

    private Status advance(Phase2 ph) {
        phase = ph;
        ticks = 0;
        again = true;
        return Status.RUNNING;
    }

    private String label() {
        return cur == null ? "?" : cur.info().label();
    }

    // ================================================================== the phases

    private Status run(ExecContext c, ClientPlayerEntity p) {
        switch (phase) {
            case NEXT -> {
                boolean recovering = stopIdx < stops.size() && stops.get(stopIdx).recover();
                if (stopIdx >= stops.size() || (wanted.isEmpty() && !recovering)) {
                    if (!wanted.isEmpty()) lines.add("still needed after every container: " + describeWanted());
                    return advance(Phase2.END);
                }
                cur = stops.get(stopIdx);
                stopStartTick = c.tick;
                inventoryBefore = InventoryCounter.count(p);
                tries = 0;
                exactWalks = 0;
                noView = 0;
                if (cur.shulker() != null) return advance(Phase2.SH_SPOT);
                opened = cur.pos();
                if (cur.recover()) { // a shulker box an earlier run left standing: walk to it, break it, pick it up
                    shulkerCell = cur.pos();
                    shulkerItem = c.state(cur.pos()).getBlock().asItem();
                    shulkerBefore = InventoryCounter.count(p).getOrDefault(shulkerItem, 0) + 1; // (it is back when the inventory holds one MORE than now)
                }
                return advance(Phase2.STAND);
            }
            case STAND -> {
                if (ContainerKind.of(c.state(cur.pos())) == null) {
                    return skipStop(c.mc.world.getChunkManager().isChunkLoaded(cur.pos().getX() >> 4, cur.pos().getZ() >> 4)
                        ? "there is no container there any more" : "it is farther than the world the game has loaded: walk closer (or raise the render distance), then /sb resume");
                }
                BlockPos partner = ContainerKind.partnerOf(c.mc.world, cur.pos());
                stand = RestockSpots.standFor(c, cur.pos(), partner);
                if (stand == null) return skipStop("there is no spot next to it where the player can stand and open it, or no way there");
                hint = stand;
                return advance(Phase2.WALK);
            }
            case WALK -> {
                if (!c.nearSpot(stand)) return Status.walk(stand, "to the " + label());
                return advance(Phase2.OPEN_SOLVE);
            }
            case OPEN_SOLVE -> {
                if (cur.recover()) return advance(Phase2.SH_TOOL);
                if (c.mc.currentScreen != null) return Status.waiting("Close the open screen.", stand);
                if (!c.nearSpot(stand) && cur.shulker() == null) return next(Phase2.WALK);
                if (!c.still()) return Status.waiting("Stand still.", stand);
                if (p.isSneaking()) { // a sneaking right-click would not open it
                    c.keys.sneak(c.mc, false);
                    return Status.RUNNING;
                }
                click = openClick(c, p);
                if (click == null) {
                    if (exactWalks < 3 && cur.shulker() == null) {
                        double dx = p.getX() - stand.x(), dz = p.getZ() - stand.z();
                        if (dx * dx + dz * dz >= EXACT_TOLERANCE * EXACT_TOLERANCE) {
                            exactWalks++;
                            return Status.walk(stand.withTolerance(EXACT_TOLERANCE), "cannot see the " + label() + " from here: to the exact spot");
                        }
                    }
                    if (++noView > 60) return failOpen("no face of it can be clicked from where the player can stand");
                    return Status.waiting("Cannot see the " + label() + " from here.", stand);
                }
                return advance(Phase2.OPEN_AIM);
            }
            case OPEN_AIM -> {
                if (!c.still() || p.isSneaking()) return next(Phase2.OPEN_SOLVE);
                if (!c.aim.step(p, click.yaw(), click.pitch(), c.settings)) return Status.RUNNING;
                return advance(Phase2.OPEN_CLICK);
            }
            case OPEN_CLICK -> {
                if (!c.mayClick() || !c.still()) {
                    c.aim.hold(p);
                    return c.still() ? Status.RUNNING : next(Phase2.OPEN_SOLVE);
                }
                pending = Clicks.schedule(c, click, null, rec);
                if (pending != null) {
                    c.ownScreen = true;
                    c.expectScreenUntil = c.tick + SCREEN_TICKS + READ_TICKS + 20;
                    return next(Phase2.OPEN_WAIT);
                }
                return Status.RUNNING;
            }
            case OPEN_WAIT -> {
                if (!pending.ran) {
                    if (c.tick - pending.scheduledTick > 3) return failOpen("the click was not made");
                    return Status.RUNNING;
                }
                if (!pending.sent) return failOpen(pending.why);
                if (c.mc.currentScreen instanceof HandledScreen<?>) return next(Phase2.READ);
                if (++ticks > SCREEN_TICKS) return failOpen("no container screen opened (blocked from above, or it cannot be opened)");
                return Status.RUNNING;
            }
            case READ -> {
                if (!(c.mc.currentScreen instanceof HandledScreen<?> screen)) return failOpen("the screen closed too early");
                if (++ticks < READ_TICKS) return Status.RUNNING; // (a reaction time, and the slot data from the server arrives with the open packet)
                return read(c, p, screen);
            }
            case TAKE -> {
                if (!(c.mc.currentScreen instanceof HandledScreen<?> screen) || screen.getScreenHandler().syncId != syncId) return failOpen("the screen was closed in the middle of taking");
                if (!c.still()) return failOpen("the player was moved while the screen was open");
                if (c.tick < nextClickAt) return Status.RUNNING;
                if (pickIdx >= picks.size()) return next(Phase2.CLOSE);
                RestockMath.Pick pick = picks.get(pickIdx++);
                ScreenHandler h = screen.getScreenHandler();
                Slot slot = h.slots.get(pick.slot());
                int before = slot.getStack().getCount();
                c.mc.interactionManager.clickSlot(h.syncId, pick.slot(), 0, SlotActionType.QUICK_MOVE, p);
                int after = slot.getStack().getCount();
                int moved = before - after;
                Item item = Registries.ITEM.get(net.minecraft.util.Identifier.tryParse(pick.item()));
                if (moved > 0) {
                    got.merge(item, moved, Integer::sum);
                    wanted.computeIfPresent(item, (k, v) -> v - moved > 0 ? v - moved : null);
                    rec.extra.add("took " + moved + " x " + item.getName().getString() + " from slot " + pick.slot());
                } else {
                    noRoom = true;
                    rec.extra.add("slot " + pick.slot() + " (" + item.getName().getString() + ") would not move: no room");
                }
                nextClickAt = c.tick + 3 + c.rnd.nextInt(6);
                return Status.RUNNING;
            }
            case CLOSE -> {
                if (c.tick < nextClickAt) return Status.RUNNING; // (the last click was just made)
                if (c.mc.currentScreen != null) p.closeHandledScreen();
                c.expectScreenUntil = c.tick + 8;
                return next(Phase2.CLOSED);
            }
            case CLOSED -> {
                if (c.mc.currentScreen != null) {
                    if (++ticks > 20) return failOpen("the screen did not close");
                    return Status.RUNNING;
                }
                if (ticks < 3) { // (a player does not walk off in the same tick)
                    ticks++;
                    return Status.RUNNING;
                }
                c.ownScreen = false;
                Map<Item, Integer> now = InventoryCounter.count(p);
                int ticksUsed = c.tick - stopStartTick;
                String took = diff(inventoryBefore, now);
                lines.add(label() + ": took " + (took.isEmpty() ? "nothing" : took) + " (" + ticksUsed + " ticks)");
                com.smartbuilder.SmartBuilder.buildLog().info("RESTOCK " + label() + ": took " + (took.isEmpty() ? "nothing" : took) + " | " + ticksUsed + " ticks | still needed: " + describeWanted());
                if (cur.shulker() != null) return advance(Phase2.SH_TOOL);
                stopIdx++;
                return advance(Phase2.NEXT);
            }
            // ------------------------------------------------------------------ a shulker box from the inventory
            case SH_SPOT -> {
                ItemStack stack = cur.shulker();
                shulkerItem = stack.getItem();
                shulkerBefore = InventoryCounter.count(p).getOrDefault(shulkerItem, 0);
                Set<BlockPos> avoid = new HashSet<>();
                if (spot != null) avoid.add(spot.cell());
                spot = RestockSpots.shulkerSpot(c, shulkerItem, inBuild, avoid);
                if (spot == null) return skipStop("no flat, free place outside the build to put it down, within a short walk of the player");
                shulkerCell = spot.cell();
                stand = spot.stand();
                hint = stand;
                return advance(Phase2.SH_WALK);
            }
            case SH_WALK -> {
                if (!c.nearSpot(stand)) return Status.walk(stand, "to a spot to put the " + label() + " down");
                return advance(Phase2.SH_HAND);
            }
            case SH_HAND -> {
                Hands.Result r = c.hands.select(c.mc, st -> ItemStack.areItemsAndComponentsEqual(st, cur.shulker()), c.tick);
                if (r == Hands.Result.BUSY) return Status.waiting("Close the open screen.", stand);
                if (r == Hands.Result.MISSING) return skipStop("the shulker box is not in the inventory any more");
                if (r == Hands.Result.READY) return advance(Phase2.SH_SOLVE);
                return Status.RUNNING;
            }
            case SH_SOLVE -> {
                if (c.mc.currentScreen != null) return Status.waiting("Close the open screen.", stand);
                if (!c.nearSpot(stand)) return next(Phase2.SH_WALK);
                if (!c.still()) return Status.waiting("Stand still.", stand);
                c.view.wanting(shulkerItem, s -> s.getBlock() instanceof ShulkerBoxBlock);
                click = ClickSolver.place(shulkerCell.getX(), shulkerCell.getY(), shulkerCell.getZ(), BlockRules.solid(), c.posture(), c.settings.reach(), p.getYaw(), p.getPitch(),
                    false, c.view, c.view);
                if (click == null) {
                    if (++tries > 3) return skipStop("no click puts it down there");
                    return next(Phase2.SH_SPOT);
                }
                return advance(Phase2.SH_AIM);
            }
            case SH_AIM -> {
                if (!c.still()) return next(Phase2.SH_SOLVE);
                if (!c.aim.step(p, click.yaw(), click.pitch(), c.settings)) return Status.RUNNING;
                return advance(Phase2.SH_CLICK);
            }
            case SH_CLICK -> {
                if (!c.mayClick() || !c.still()) {
                    c.aim.hold(p);
                    return c.still() ? Status.RUNNING : next(Phase2.SH_SOLVE);
                }
                // written down BEFORE the box leaves the inventory: whatever happens next, the file says where it stands
                ledger.placing(com.smartbuilder.restock.SourceBook.dimension(c.mc), shulkerCell.getX(), shulkerCell.getY(), shulkerCell.getZ(), Registries.ITEM.getId(shulkerItem).toString());
                pending = Clicks.schedule(c, click, null, rec);
                if (pending != null) {
                    ticks = 0;
                    return next(Phase2.SH_WAIT);
                }
                return Status.RUNNING;
            }
            case SH_WAIT -> {
                if (!pending.ran) {
                    if (c.tick - pending.scheduledTick > 3) return placeFailed("the click was not made");
                    return Status.RUNNING;
                }
                if (!pending.sent) return placeFailed(pending.why);
                if (c.state(shulkerCell).getBlock() instanceof ShulkerBoxBlock) {
                    if (++ticks < 3) return Status.RUNNING; // (the server's answer)
                    rec.extra.add("put the shulker box down at " + shulkerCell.toShortString());
                    com.smartbuilder.SmartBuilder.buildLog().info("RESTOCK shulker box put down at " + shulkerCell.toShortString() + " (" + shulkerItem.getName().getString() + ")");
                    opened = shulkerCell;
                    exactWalks = 0;
                    noView = 0;
                    return advance(Phase2.OPEN_SOLVE);
                }
                if (++ticks > 20) return placeFailed("the box did not appear");
                return Status.RUNNING;
            }
            case SH_TOOL -> {
                Hands.Result r = c.hands.selectTool(c.mc, c.state(shulkerCell), c.tick);
                if (r == Hands.Result.BUSY) return Status.waiting("Close the open screen.", stand);
                if (r == Hands.Result.READY || r == Hands.Result.MISSING) return advance(Phase2.SH_BSOLVE);
                return Status.RUNNING;
            }
            case SH_BSOLVE -> {
                if (!(c.state(shulkerCell).getBlock() instanceof ShulkerBoxBlock)) return advance(Phase2.SH_FETCH); // (gone already)
                if (!c.still()) return Status.waiting("Stand still.", stand);
                click = ClickSolver.hit(shulkerCell.getX(), shulkerCell.getY(), shulkerCell.getZ(), c.posture(), c.settings.reach(), p.getYaw(), p.getPitch(), c.view);
                if (click == null) {
                    if (stand != null && !c.nearSpot(stand)) return Status.walk(stand, "back to the shulker box");
                    if (++noView > 100) return stopForShulker("cannot see the shulker box at " + shulkerCell.toShortString() + " to pick it up again");
                    return Status.waiting("Cannot see the shulker box.", stand);
                }
                return advance(Phase2.SH_BAIM);
            }
            case SH_BAIM -> {
                if (!c.still()) return next(Phase2.SH_BSOLVE);
                if (!c.aim.step(p, click.yaw(), click.pitch(), c.settings)) {
                    MiningFlow.burnCooldown(c, p);
                    return Status.RUNNING;
                }
                HitResult h = p.raycast(c.settings.reach(), 1.0f, false);
                if (!(h instanceof BlockHitResult b) || h.getType() != HitResult.Type.BLOCK || !b.getBlockPos().equals(shulkerCell)) {
                    if (++aimFails > 20) return stopForShulker("cannot keep the crosshair on the shulker box at " + shulkerCell.toShortString());
                    return next(Phase2.SH_BSOLVE);
                }
                side = b.getSide();
                mineTicks = 0;
                return advance(Phase2.SH_MINE);
            }
            case SH_MINE -> {
                c.aim.hold(p);
                HitResult h = p.raycast(c.settings.reach(), 1.0f, false);
                if (!(h instanceof BlockHitResult b) || h.getType() != HitResult.Type.BLOCK || !b.getBlockPos().equals(shulkerCell)) {
                    MiningHold.release();
                    c.mc.interactionManager.cancelBlockBreaking();
                    if (++aimFails > 20) return stopForShulker("cannot keep the crosshair on the shulker box at " + shulkerCell.toShortString());
                    return next(Phase2.SH_BSOLVE);
                }
                MiningHold.hold();
                if (MiningFlow.tooSoonToFinish(c, shulkerStartNanos, c.state(shulkerCell).calcBlockBreakingDelta(p, c.mc.world, shulkerCell))) {
                    MiningFlow.animateHeldBreak(c, shulkerCell, side);
                    mineTicks++;
                    return Status.RUNNING;
                }
                if (MiningFlow.tooSoonToStart(c)) {
                    mineTicks++; // (after a client stall: the server's own clock must catch up, see MiningFlow)
                    return Status.RUNNING;
                }
                if (!MiningFlow.accessor(c).smartbuilder$breaking() && MiningFlow.cooldownLeft(c) == 0) shulkerStartNanos = System.nanoTime();
                if (c.mc.interactionManager.updateBlockBreakingProgress(shulkerCell, side)) {
                    c.mc.particleManager.addBlockBreakingParticles(shulkerCell, side);
                    p.swingHand(Hand.MAIN_HAND);
                }
                MiningFlow.afterCall(c);
                mineTicks++;
                if (c.state(shulkerCell).isAir()) return advance(Phase2.SH_FETCH);
                if (mineTicks > 400) {
                    MiningHold.release();
                    c.mc.interactionManager.cancelBlockBreaking();
                    return stopForShulker("the shulker box at " + shulkerCell.toShortString() + " would not break");
                }
                return Status.RUNNING;
            }
            case SH_FETCH -> {
                // the box is back when the inventory holds as many of that kind as before it was put down
                int now = InventoryCounter.count(p).getOrDefault(shulkerItem, 0);
                if (now >= shulkerBefore) {
                    ledger.recovered(com.smartbuilder.restock.SourceBook.dimension(c.mc), shulkerCell.getX(), shulkerCell.getY(), shulkerCell.getZ());
                    lines.add(label() + ": put down at " + shulkerCell.toShortString() + ", emptied of what was needed and picked up again");
                    stopIdx++;
                    return advance(Phase2.NEXT);
                }
                if (++fetchTicks > FETCH_TICKS) {
                    return stopForShulker("the shulker box (" + shulkerItem.getName().getString() + ") dropped at " + shulkerCell.toShortString() + " was not picked up and cannot be found");
                }
                ItemEntity e = nearestDrop(c, p);
                if (e != null) {
                    double d = Math.hypot(e.getX() - p.getX(), e.getZ() - p.getZ());
                    if (d > 0.9 && fetchWalks < 4 && e.isOnGround()) {
                        StandHint h = PickupAction.hintFor(c, e);
                        if (h != null) {
                            fetchWalks++;
                            return Status.walk(h, "pick up the shulker box at " + String.format(Locale.ROOT, "%.1f %.1f %.1f", e.getX(), e.getY(), e.getZ()));
                        }
                    }
                }
                return Status.RUNNING;
            }
            case END -> {
                if (c.mc.currentScreen != null && c.ownScreen) p.closeHandledScreen();
                c.ownScreen = false;
                MiningHold.release();
                String s = lines.isEmpty() ? "no container visited" : String.join("; ", lines);
                return Status.done("restock trip (" + purpose + "): " + (got.isEmpty() ? "nothing taken" : summary()) + " | " + s);
            }
        }
        return Status.RUNNING;
    }

    // ================================================================== helpers

    /** The click that opens {@link #opened}: the container itself, or (a double chest) either half, whichever has a clear click. */
    private Click openClick(ExecContext c, ClientPlayerEntity p) {
        BlockPos partner = ContainerKind.partnerOf(c.mc.world, opened);
        Click k = ClickSolver.use(opened.getX(), opened.getY(), opened.getZ(), c.posture(), c.settings.reach(), p.getYaw(), p.getPitch(), null, c.view);
        if (k == null && partner != null) k = ClickSolver.use(partner.getX(), partner.getY(), partner.getZ(), c.posture(), c.settings.reach(), p.getYaw(), p.getPitch(), null, c.view);
        return k;
    }

    /** The screen is open and its slots arrived: record what is inside, and work out which stacks to take. */
    private Status read(ExecContext c, ClientPlayerEntity p, HandledScreen<?> screen) {
        ScreenHandler h = screen.getScreenHandler();
        syncId = h.syncId;
        List<RestockMath.Stack> stacks = new ArrayList<>();
        Map<String, Integer> contents = new LinkedHashMap<>();
        int containerSlots = 0, free = 0;
        Map<String, Integer> partial = new HashMap<>();
        for (int i = 0; i < h.slots.size(); i++) {
            Slot slot = h.slots.get(i);
            ItemStack st = slot.getStack();
            if (slot.inventory instanceof PlayerInventory) {
                if (slot.getIndex() >= 36) continue; // (armor, off hand: not room for blocks)
                if (st.isEmpty()) free++;
                else if (st.getCount() < st.getMaxCount()) partial.merge(id(st.getItem()), st.getMaxCount() - st.getCount(), Integer::sum);
                continue;
            }
            containerSlots++;
            if (st.isEmpty()) continue;
            stacks.add(new RestockMath.Stack(i, id(st.getItem()), st.getCount()));
            contents.merge(id(st.getItem()), st.getCount(), Integer::sum);
        }
        if (containerSlots == 0) return failOpen("the screen showed no container slots");
        book.looked(c.mc, opened, contents);
        LinkedHashMap<String, Integer> want = new LinkedHashMap<>();
        for (Map.Entry<Item, Integer> e : wanted.entrySet()) want.put(id(e.getKey()), e.getValue());
        RestockMath.Picked picked = RestockMath.pick(stacks, want, new RestockMath.Room(free, partial), reserveSlots + (cur.shulker() != null ? 1 : 0), RestockAction::stackSize, neededSoon);
        picks = picked.picks();
        pickIdx = 0;
        if (picked.leftForRoom()) noRoom = true;
        nextClickAt = c.tick + 2 + c.rnd.nextInt(4);
        looks.add(label() + ": " + contents.size() + " kind(s) of item inside, " + picks.size() + " stack(s) to take" + (picked.leftForRoom() ? " (the rest does not fit)" : ""));
        com.smartbuilder.SmartBuilder.buildLog().info("RESTOCK opened the " + label() + ": " + contents + " | taking " + picks.size() + " stack(s)" + (picked.leftForRoom() ? ", some do not fit" : ""));
        return picks.isEmpty() ? next(Phase2.CLOSE) : next(Phase2.TAKE);
    }

    private static String id(Item item) {
        return Registries.ITEM.getId(item).toString();
    }

    static int stackSize(String itemId) {
        Item item = Registries.ITEM.get(net.minecraft.util.Identifier.tryParse(itemId));
        return Math.max(1, item.getDefaultStack().getMaxCount());
    }

    private String describeWanted() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<Item, Integer> e : wanted.entrySet()) b.append(b.length() == 0 ? "" : ", ").append(e.getValue()).append(" x ").append(e.getKey().getName().getString());
        return b.length() == 0 ? "nothing" : b.toString();
    }

    private static String diff(Map<Item, Integer> before, Map<Item, Integer> after) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<Item, Integer> e : after.entrySet()) {
            int d = e.getValue() - before.getOrDefault(e.getKey(), 0);
            if (d > 0) b.append(b.length() == 0 ? "" : ", ").append(d).append(" x ").append(e.getKey().getName().getString());
        }
        return b.toString();
    }

    private ItemEntity nearestDrop(ExecContext c, ClientPlayerEntity p) {
        ItemEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (ItemEntity e : c.mc.world.getEntitiesByClass(ItemEntity.class, p.getBoundingBox().expand(8, 4, 8), x -> x.isAlive() && x.getStack().isOf(shulkerItem))) {
            double d = e.squaredDistanceTo(p);
            if (d < bestD) {
                bestD = d;
                best = e;
            }
        }
        return best;
    }

    /** This container cannot be used now: say why, close the screen, go on to the next one (a shulker box that is already down is broken and picked up first). */
    private Status skipStop(String why) {
        lines.add(label() + ": skipped - " + why);
        com.smartbuilder.SmartBuilder.buildLog().warn("RESTOCK skipped " + label() + ": " + why);
        stopIdx++;
        return advance(Phase2.NEXT);
    }

    /** Something went wrong while the container was being opened or read. */
    private Status failOpen(String why) {
        MinecraftClientHolder.closeScreenIfOpen();
        lines.add(label() + ": could not be used - " + why);
        com.smartbuilder.SmartBuilder.buildLog().warn("RESTOCK " + label() + ": " + why);
        if (cur.shulker() != null && shulkerCell != null && opened != null && opened.equals(shulkerCell)) {
            // it stands in the world: it must still be picked up
            return advance(Phase2.SH_TOOL);
        }
        stopIdx++;
        return advance(Phase2.NEXT);
    }

    /** The click that was to put the shulker box down did not: it never left the inventory (the ledger entry is crossed out). */
    private Status placeFailed(String why) {
        ledger.recovered(com.smartbuilder.restock.SourceBook.dimension(MinecraftClientHolder.mc()), shulkerCell.getX(), shulkerCell.getY(), shulkerCell.getZ());
        if (++tries > 3) return skipStop("could not put it down (" + why + ")");
        return next(Phase2.SH_SPOT);
    }

    /** The shulker box cannot be picked up again: the trip ends and the build stops with the exact place. NEVER silent. */
    private Status stopForShulker(String message) {
        problem = message + ". It was written to the ledger (smartbuilder/sources/*-shulkers.json); /sb source list shows it.";
        return Status.fail("RESTOCK_STOP", problem);
    }

    @Override
    void cancel(ExecContext c) {
        MiningHold.release();
        if (c.mc.currentScreen != null && c.ownScreen && c.mc.player != null) c.mc.player.closeHandledScreen();
        c.expectScreenUntil = c.tick + 5;
        c.ownScreen = false;
        if (phase == Phase2.SH_MINE || phase == Phase2.SH_BAIM) {
            if (c.mc.interactionManager != null) c.mc.interactionManager.cancelBlockBreaking();
            phase = Phase2.SH_BSOLVE;
        } else if (phase.ordinal() >= Phase2.OPEN_SOLVE.ordinal() && phase.ordinal() <= Phase2.CLOSED.ordinal() && cur != null && cur.shulker() == null) {
            phase = Phase2.STAND;
        }
    }

    /** Small helper: the current game client (the failure paths have no ExecContext at hand). */
    private static final class MinecraftClientHolder {
        static net.minecraft.client.MinecraftClient mc() {
            return net.minecraft.client.MinecraftClient.getInstance();
        }

        static void closeScreenIfOpen() {
            net.minecraft.client.MinecraftClient m = mc();
            if (m.currentScreen instanceof HandledScreen<?> && m.player != null) m.player.closeHandledScreen();
        }
    }
}
