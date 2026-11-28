package com.smartbuilder.dev;

import com.smartbuilder.SmartBuilder;
import com.smartbuilder.materials.MaterialStock;
import com.smartbuilder.config.SbConfig;
import com.smartbuilder.ui.core.CollectList;
import com.smartbuilder.ui.core.MaterialRow;
import com.smartbuilder.ui.model.UiEvents;
import com.smartbuilder.ui.model.UiModel;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * DEV ONLY. The shulker box bug of 2026-10-03, proven in the real game with the real Litematica placement of the self-test world: the owner carried the materials in
 * a shulker box and every screen called them missing.
 *
 * <ol>
 * <li>The inventory holds NOTHING but a shulker box with every material of the placement: the model's rows (Dashboard, Materials tab, HUDs), the shared count and the
 * report {@code /sb materials} prints must all show 0 missing, and the collect list has nothing to collect.</li>
 * <li>The box is taken away: everything is missing; the collect list pins every item.</li>
 * <li>The box comes back: the pinned list follows the live count, ticks every item off, says so (a toast) and hides itself.</li>
 * </ol>
 */
final class ShulkerUiSelfTest {
    interface Sink {
        void check(String name, boolean ok, String detail);
    }

    private int step, until;
    private Map<Item, Integer> needed = Map.of();
    private int kinds;

    private static ServerPlayerEntity sp(MinecraftServer server) {
        return server.getPlayerManager().getPlayerList().get(0);
    }

    private ItemStack box() {
        List<ItemStack> stacks = new ArrayList<>();
        for (Map.Entry<Item, Integer> e : needed.entrySet()) {
            int left = e.getValue();
            int max = Math.max(1, e.getKey().getDefaultStack().getMaxCount());
            while (left > 0) {
                int n = Math.min(left, max);
                stacks.add(new ItemStack(e.getKey(), n));
                left -= n;
            }
        }
        ItemStack box = new ItemStack(Items.PURPLE_SHULKER_BOX);
        box.set(DataComponentTypes.CONTAINER, ContainerComponent.fromStacks(stacks));
        return box;
    }

    /** One tick; true when the checks are done. */
    boolean tick(MinecraftClient mc, int phaseTicks, Sink sink) {
        MinecraftServer server = mc.getServer();
        UiModel model = UiModel.get();
        model.touch();
        if (phaseTicks < until) return false;
        switch (step) {
            case 0 -> {
                // the model needs a few ticks of a touched screen to read the placement and the world (it is lazy on purpose)
                until = phaseTicks + 50;
                step = 10;
            }
            case 10 -> {
                // "needed" is what the REST of the build still has to place - the model's own rows (blocks already standing in the world need no item), not the report of
                // the whole schematic
                Map<Item, Integer> fromRows = new java.util.LinkedHashMap<>();
                for (MaterialRow r : model.materials()) fromRows.put((Item) r.icon(), r.needed());
                needed = fromRows;
                if (needed.isEmpty()) {
                    sink.check("shulker count: the model read the placement (it has rows)", false, "no rows after 50 ticks");
                    return true;
                }
                kinds = needed.size();
                // survival-style inventory: nothing loose at all, one shulker box that holds everything the placement needs
                server.execute(() -> {
                    ServerPlayerEntity p = sp(server);
                    p.getInventory().clear();
                    p.getInventory().insertStack(box());
                    p.playerScreenHandler.syncState();
                });
                until = phaseTicks + 70;
                step = 1;
            }
            case 1 -> {
                List<MaterialRow> rows = model.materials();
                sink.check("shulker count: the rest of the placement needs " + kinds + " kinds of item", kinds >= 8, String.valueOf(needed));
                sink.check("shulker count: the model still has a row for every kind", rows.size() == kinds, rows.size() + " rows for " + kinds + " kinds");
                int zero = 0, inBox = 0, allStorage = 0;
                for (MaterialRow r : rows) {
                    if (r.missing() == 0) zero++;
                    if (r.have() == 0 && r.inShulkers() == r.needed()) inBox++;
                    if (r.status() == MaterialRow.Status.IN_STORAGE) allStorage++;
                }
                sink.check("shulker count: Dashboard / Materials / HUD rows show 0 missing when everything is inside a shulker box", zero == rows.size() && !rows.isEmpty(),
                    zero + " of " + rows.size() + " rows have 0 missing");
                sink.check("shulker count: every row reads the box (nothing loose, all needed counted as 'in shulker boxes')", inBox == rows.size(), inBox + " of " + rows.size());
                sink.check("shulker count: every row is yellow (in a shulker box), none red", allStorage == rows.size(), allStorage + " of " + rows.size());
                // the report `/sb materials` prints is built from the same count
                SbConfig module = SbConfig.get();
                com.smartbuilder.execute.Restocker restocker = new com.smartbuilder.execute.Restocker(mc, module.execSettings());
                MaterialStock.Counts counts = MaterialStock.read(mc, restocker);
                boolean enough = true;
                for (Map.Entry<Item, Integer> e : needed.entrySet()) if (counts.available(e.getKey()) < e.getValue() || counts.loose(e.getKey()) != 0) enough = false;
                sink.check("shulker count: the shared count (the one /sb materials and the start check use) finds every material inside the box", enough, counts.shulkers().toString());
                try {
                    Path dir = SmartBuilder.files().dataDir();
                    Set<Path> before;
                    try (var files = Files.list(dir)) { before = files.collect(Collectors.toSet()); }
                    Typed.dispatch("sb materials");
                    Path report;
                    try (var files = Files.list(dir)) {
                        report = files.filter(p -> !before.contains(p) && p.getFileName().toString().startsWith("materials-"))
                            .findFirst().orElseThrow();
                    }
                    var byId = new java.util.HashMap<String, Integer>();
                    needed.forEach((item, count) -> byId.put(Registries.ITEM.getId(item).toString(), count));
                    int short_ = 0, lines = 0;
                    for (String line : Files.readAllLines(report)) {
                        String[] fields = line.split(" \\| ");
                        Integer required = byId.get(fields[0]);
                        if (required == null) continue;
                        lines++;
                        if (fields.length != 7 || Integer.parseInt(fields[2]) < required || Integer.parseInt(fields[3]) != 0
                            || Integer.parseInt(fields[5]) < required) short_++;
                    }
                    sink.check("shulker count: '/sb materials' (the same count) finds what the rest of the build needs inside the box", short_ == 0 && lines == kinds, short_ + " line(s) that do not, " + lines + " of " + kinds + " kinds listed");
                } catch (java.io.IOException | com.mojang.brigadier.exceptions.CommandSyntaxException | java.util.NoSuchElementException | NumberFormatException e) {
                    sink.check("shulker count: '/sb materials' finds it", false, e.toString());
                }
                // the collect list has nothing to collect: it says so and stays off
                model.toggleCollect();
                until = phaseTicks + 30;
                step = 2;
            }
            case 2 -> {
                sink.check("collect list: nothing to collect when the shulker box holds everything (it is not pinned)", !model.collectPinned(), String.valueOf(model.collectList().entries()));
                sink.check("collect list: it said why (an events line)", UiEvents.FEED.latest(5).stream().anyMatch(e -> e.text().contains("Nothing is missing")), UiEvents.FEED.latest(3).toString());
                // the box is taken away
                server.execute(() -> {
                    ServerPlayerEntity p = sp(server);
                    p.getInventory().clear();
                    p.playerScreenHandler.syncState();
                });
                until = phaseTicks + 60;
                step = 3;
            }
            case 3 -> {
                List<MaterialRow> rows = model.materials();
                int red = 0;
                for (MaterialRow r : rows) if (r.status() == MaterialRow.Status.MISSING && r.missing() == r.needed()) red++;
                sink.check("shulker count: without the box every row is missing (red)", red == rows.size() && !rows.isEmpty(), red + " of " + rows.size());
                model.toggleCollect();
                until = phaseTicks + 40;
                step = 4;
            }
            case 4 -> {
                CollectList list = model.collectList();
                sink.check("collect list: pinned with every missing item", list.pinned() && list.entries().size() == kinds, list.entries().size() + " entries for " + kinds + " kinds");
                // the owner picks everything up - into a shulker box he carries
                server.execute(() -> {
                    ServerPlayerEntity p = sp(server);
                    p.getInventory().insertStack(box());
                    p.playerScreenHandler.syncState();
                });
                until = phaseTicks + 50;
                step = 5;
            }
            case 5 -> {
                CollectList list = model.collectList();
                boolean allDone = list.entries().stream().allMatch(CollectList.Entry::done);
                sink.check("collect list: items inside a shulker box tick the list off live", allDone || !list.pinned(), list.entries().toString());
                sink.check("collect list: it said everything is collected (a toast and an events line)", UiEvents.FEED.latest(8).stream().anyMatch(e -> e.text().contains("collected")), UiEvents.FEED.latest(4).toString());
                until = phaseTicks + 20 * 3 + 20; // the finished list is held for 2.5 s, then it hides itself
                step = 6;
            }
            case 6 -> {
                sink.check("collect list: hides itself once everything is collected", !model.collectPinned(), String.valueOf(model.collectList().pinned()));
                server.execute(() -> {
                    ServerPlayerEntity p = sp(server);
                    p.getInventory().clear();
                    p.playerScreenHandler.syncState();
                });
                SmartBuilder.LOG.info("SELFTEST shulker count checks done");
                return true;
            }
            default -> {
                return true;
            }
        }
        return false;
    }
}
