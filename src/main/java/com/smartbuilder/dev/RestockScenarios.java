package com.smartbuilder.dev;

import com.smartbuilder.SmartBuilder;
import com.smartbuilder.execute.BuildSession;
import com.smartbuilder.materials.BlockMaterials;
import com.smartbuilder.materials.MaterialMapper;
import com.smartbuilder.config.SbConfig;
import com.smartbuilder.restock.ShulkerLedger;
import com.smartbuilder.restock.SourceBook;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.ChestType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * DEV ONLY (never in the released jar). Stage 7, the restocking scenarios: the player starts with only tools (and whatever the case says) and every block of the
 * build lies in containers - a marked chest 10 blocks away, a marked double chest 45 blocks away, a barrel that is only "nearby", shulker boxes in the inventory,
 * a mix, an ender chest, a shulker box an earlier run left standing (the ledger) - or nowhere the builder may take it from (the schematic's own chest, a trapped
 * chest nobody marked), or the inventory has no room. Each case says what must happen; {@link #check} judges it with the same strictness as every other
 * scenario (exact states, no scaffold left, nobody corrected by the server).
 *
 * <p>A scenario's setup puts the materials into the containers instead of the inventory ({@link #placeContainers}, or {@link #commandsFor} on the Grim server),
 * {@link #beforeStart} marks what is to be marked and sets the module's settings, {@link #check} reads what came of it.
 */
final class RestockScenarios {
    private RestockScenarios() {
    }

    private static final int Y0 = -60;

    /** One container: kind, where (dx, dz from the scenario origin), marked by the owner (/sb source add) or only found as a nearby container. */
    record Box(String kind, int dx, int dz, boolean mark) {
    }

    /**
     * @param nearby          the module's use-nearby-containers is on
     * @param boxes           the containers in the world (their contents: the materials, shared out between the boxes that are not "own-chest")
     * @param shulkers        shulker boxes in the inventory (they share the materials with the boxes)
     * @param junk            stacks of things the build does not need that fill the inventory
     * @param expect          "build" (built exact), "missing" (stops: nothing the builder may take from holds it), "full" (stops: no room, then goes on once there is)
     * @param tightReserve    the free slots the case leaves are few: several trips are needed
     */
    record Case(boolean nearby, List<Box> boxes, int shulkers, int junk, String expect) {
    }

    static final Map<String, Case> CASES = new LinkedHashMap<>();
    private static final Map<String, String> TITLES = new LinkedHashMap<>();

    static {
        add("restock-chest10", "a marked chest 10 blocks east of the build", new Case(false, List.of(new Box("chest", 17, 3, true)), 0, 0, "build"));
        add("restock-double40", "a marked double chest 40 blocks east of the build", new Case(false, List.of(new Box("double", 47, 3, true)), 0, 0, "build"));
        add("restock-barrel", "a barrel nobody marked (use-nearby-containers)", new Case(true, List.of(new Box("barrel", 3, 9, false)), 0, 0, "build"));
        add("restock-shulkers", "two shulker boxes in the inventory", new Case(false, List.of(), 2, 0, "build"));
        add("restock-mixed", "a marked chest, a nearby barrel and a shulker box in the inventory", new Case(true, List.of(new Box("chest", 14, 3, true), new Box("barrel", 3, 9, false)), 1, 0, "build"));
        add("restock-ender", "an ender chest that is already placed (use-nearby-containers)", new Case(true, List.of(new Box("ender", 6, 8, false)), 0, 0, "build"));
        add("restock-trapped-marked", "a trapped chest the owner marked", new Case(true, List.of(new Box("trapped", 14, 3, true)), 0, 0, "build"));
        add("restock-trapped-unmarked", "a trapped chest nobody marked is NOT used", new Case(true, List.of(new Box("trapped", 14, 3, false)), 0, 0, "missing"));
        add("restock-ownchest", "the schematic's own chest is NOT raided", new Case(true, List.of(new Box("own-chest", 8, 0, false)), 0, 0, "missing"));
        add("restock-full", "an inventory full of other things stops the build and says so", new Case(false, List.of(new Box("chest", 14, 3, true)), 0, 34, "full"));
        add("restock-tight", "an inventory with room for one stack at a time: several trips", new Case(false, List.of(new Box("chest", 14, 3, true)), 0, 30, "build"));
        add("restock-ledger", "a shulker box an earlier run left standing is picked up first", new Case(false, List.of(new Box("shulker-world", 10, 6, false)), 0, 0, "build"));
    }

    private static void add(String special, String title, Case c) {
        CASES.put(special, c);
        TITLES.put(special, title);
    }

    static boolean is(String special) {
        return CASES.containsKey(special) || "restock-farm".equals(special);
    }

    static Case caseOf(String special) {
        if ("restock-farm".equals(special)) {
            return new Case(false, List.of(new Box("chest", 40, 3, true), new Box("chest", 40, 6, true)), 1, 0, "build");
        }
        return CASES.get(special);
    }

    static String title(String special) {
        return "restock-farm".equals(special) ? "owner's farm from two marked chests and a shulker box (only tools to start with)" : TITLES.get(special);
    }

    // ================================================================== the scenarios

    /** A small build of three kinds of block (27 of them) with a row of stairs at head height: it needs scaffold too. */
    static Map<BlockPos, BlockState> smallBuild(boolean withChest) {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        for (int x = 0; x <= 5; x++) for (int y = 0; y <= 2; y++) m.put(new BlockPos(x, y, 0), Blocks.STONE_BRICKS.getDefaultState());
        for (int x = 0; x <= 5; x++) m.put(new BlockPos(x, 3, 0), Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH).with(Properties.BLOCK_HALF, BlockHalf.BOTTOM));
        for (int y = 0; y <= 2; y++) m.put(new BlockPos(6, y, 0), Blocks.COBBLESTONE.getDefaultState());
        if (withChest) m.put(new BlockPos(8, 0, 0), Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH));
        return m;
    }

    static List<BuildSelfTest.Scenario> scenarios() {
        List<BuildSelfTest.Scenario> out = new ArrayList<>();
        int i = 0;
        for (String special : CASES.keySet()) {
            boolean own = "restock-ownchest".equals(special);
            Map<BlockPos, BlockState> pre = Map.of();
            if (own) pre = Map.of(new BlockPos(8, 0, 0), Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH)); // the chest the build places is there already
            out.add(new BuildSelfTest.Scenario("restock: " + title(special), new BlockPos(100, Y0, 2000 + 90 * i++), smallBuild(own), pre, null, 20 * 420, special));
        }
        return out;
    }

    // ================================================================== the setup (the integrated server)

    /** Where a box stands: feet level of the flat world, dx / dz from the scenario's origin. */
    private static BlockPos at(BuildSelfTest.Scenario sc, Box b) {
        return new BlockPos(sc.origin().getX() + b.dx(), Y0, sc.origin().getZ() + b.dz());
    }

    /** All the items the build needs (the scaffold included), the way the harness always counts them, in a stable order. */
    static Map<Item, Integer> sorted(Map<Item, Integer> need) {
        TreeMap<String, Item> byId = new TreeMap<>();
        for (Item it : need.keySet()) byId.put(Registries.ITEM.getId(it).toString(), it);
        Map<Item, Integer> out = new LinkedHashMap<>();
        for (Item it : byId.values()) out.put(it, need.get(it));
        return out;
    }

    private static List<ItemStack> stacksOf(Map<Item, Integer> items) {
        List<ItemStack> out = new ArrayList<>();
        for (Map.Entry<Item, Integer> e : items.entrySet()) {
            int left = e.getValue();
            int max = Math.max(1, e.getKey().getDefaultStack().getMaxCount());
            while (left > 0) {
                int n = Math.min(left, max);
                out.add(new ItemStack(e.getKey(), n));
                left -= n;
            }
        }
        return out;
    }

    /** Which share of the materials each holder (box or shulker) gets: item i goes to holder i % n. */
    private static List<Map<Item, Integer>> share(Map<Item, Integer> need, int holders) {
        List<Map<Item, Integer>> out = new ArrayList<>();
        if (holders == 0) return out;
        for (int i = 0; i < holders; i++) out.add(new LinkedHashMap<>());
        int i = 0;
        for (Map.Entry<Item, Integer> e : sorted(need).entrySet()) out.get(i++ % Math.max(1, holders)).put(e.getKey(), e.getValue());
        return out;
    }

    private static void fill(Inventory inv, List<ItemStack> stacks, int from) {
        int slot = from;
        for (ItemStack s : stacks) {
            if (slot >= inv.size()) break;
            inv.setStack(slot++, s);
        }
    }

    private static final Item[] JUNK = {Items.DANDELION, Items.POPPY, Items.BLUE_ORCHID, Items.ALLIUM, Items.AZURE_BLUET, Items.RED_TULIP, Items.ORANGE_TULIP, Items.WHITE_TULIP,
        Items.PINK_TULIP, Items.OXEYE_DAISY, Items.CORNFLOWER, Items.LILY_OF_THE_VALLEY, Items.LILAC, Items.ROSE_BUSH, Items.PEONY, Items.OAK_SAPLING, Items.SPRUCE_SAPLING,
        Items.BIRCH_SAPLING, Items.JUNGLE_SAPLING, Items.ACACIA_SAPLING, Items.DARK_OAK_SAPLING, Items.WHEAT_SEEDS, Items.BEETROOT_SEEDS, Items.MELON_SEEDS, Items.PUMPKIN_SEEDS,
        Items.STICK, Items.STRING, Items.FEATHER, Items.FLINT, Items.BONE, Items.COAL, Items.CHARCOAL, Items.CLAY_BALL, Items.SUGAR};

    private static boolean isJunk(Item item) {
        for (Item j : JUNK) if (j == item) return true;
        return false;
    }

    /**
     * Puts the materials where the case says (the containers in the world, the shulker boxes in the inventory) and the player's tools and junk into the inventory.
     * The caller has cleared the area and given nothing yet.
     */
    static void placeContainers(MinecraftServer server, ServerWorld w, ServerPlayerEntity sp, BuildSelfTest.Scenario sc, Case cs, Map<Item, Integer> need, List<ItemStack> tools) {
        sp.getInventory().clear();
        // what is shared out: everything the build needs, except into the schematic's own chest (which holds ALL of it, to be left alone)
        int holders = 0;
        for (Box b : cs.boxes()) if (!b.kind().equals("own-chest")) holders++;
        holders += cs.shulkers();
        List<Map<Item, Integer>> shares = share(need, holders);
        int next = 0;
        for (Box b : cs.boxes()) {
            BlockPos pos = at(sc, b);
            Map<Item, Integer> mine = b.kind().equals("own-chest") ? sorted(need) : shares.get(next++);
            w.setBlockState(pos, Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE | Block.SKIP_DROPS);
            switch (b.kind()) {
                case "chest", "own-chest" -> {
                    BlockPos p = b.kind().equals("own-chest") ? sc.origin().add(8, 0, 0) : pos;
                    w.setBlockState(p, Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH), Block.NOTIFY_ALL);
                    if (w.getBlockEntity(p) instanceof Inventory inv) fill(inv, stacksOf(mine), 0);
                }
                case "trapped" -> {
                    w.setBlockState(pos, Blocks.TRAPPED_CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH), Block.NOTIFY_ALL);
                    if (w.getBlockEntity(pos) instanceof Inventory inv) fill(inv, stacksOf(mine), 0);
                }
                case "barrel" -> {
                    w.setBlockState(pos, Blocks.BARREL.getDefaultState().with(Properties.FACING, Direction.UP), Block.NOTIFY_ALL);
                    if (w.getBlockEntity(pos) instanceof Inventory inv) fill(inv, stacksOf(mine), 0);
                }
                case "double" -> {
                    BlockState chest = Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH);
                    // facing north: a LEFT half has its partner to the east (ChestBlock.getFacing)
                    w.setBlockState(pos, chest.with(Properties.CHEST_TYPE, ChestType.LEFT), Block.NOTIFY_ALL);
                    w.setBlockState(pos.east(), chest.with(Properties.CHEST_TYPE, ChestType.RIGHT), Block.NOTIFY_ALL);
                    List<ItemStack> stacks = stacksOf(mine);
                    if (w.getBlockEntity(pos) instanceof Inventory a) fill(a, stacks, 0);
                    if (stacks.size() > 27 && w.getBlockEntity(pos.east()) instanceof Inventory c) fill(c, stacks.subList(27, stacks.size()), 0);
                }
                case "ender" -> {
                    w.setBlockState(pos, Blocks.ENDER_CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH), Block.NOTIFY_ALL);
                    int slot = 0;
                    for (ItemStack s : stacksOf(mine)) sp.getEnderChestInventory().setStack(slot++, s);
                }
                case "shulker-world" -> {
                    // a shulker box an earlier run put down and never picked up: it stands there with the materials in it, and the ledger knows
                    w.setBlockState(pos, Blocks.BLUE_SHULKER_BOX.getDefaultState(), Block.NOTIFY_ALL);
                    if (w.getBlockEntity(pos) instanceof Inventory inv) fill(inv, stacksOf(sorted(need)), 0);
                }
                default -> throw new IllegalStateException(b.kind());
            }
        }
        for (int i = 0; i < cs.shulkers(); i++) {
            ItemStack box = new ItemStack(i % 2 == 0 ? Items.RED_SHULKER_BOX : Items.GREEN_SHULKER_BOX);
            box.set(DataComponentTypes.CONTAINER, ContainerComponent.fromStacks(stacksOf(shares.get(next++))));
            sp.getInventory().insertStack(box);
        }
        for (ItemStack tool : tools) sp.getInventory().insertStack(tool);
        for (int i = 0; i < cs.junk(); i++) sp.getInventory().insertStack(new ItemStack(JUNK[i % JUNK.length]));
    }

    // ================================================================== the setup (commands, for the Grim server)

    private static String itemNbt(Item item, int count, int slot) {
        return "{Slot:" + slot + "b,id:\"" + Registries.ITEM.getId(item) + "\",count:" + count + "}";
    }

    private static String itemsNbt(List<ItemStack> stacks, int from, int to) {
        StringBuilder b = new StringBuilder("[");
        for (int i = from; i < Math.min(to, stacks.size()); i++) {
            if (b.length() > 1) b.append(',');
            b.append(itemNbt(stacks.get(i).getItem(), stacks.get(i).getCount(), i - from));
        }
        return b.append(']').toString();
    }

    /** The commands that do what {@link #placeContainers} does (the test player is an operator on the Grim test server). */
    static void commandsFor(List<String> cmds, BuildSelfTest.Scenario sc, Case cs, Map<Item, Integer> need, List<String> toolCommands) {
        int holders = 0;
        for (Box b : cs.boxes()) if (!b.kind().equals("own-chest")) holders++;
        holders += cs.shulkers();
        List<Map<Item, Integer>> shares = share(need, holders);
        int next = 0;
        for (Box b : cs.boxes()) {
            BlockPos pos = at(sc, b);
            Map<Item, Integer> mine = b.kind().equals("own-chest") ? sorted(need) : shares.get(next++);
            List<ItemStack> stacks = stacksOf(mine);
            cmds.add("fill " + pos.getX() + " " + Y0 + " " + pos.getZ() + " " + (pos.getX() + 1) + " " + (Y0 + 1) + " " + pos.getZ() + " minecraft:air");
            switch (b.kind()) {
                case "chest", "own-chest" -> {
                    BlockPos p = b.kind().equals("own-chest") ? sc.origin().add(8, 0, 0) : pos;
                    cmds.add("setblock " + p.getX() + " " + p.getY() + " " + p.getZ() + " minecraft:chest[facing=south]{Items:" + itemsNbt(stacks, 0, 27) + "} replace");
                }
                case "trapped" -> cmds.add("setblock " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " minecraft:trapped_chest[facing=south]{Items:" + itemsNbt(stacks, 0, 27) + "} replace");
                case "barrel" -> cmds.add("setblock " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " minecraft:barrel[facing=up]{Items:" + itemsNbt(stacks, 0, 27) + "} replace");
                case "double" -> {
                    cmds.add("setblock " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " minecraft:chest[facing=north,type=left]{Items:" + itemsNbt(stacks, 0, 27) + "} replace");
                    cmds.add("setblock " + (pos.getX() + 1) + " " + pos.getY() + " " + pos.getZ() + " minecraft:chest[facing=north,type=right]{Items:" + itemsNbt(stacks, 27, 54) + "} replace");
                }
                case "ender" -> {
                    cmds.add("setblock " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " minecraft:ender_chest[facing=south] replace");
                    for (int i = 0; i < stacks.size() && i < 27; i++) {
                        cmds.add("item replace entity @s enderchest." + i + " with " + Registries.ITEM.getId(stacks.get(i).getItem()) + " " + stacks.get(i).getCount());
                    }
                }
                case "shulker-world" -> cmds.add("setblock " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " minecraft:blue_shulker_box{Items:" + itemsNbt(stackOf(sorted(need)), 0, 27) + "} replace");
                default -> throw new IllegalStateException(b.kind());
            }
        }
        for (int i = 0; i < cs.shulkers(); i++) {
            List<ItemStack> stacks = stacksOf(shares.get(next++));
            StringBuilder c = new StringBuilder("give @s minecraft:" + (i % 2 == 0 ? "red" : "green") + "_shulker_box[container=[");
            for (int k = 0; k < stacks.size() && k < 27; k++) {
                if (k > 0) c.append(',');
                c.append("{slot:").append(k).append(",item:{id:\"").append(Registries.ITEM.getId(stacks.get(k).getItem())).append("\",count:").append(stacks.get(k).getCount()).append("}}");
            }
            cmds.add(c.append("]]").toString());
        }
        cmds.addAll(toolCommands);
        for (int i = 0; i < cs.junk(); i++) cmds.add("give @s " + Registries.ITEM.getId(JUNK[i % JUNK.length]));
    }

    private static List<ItemStack> stackOf(Map<Item, Integer> items) {
        return stacksOf(items);
    }

    // ================================================================== before the build starts

    static void beforeStart(MinecraftClient mc, BuildSelfTest.Scenario sc, Case cs, Map<BlockPos, BlockState> targets) {
        SbConfig cfg = SbConfig.get();
        cfg.setValue("use-nearby-containers", cs.nearby());
        cfg.setValue("nearby-container-radius", 16);
        cfg.setValue("use-shulkers-in-inventory", true);
        cfg.setValue("restock-reserve-slots", 1);
        // the far containers are only loaded when the view distance reaches them (the quiet runs leave 2 chunks in the options): at least 8 chunks
        if (mc.options.getViewDistance().getValue() < 8) mc.options.getViewDistance().setValue(8);
        SourceBook book = SourceBook.get(mc);
        book.clear();
        ShulkerLedger.get(mc).clear();
        Set<BlockPos> cells = new HashSet<>(targets.keySet());
        for (Box b : cs.boxes()) {
            if (!b.mark()) continue;
            // marked from far away (the player is 60+ blocks off): the owner marks while looking at it, the harness writes the mark directly
            SourceBook.AddResult r = book.addUnchecked(com.smartbuilder.restock.SourceBook.dimension(mc), at(sc, b), kindIdOf(b), cells);
            SmartBuilder.LOG.info("SELFTEST restock: marked the {} at {}: {}", b.kind(), at(sc, b).toShortString(), r);
        }
        if ("restock-ledger".equals(sc.special())) {
            for (Box b : cs.boxes()) {
                BlockPos p = at(sc, b);
                ShulkerLedger.get(mc).placing(com.smartbuilder.restock.SourceBook.dimension(mc), p.getX(), p.getY(), p.getZ(), "minecraft:blue_shulker_box");
            }
        }
    }

    /** Every other scenario starts with no marked container and no shulker box in the ledger (the files live in the test world and outlive a run that was closed early). */
    static void clearSources(MinecraftClient mc) {
        SourceBook.get(mc).clear();
        ShulkerLedger.get(mc).clear();
    }

    private static String kindIdOf(Box b) {
        return switch (b.kind()) {
            case "double", "chest", "own-chest" -> "chest";
            case "trapped" -> "trapped_chest";
            case "ender" -> "ender_chest";
            case "shulker-world" -> "shulker_box";
            default -> b.kind();
        };
    }

    /** Settings that are not the defaults of the other scenarios are put back. */
    static void after(BuildSelfTest.Scenario sc) {
        SbConfig.get().setValue("use-nearby-containers", false);
    }

    // ================================================================== during and after

    /** The case "full": the harness makes room by removing the junk (what a player does when the build says his inventory is full). Nothing is thrown by the builder. */
    static void freeRoom(MinecraftClient mc, String scenario, String why) {
        SmartBuilder.LOG.info("SELFTEST {}: the build stopped because the inventory is full ('{}'): removing the junk and resuming", scenario, why);
        MinecraftServer server = mc.getServer();
        if (server != null) {
            server.execute(() -> {
                ServerPlayerEntity sp = server.getPlayerManager().getPlayerList().get(0);
                for (int i = 0; i < sp.getInventory().size(); i++) if (isJunk(sp.getInventory().getStack(i).getItem())) sp.getInventory().setStack(i, ItemStack.EMPTY);
            });
        } else {
            for (Item j : JUNK) dispatchChat(mc, "clear @s " + Registries.ITEM.getId(j));
        }
    }

    private static void dispatchChat(MinecraftClient mc, String command) {
        if (mc.getNetworkHandler() != null) mc.getNetworkHandler().sendChatCommand(command);
    }

    static boolean expects(String special, String what) {
        Case cs = caseOf(special);
        return cs != null && what.equals(cs.expect());
    }

    private static int count(MinecraftClient mc, Item item) {
        int n = 0;
        for (int i = 0; i < mc.player.getInventory().size(); i++) {
            ItemStack st = mc.player.getInventory().getStack(i);
            if (st.isOf(item)) n += st.getCount();
        }
        return n;
    }

    private static int shulkersCarried(MinecraftClient mc) {
        int n = 0;
        for (int i = 0; i < mc.player.getInventory().size(); i++) {
            ItemStack st = mc.player.getInventory().getStack(i);
            if (st.getItem() instanceof net.minecraft.item.BlockItem bi && bi.getBlock() instanceof ShulkerBoxBlock) n += st.getCount();
        }
        return n;
    }

    private static int shulkerBlocksNear(MinecraftClient mc, BuildSelfTest.Scenario sc) {
        int n = 0;
        BlockPos o = sc.origin();
        for (BlockPos p : BlockPos.iterate(o.getX() - 30, Y0 - 2, o.getZ() - 30, o.getX() + 60, Y0 + 6, o.getZ() + 30)) {
            if (mc.world.getBlockState(p).getBlock() instanceof ShulkerBoxBlock) n++;
        }
        return n;
    }

    /** What the integrated server's own container at {@code pos} holds, per item (null when there is no integrated server: the Grim test server). */
    private static Map<Item, Integer> serverContents(MinecraftClient mc, BlockPos pos) {
        MinecraftServer server = mc.getServer();
        if (server == null) return null;
        try {
            return server.submit(() -> {
                Map<Item, Integer> m = new LinkedHashMap<>();
                if (server.getOverworld().getBlockEntity(pos) instanceof Inventory inv) {
                    for (int i = 0; i < inv.size(); i++) if (!inv.getStack(i).isEmpty()) m.merge(inv.getStack(i).getItem(), inv.getStack(i).getCount(), Integer::sum);
                }
                return m;
            }).get();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * The checks that belong to the case. For "build" the general checks (exact states, no scaffold, no correction...) are made by the caller; these are the
     * restocking ones. For "missing" the caller skips its own: the build must NOT have finished.
     */
    static void check(BuildSelfTest t, MinecraftClient mc, BuildSelfTest.Scenario sc, BuildSession s, Map<BlockPos, BlockState> targets, boolean freed) {
        Case cs = caseOf(sc.special());
        String name = sc.name();
        int trips = BuildSelfTest.countLog("RESTOCK TRIP done");
        switch (cs.expect()) {
            case "missing" -> {
                t.check(name + ": the build did not start (the materials are somewhere the builder may not take them from)", s != null && s.mode() == BuildSession.Mode.FAILED
                    && s.reason().toLowerCase(Locale.ROOT).contains("missing"), s == null ? "no session" : s.mode() + " " + s.reason());
                t.check(name + ": no restock trip was made", trips == 0, trips + " trip(s)");
                int placed = s == null ? -1 : (int) s.stats()[1];
                t.check(name + ": nothing was placed", placed == 0, placed + " placed");
                Box b = cs.boxes().get(0);
                BlockPos where = b.kind().equals("own-chest") ? sc.origin().add(8, 0, 0) : at(sc, b);
                Map<Item, Integer> inside = serverContents(mc, where);
                Map<Item, Integer> need = needOf(targets, sc);
                if (inside != null) {
                    int total = 0, wanted = 0;
                    for (Map.Entry<Item, Integer> e : need.entrySet()) {
                        total += inside.getOrDefault(e.getKey(), 0);
                        wanted += e.getValue();
                    }
                    t.check(name + ": the container still holds every item (nothing was taken)", total == wanted, total + " of " + wanted + " items still inside");
                }
                int carried = 0;
                for (Item it : need.keySet()) if (it != Items.DIRT) carried += count(mc, it);
                t.check(name + ": the inventory holds none of the build's blocks", carried == 0, carried + " items of the build in the inventory");
            }
            case "full" -> {
                t.check(name + ": the build stopped and said the inventory is full", freed, freed ? "yes" : "it never stopped for that");
                t.check(name + ": after room was made it went on and took the materials", trips >= 1, trips + " trip(s) in all");
            }
            default -> {
                int minTrips = "restock-tight".equals(sc.special()) ? 2 : 1;
                t.check(name + ": the build fetched its materials from the containers (" + minTrips + "+ trip)", trips >= minTrips, trips + " restock trip(s) in the build log");
                int usedShulkers = 0;
                for (Box b : cs.boxes()) if (b.kind().equals("shulker-world")) usedShulkers++;
                int expectedBoxes = cs.shulkers() + usedShulkers;
                t.check(name + ": no shulker box was lost (the inventory holds as many as it should, none stands in the world, the ledger is empty)",
                    shulkersCarried(mc) == expectedBoxes && shulkerBlocksNear(mc, sc) == 0 && ShulkerLedger.get(mc).all().isEmpty(),
                    shulkersCarried(mc) + " carried (expected " + expectedBoxes + "), " + shulkerBlocksNear(mc, sc) + " in the world, " + ShulkerLedger.get(mc).all().size() + " in the ledger");
                if (cs.shulkers() > 0 || usedShulkers > 0) {
                    int placedBoxes = BuildSelfTest.countLog("RESTOCK shulker box put down");
                    t.check(name + ": the shulker boxes were put down, opened, emptied and picked up again", placedBoxes >= cs.shulkers() + (usedShulkers > 0 ? 1 : 0), placedBoxes + " put down");
                }
                // the schematic's own cells were never touched as sources (a trapped chest nobody marked, the own chest) - only the marked ones were opened
                t.check(name + ": every container looked into was one the builder may use", BuildSelfTest.countLog("RESTOCK skipped") == 0 || cs.boxes().isEmpty(),
                    BuildSelfTest.countLog("RESTOCK skipped") + " stop(s) skipped");
            }
        }
    }

    /** The items the harness gave out for this scenario (from the targets, the scaffold included), as setupOnServer counts them. */
    static Map<Item, Integer> needOf(Map<BlockPos, BlockState> targets, BuildSelfTest.Scenario sc) {
        Map<Item, Integer> need = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, BlockState> e : targets.entrySet()) {
            BlockState pre = sc.prePlaced().get(e.getKey().subtract(sc.origin()));
            if (pre != null && pre.isOf(e.getValue().getBlock())) continue;
            for (BlockMaterials.ItemNeed n : MaterialMapper.forState(e.getValue()).items()) need.merge(n.item(), n.count(), Integer::sum);
        }
        need.merge(Items.DIRT, 64, Integer::sum);
        return need;
    }
}
