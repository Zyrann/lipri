package com.smartbuilder.dev;

import com.smartbuilder.SmartBuilder;
import com.smartbuilder.ui.UiHooks;
import com.smartbuilder.ui.hud.HudStyle;
import com.smartbuilder.ui.model.BuildView;
import com.smartbuilder.ui.model.Demo;
import com.smartbuilder.ui.model.Toast;
import com.smartbuilder.ui.model.UiEvents;
import com.smartbuilder.ui.model.UiModel;
import com.smartbuilder.ui.screen.SmartBuilderScreen;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * DEV ONLY (never in the released jar). The interface part of the self-test ({@code gradlew runSelftest -Pvisible=true -Pui=shots}): inside the
 * flat test world it sets the window to each size and GUI scale the task asks for, shows every screen, the HUD (both styles)
 * and some toasts from sample data ({@link Demo}), and saves a screenshot of the game's own framebuffer for each into
 * {@code docs/screenshots/}. Nothing is clicked by hand: the point is to LOOK at the pictures. The window is still never focused and the mouse is never
 * grabbed (every test run sets {@code smartbuilder.nofocus}).
 */
final class UiSelfTest {
    interface Check {
        void check(String name, boolean ok, String detail);
    }

    /** One thing to do and, after the waiting, a picture of it. */
    private record Step(String label, java.util.function.Consumer<MinecraftClient> run, int waitTicks, String shot, java.util.function.BiConsumer<MinecraftClient, Check> verify) {
        Step(String label, java.util.function.Consumer<MinecraftClient> run, int waitTicks, String shot) {
            this(label, run, waitTicks, shot, null);
        }
    }

    private final List<Step> steps = new ArrayList<>();
    private final Path shotDir;
    private int index = -1;
    private int wait;
    private int guiNow = 2;
    private final List<String> written = new ArrayList<>();
    private int wantW, wantH;
    private int resizeTries;
    private int mismatches;
    private int wrongPictures;

    private static final int[][] SIZES = {{1280, 720}, {1920, 1080}};
    private static final int[] GUI_SCALES = {2, 3};

    UiSelfTest() {
        String dir = System.getProperty("smartbuilder.shotdir", "docs/screenshots");
        shotDir = Path.of(dir);
        try {
            Files.createDirectories(shotDir);
        } catch (IOException e) {
            SmartBuilder.LOG.error("UI SELFTEST cannot create {}", shotDir, e);
        }
        String only = System.getProperty("smartbuilder.only", "").trim();
        for (int[] size : SIZES) {
            for (int gui : GUI_SCALES) {
                if (!only.isEmpty() && !only.contains(size[0] + "x" + size[1]) && !only.contains("gui" + gui)) continue;
                add(size[0], size[1], gui);
            }
        }
    }

    private boolean functionalAdded;
    private SmartBuilderScreen hoverScreen;

    /** The behaviour checks (once, at the first window size): the key, the Controls entry, the HUD hiding itself, the accent setting. */
    private void addFunctional() {
        functionalAdded = true;
        steps.add(new Step("Part 2 native export", mc -> { }, 2, null, (mc,check)-> {
            try { InterfacePartTwoTest.run(mc.runDirectory.toPath().resolve("smartbuilder/interface2-export-test"),check); }
            catch(Exception e) { check.check("Part 2 native export",false,e.toString()); }
        }));
        steps.add(new Step("controls entry", mc -> { }, 2, null, (mc, check) -> {
            var key = com.smartbuilder.ui.UiHooks.openKey;
            check.check("UI key: the key exists and is listed in Controls", key != null && java.util.Arrays.asList(mc.options.allKeys).contains(key), String.valueOf(key));
            check.check("UI key: its default is J (not B: the Xaero minimap mod uses B for New Waypoint in the owner game)", key != null && key.getDefaultKey().getCode() == org.lwjgl.glfw.GLFW.GLFW_KEY_J,
                key == null ? "-" : key.getDefaultKey().getTranslationKey());
            check.check("UI key: its Controls category reads SmartBuilder", key != null && "SmartBuilder".equals(net.minecraft.client.resource.language.I18n.translate(key.getCategory())),
                key == null ? "-" : net.minecraft.client.resource.language.I18n.translate(key.getCategory()));
            check.check("UI key: its name reads as words, not as a translation key", key != null && !net.minecraft.client.resource.language.I18n.translate(key.getTranslationKey()).startsWith("key."),
                key == null ? "-" : net.minecraft.client.resource.language.I18n.translate(key.getTranslationKey()));
            // no other binding of the game uses J: a clash would be listed in red in Controls
            int clashes = 0;
            for (var other : mc.options.allKeys) if (key != null && other != key && other.getDefaultKey().equals(key.getDefaultKey())) clashes++;
            check.check("UI key: no other key binding of this game (vanilla, Litematica) has J by default", clashes == 0, clashes + " other binding(s)");
        }));
        steps.add(new Step("collect key", mc -> { }, 2, null, (mc, check) -> {
            var key = com.smartbuilder.ui.UiHooks.collectKey;
            check.check("UI collect key: the key exists and is listed in Controls", key != null && java.util.Arrays.asList(mc.options.allKeys).contains(key), String.valueOf(key));
            check.check("UI collect key: its default is K", key != null && key.getDefaultKey().getCode() == org.lwjgl.glfw.GLFW.GLFW_KEY_K, key == null ? "-" : key.getDefaultKey().getTranslationKey());
            check.check("UI collect key: its Controls category reads SmartBuilder", key != null && "SmartBuilder".equals(net.minecraft.client.resource.language.I18n.translate(key.getCategory())),
                key == null ? "-" : net.minecraft.client.resource.language.I18n.translate(key.getCategory()));
            check.check("UI collect key: its name reads as words, not as a translation key", key != null && !net.minecraft.client.resource.language.I18n.translate(key.getTranslationKey()).startsWith("key."),
                key == null ? "-" : net.minecraft.client.resource.language.I18n.translate(key.getTranslationKey()));
            int clashes = 0;
            for (var other : mc.options.allKeys) if (key != null && other != key && other.getDefaultKey().equals(key.getDefaultKey())) clashes++;
            check.check("UI collect key: no other key binding of this game (vanilla, Litematica) has K by default", clashes == 0, clashes + " other binding(s)");
        }));
        steps.add(new Step("press the key", mc -> {
            UiModel.get().override(null, null);
            UiModel.get().overrideRaw(null);
            net.minecraft.client.option.KeyBinding.onKeyPressed(com.smartbuilder.ui.UiHooks.openKey.getDefaultKey()); // exactly what a key press does
        }, 8, null, (mc, check) -> check.check("UI key: pressing the key opens the SmartBuilder screen", mc.currentScreen instanceof SmartBuilderScreen, String.valueOf(mc.currentScreen))));
        steps.add(new Step("press the key again", mc -> {
            if (mc.currentScreen != null) mc.currentScreen.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_J, 0, 0);
        }, 5, null, (mc, check) -> check.check("UI key: pressing it again inside the screen closes it", mc.currentScreen == null, String.valueOf(mc.currentScreen))));
        steps.add(new Step("escape closes", mc -> com.smartbuilder.ui.UiHooks.open(mc), 5, null, (mc, check) -> {
            boolean open = mc.currentScreen instanceof SmartBuilderScreen;
            if (open) mc.currentScreen.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE, 0, 0);
            check.check("UI key: Escape closes the screen", open && mc.currentScreen == null, String.valueOf(mc.currentScreen));
        }));
        steps.add(new Step("/sb gui", mc -> {
            try {
                Typed.dispatch("sb gui");
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
                SmartBuilder.LOG.error("UI SELFTEST /sb gui failed", e);
            }
        }, 8, null, (mc, check) -> {
            boolean open = mc.currentScreen instanceof SmartBuilderScreen;
            check.check("UI: the command /sb gui opens the screen", open, String.valueOf(mc.currentScreen));
            mc.setScreen(null);
        }));
        // the collect key, for real, with the real placement and an empty inventory: everything is missing, so the list pins; the same key takes it off again
        steps.add(new Step("press the collect key", mc -> {
            UiModel.get().override(null, null);
            UiModel.get().overrideRaw(null);
            net.minecraft.client.option.KeyBinding.onKeyPressed(com.smartbuilder.ui.UiHooks.collectKey.getDefaultKey());
        }, 40, null, (mc, check) -> check.check("UI collect key: pressing it pins the collect list (the real placement, an empty inventory)", UiModel.get().collectList().pinned() && UiModel.get().collectList().entries().size() > 3,
            UiModel.get().collectList().entries().size() + " entries")));
        steps.add(new Step("press the collect key again", mc -> net.minecraft.client.option.KeyBinding.onKeyPressed(com.smartbuilder.ui.UiHooks.collectKey.getDefaultKey()), 10, null,
            (mc, check) -> check.check("UI collect key: pressing it again takes the list off the HUD", !UiModel.get().collectPinned(), String.valueOf(UiModel.get().collectList().pinned()))));
        steps.add(new Step("no schematic: the HUD hides itself", mc -> {
            UiModel.get().override(BuildView.NONE, List.of());
            setHud(mc, HudStyle.DETAILED);
        }, 30, null, (mc, check) -> check.check("UI HUD: hidden while no schematic is loaded (setting hide-when-no-build)", UiShots.hudElement().getWidth() == 0 && UiShots.hudElement().getHeight() == 0,
            UiShots.hudElement().getWidth() + " x " + UiShots.hudElement().getHeight())));
        steps.add(new Step("something loaded: the HUD shows itself", mc -> UiModel.get().override(Demo.view(BuildView.State.READY, 0.0), Demo.rows()), 30, null,
            (mc, check) -> check.check("UI HUD: shown again when a schematic is loaded", UiShots.hudElement().getWidth() > 50 && UiShots.hudElement().getHeight() > 20,
                UiShots.hudElement().getWidth() + " x " + UiShots.hudElement().getHeight())));
        // the Materials tab's chest button and the remove button, for real: a chest is put in front of the player, he looks at it, the button's action marks it
        steps.add(new Step("a chest in front of the player", mc -> {
            var server = mc.getServer();
            server.submit(() -> {
                server.getOverworld().setBlockState(new net.minecraft.util.math.BlockPos(20, -60, 22), net.minecraft.block.Blocks.CHEST.getDefaultState());
                server.getPlayerManager().getPlayerList().get(0).networkHandler.requestTeleport(20.5, -60, 20.5, 0f, 35f);
            });
        }, 40, null));
        steps.add(new Step("mark the chest (the button's action)", mc -> {
            com.smartbuilder.restock.SourceBook.get(mc).clear();
            com.smartbuilder.ui.model.UiActions.markLookedAtContainer();
        }, 10, null, (mc, check) -> {
            int n = com.smartbuilder.restock.SourceBook.get(mc).marked().size();
            check.check("UI Materials: the button marks the chest the player looks at as a source", n == 1, n + " marked container(s)");
            check.check("UI Materials: marking it was announced in the events list", UiEvents.FEED.latest(5).stream().anyMatch(e -> e.text().startsWith("Marked a chest")), UiEvents.FEED.latest(3).toString());
        }));
        steps.add(new Step("materials with a marked chest", mc -> {
            UiModel.get().override(Demo.view(BuildView.State.RUNNING, 0.62), Demo.rows());
            mc.setScreen(new SmartBuilderScreen().showing(1, true));
        }, 50, "screen_materials_marked"));
        steps.add(new Step("remove the marked chest (the button's action)", mc -> {
            var list = com.smartbuilder.ui.model.UiActions.sources();
            if (!list.isEmpty()) com.smartbuilder.ui.model.UiActions.removeSource(list.get(0));
        }, 10, null, (mc, check) -> {
            int n = com.smartbuilder.restock.SourceBook.get(mc).marked().size();
            check.check("UI Materials: the remove button forgets the marked chest", n == 0, n + " marked container(s) left");
            mc.setScreen(null);
        }));
        steps.add(new Step("a second mark of something that is no container", mc -> {
            mc.getServer().submit(() -> mc.getServer().getPlayerManager().getPlayerList().get(0).networkHandler.requestTeleport(30.5, -60, 20.5, 0f, 60f)); // looks at plain ground
        }, 30, null, (mc, check) -> {
            com.smartbuilder.ui.model.UiActions.markLookedAtContainer();
            int n = com.smartbuilder.restock.SourceBook.get(mc).marked().size();
            check.check("UI Materials: marking something that is no container is refused with a message", n == 0 && UiEvents.FEED.latest(3).stream().anyMatch(e -> e.text().contains("not a chest")),
                n + " marked, events " + UiEvents.FEED.latest(2));
            mc.getServer().submit(() -> mc.getServer().getOverworld().setBlockState(new net.minecraft.util.math.BlockPos(20, -60, 22), net.minecraft.block.Blocks.AIR.getDefaultState()));
        }));
        steps.add(new Step("stand in front of the build again", mc -> lookAtBuild(mc), 30, null));
        steps.add(new Step("accent colour", mc -> {
            UiModel.get().override(Demo.view(BuildView.State.RUNNING, 0.62), Demo.rows());
            setAccent(255, 140, 40);
            mc.setScreen(new SmartBuilderScreen().showing(0, true));
        }, 60, "screen_dashboard_orange_accent", (mc, check) -> {
            check.check("UI: the accent colour is a setting and the interface follows it", com.smartbuilder.ui.draw.Pal.accent() == 0xFFFF8C28, Integer.toHexString(com.smartbuilder.ui.draw.Pal.accent()));
            setAccent(45, 212, 191);
            mc.setScreen(null);
        }));
    }

    private static void setAccent(int r, int g, int b) {
        com.smartbuilder.config.SbConfig.get().setValue("accent-color", new com.smartbuilder.config.Rgba(r, g, b, 255));
    }

    private void add(int w, int h, int gui) {
        String tag = w + "x" + h + "_gui" + gui;
        steps.add(new Step("window " + tag, mc -> setWindow(mc, w, h, gui), 30, null));
        steps.add(new Step("stand in front of the build", mc -> lookAtBuild(mc), 40, null));
        if (!functionalAdded) addFunctional();

        // the HUD stack starts from the default layout (progress, info and collect list at the top right)
        steps.add(new Step("default stack", mc -> {
            UiModel.get().override(null, null);
            UiModel.get().overrideRaw(null);
            UiModel.get().collectList().unpin();
            UiEvents.TOASTS.clear();
            UiShots.stack();
            setHud(mc, HudStyle.DETAILED);
        }, 20, null));
        // the real model first: what a player with a schematic loaded and nothing started sees
        steps.add(new Step("real data", mc -> { }, 30, "real_hud_stack"));

        // sample data: a build in progress with items missing
        BuildView running = Demo.view(BuildView.State.RUNNING, 0.62);
        steps.add(new Step("hud stack", mc -> {
            UiModel.get().override(running, Demo.rows());
            setHud(mc, HudStyle.DETAILED);
        }, 60, "hud_stack", (mc, check) -> checkStack(mc, check, false)));
        steps.add(new Step("collect list pinned", mc -> UiModel.get().toggleCollect(), 60, "hud_collect", (mc, check) -> {
            checkStack(mc, check, true);
            check.check("UI HUD: the collect list is pinned from the sample rows (the items missing everywhere)", UiModel.get().collectList().pinned() && UiModel.get().collectList().entries().size() >= 5,
                UiModel.get().collectList().entries().size() + " entries");
        }));
        steps.add(new Step("collect list: two items picked up", mc -> UiModel.get().override(running, partlyCollected(false)), 50, "hud_collect_ticks", (mc, check) -> {
            long ticked = UiModel.get().collectList().entries().stream().filter(com.smartbuilder.ui.core.CollectList.Entry::done).count();
            check.check("UI HUD: picked-up items are ticked off the pinned list live", ticked == 2, ticked + " ticked");
        }));
        steps.add(new Step("toasts below the stack", mc -> {
            UiEvents.TOASTS.clear();
            UiEvents.post(Toast.of(Toast.Kind.STARTED, "Iron farm - 3,840 blocks"), null);
            UiEvents.post(new Toast(Toast.Kind.MISSING, "Missing items", "12 x Hopper, 28 x Observer and 3 more",
                List.of(Items.HOPPER, Items.OBSERVER, Items.REDSTONE, Items.DISPENSER)), null);
            UiEvents.post(Toast.of(Toast.Kind.PAUSED, "Game menu open"), null);
        }, 70, "toasts_below_hud", (mc, check) -> checkToastsBelowStack(mc, check)));
        steps.add(new Step("collect list: everything collected", mc -> {
            UiEvents.TOASTS.clear();
            UiModel.get().override(running, partlyCollected(true));
        }, 25, "hud_collect_done", (mc, check) -> check.check("UI HUD: the finished collect list is announced with a toast", UiEvents.FEED.latest(6).stream().anyMatch(e -> e.text().contains("collected")),
            UiEvents.FEED.latest(3).toString())));
        steps.add(new Step("collect list hides itself", mc -> { }, 90, null, (mc, check) ->
            check.check("UI HUD: the collect list hides itself once everything is collected", !UiModel.get().collectPinned(), String.valueOf(UiModel.get().collectList().pinned()))));
        steps.add(new Step("hud minimal", mc -> {
            UiEvents.TOASTS.clear();
            UiModel.get().override(running, Demo.rows());
            setHud(mc, HudStyle.MINIMAL);
        }, 50, "hud_stack_minimal"));
        steps.add(new Step("hud paused", mc -> {
            UiModel.get().override(Demo.view(BuildView.State.PAUSED, 0.62), Demo.rows());
            setHud(mc, HudStyle.DETAILED);
        }, 50, "hud_stack_paused"));
        // the owner moves the stack (the layout mode of the screen): the second panel follows it, the toasts stay where they do not touch it
        steps.add(new Step("stack moved to the left", mc -> {
            UiModel.get().override(running, Demo.rows());
            UiEvents.post(Toast.of(Toast.Kind.RESUMED, "Back to work"), null);
            var hud = com.smartbuilder.config.SbConfig.get().hud();
            hud.set(com.smartbuilder.ui.core.HudPlacements.Id.PROGRESS, hud.get(com.smartbuilder.ui.core.HudPlacements.Id.PROGRESS)
                .at(com.smartbuilder.ui.core.HudLayout.XAnchor.LEFT, com.smartbuilder.ui.core.HudLayout.YAnchor.TOP, 3, 35));
        }, 70, "hud_moved_left", (mc, check) -> {
            var b = UiShots.panel(com.smartbuilder.ui.core.HudPlacements.Id.PROGRESS);
            var i = UiShots.panel(com.smartbuilder.ui.core.HudPlacements.Id.INFO);
            check.check("UI HUD: when the progress panel is moved, the info panel follows it on the same left edge", i.getX() == b.getX() && i.getY() >= b.getY() + b.getHeight(), "progress " + b.getX() + "," + b.getY() + " info " + i.getX() + "," + i.getY());
            int k = (int) mc.getWindow().getScaleFactor();
            int top = UiHooks.toastTop(mc.getWindow().getFramebufferWidth() / k, mc.getWindow().getFramebufferHeight() / k, k);
            check.check("UI HUD: a stack that is not over the toast column does not push the toasts down", top == com.smartbuilder.ui.hud.ToastView.MARGIN, "toasts start at " + top);
        }));
        steps.add(new Step("stack back at the top right", mc -> {
            UiEvents.TOASTS.clear();
            UiShots.stack();
            setHud(mc, HudStyle.DETAILED);
        }, 20, null));
        steps.add(new Step("toasts 2", mc -> {
            UiEvents.TOASTS.clear();
            UiEvents.post(Toast.of(Toast.Kind.RESTOCK, "Fetching 64 x Stone Bricks from a chest"), null);
            UiEvents.post(Toast.of(Toast.Kind.FINISHED, "3,840 of 3,840 blocks in 12 min 30 s"), null);
            UiEvents.post(Toast.of(Toast.Kind.PROBLEM, "Stuck: nothing it can be placed against at 12, -57, 9 (try 2 of 3)"), null);
        }, 45, "toasts_finished"));
        steps.add(new Step("clear toasts", mc -> UiEvents.TOASTS.clear(), 40, null));

        // the screen, every tab
        steps.add(new Step("dashboard running", mc -> {
            UiModel.get().override(running, Demo.rows());
            mc.setScreen(new SmartBuilderScreen().showing(0, true));
            UiEvents.FEED.clear();
            long now = System.currentTimeMillis();
            UiEvents.FEED.add(now - 48_000, com.smartbuilder.ui.core.EventFeed.Mood.GOOD, "Build started: Iron farm - 3,840 blocks");
            UiEvents.FEED.add(now - 31_000, com.smartbuilder.ui.core.EventFeed.Mood.INFO, "Restock trip: fetching 64 x Stone Bricks");
            UiEvents.FEED.add(now - 14_000, com.smartbuilder.ui.core.EventFeed.Mood.WARN, "Paused: you took damage (health 20.0 -> 17.0)");
            UiEvents.FEED.add(now - 5_000, com.smartbuilder.ui.core.EventFeed.Mood.INFO, "Resumed: back to work");
        }, 60, "screen_dashboard"));
        steps.add(new Step("dashboard scrolled", mc -> mc.setScreen(new SmartBuilderScreen().showing(0, true).scrollingTable(2)), 45, "screen_dashboard_scrolled"));
        steps.add(new Step("dashboard tooltip (a row with items in a shulker box)", mc -> mc.setScreen(new SmartBuilderScreen().showing(0, true).scrollingTable(8).hoverTableRow(3)), 70, "screen_dashboard_tooltip"));
        steps.add(new Step("dashboard long events", mc -> {
            UiEvents.FEED.clear();
            long now = System.currentTimeMillis();
            UiEvents.FEED.add(now - 20_000, com.smartbuilder.ui.core.EventFeed.Mood.WARN, "Paused: game menu open");
            UiEvents.FEED.add(now - 9_000, com.smartbuilder.ui.core.EventFeed.Mood.INFO, "Restock trip: fetching 64 x Stone Bricks and 12 x Hopper from a chest 40 blocks away");
            mc.setScreen(new SmartBuilderScreen().showing(0, true));
        }, 40, "screen_dashboard_events"));
        steps.add(new Step("dashboard paused", mc -> UiModel.get().override(Demo.view(BuildView.State.PAUSED, 0.62), Demo.rows()), 50, "screen_dashboard_paused"));
        steps.add(new Step("dashboard ready", mc -> UiModel.get().override(Demo.view(BuildView.State.READY, 0.0), Demo.rows()), 70, "screen_dashboard_ready"));
        steps.add(new Step("dashboard none", mc -> UiModel.get().override(BuildView.NONE, List.of()), 70, "screen_dashboard_empty"));
        steps.add(new Step("materials", mc -> {
            UiModel.get().override(running, Demo.rows());
            mc.setScreen(new SmartBuilderScreen().showing(1, true));
        }, 30, "screen_materials"));
        steps.add(new Step("materials search", mc -> {
            UiModel.get().override(running, Demo.rows());
            mc.setScreen(new SmartBuilderScreen().showing(1, true).searching("er"));
        }, 40, "screen_materials_search"));
        steps.add(new Step("materials tooltip: open", mc -> {
            hoverScreen = new SmartBuilderScreen().showing(1, true);
            mc.setScreen(hoverScreen);
        }, 25, null));
        steps.add(new Step("materials tooltip: hover a tile", mc -> hoverScreen.hoverFirstTile(), 50, "screen_materials_tooltip"));
        steps.add(new Step("materials tooltip: a tile with items in a shulker box", mc -> {
            hoverScreen = new SmartBuilderScreen().showing(1, true).hoverTile("Hopper");
            mc.setScreen(hoverScreen);
        }, 60, "screen_materials_tooltip_shulker"));
        steps.add(new Step("Part 2 farm data",mc->{
            try { UiModel.get().overrideRaw(InterfacePartTwoTest.fixture("smartbuilder.farmfile")); }
            catch(Exception e) { throw new IllegalStateException(e); }
        },10,null));
        addTweakClickSteps();
        for(String page:List.of("Blocks","Palette","Ignore","Part","Cheaper","Save","Pick replacement","Preview swap")) {
            steps.add(new Step("Part 2 tweaks "+page,mc->mc.setScreen(new SmartBuilderScreen().showing(4,true).tweakPage(page)),30,"screen_tweaks_"+page.toLowerCase().replace(' ','_')));
        }
        steps.add(new Step("Part 2 problems",mc->mc.setScreen(new SmartBuilderScreen().showing(3,true)),30,"screen_problems"));
        steps.add(new Step("Part 2 actual brewer problems",mc->{
            UiModel.get().overrideProblems(InterfacePartTwoTest.brewerProblems());
            mc.setScreen(new SmartBuilderScreen().showing(3,true));
        },30,"screen_problems_manual"));
        steps.add(new Step("Part 2 presets",mc->mc.setScreen(new SmartBuilderScreen().showing(5,true)),30,"screen_presets"));
        addSettingsSteps(running);
        steps.add(new Step("close screen", mc -> {
            mc.setScreen(null);
            UiModel.get().override(null, null);
            UiModel.get().overrideRaw(null);
        }, 20, null));
    }

    private SmartBuilderScreen tweaksScreen;
    private String tweakRulesBefore;
    private String tweakSchematic;
    private void addTweakClickSteps() {
        steps.add(new Step("Part 2 click: open range",mc->{
            try {
                tweakSchematic=com.smartbuilder.filter.FilteredTargets.schematicName(UiModel.get().rawTargets());
                tweakRulesBefore=com.smartbuilder.filter.FilteredTargets.loadSchematic(tweakSchematic).toJson("check");
            } catch(Exception e) { throw new IllegalStateException(e); }
            tweaksScreen=new SmartBuilderScreen().showing(4,true).tweakPage("Part"); mc.setScreen(tweaksScreen);
        },4,null));
        steps.add(new Step("Part 2 click: drag layer to one third",mc->{
            var bar=tweaksScreen.tweakControl("slider:1");
            tweaksScreen.pointAt(bar.x()+(bar.w()-1)/3.0,bar.y()+bar.h()/2.0);
            tweaksScreen.mouseClicked(0,0,0);
        },3,null));
        steps.add(new Step("Part 2 click: apply box",mc->{
            tweaksScreen.mouseReleased(0,0,0); click(tweaksScreen,tweaksScreen.tweakControl("Apply box"),0);
        },3,null,(mc,check)->{
            try {
                int[] box=com.smartbuilder.filter.FilteredTargets.loadSchematic(tweakSchematic).selection();
                check.check("Part 2 clicking: intermediate layer selected",box!=null&&box[1]==5,java.util.Arrays.toString(box));
            } catch(Exception e) { check.check("Part 2 clicking: intermediate layer selected",false,e.toString()); }
        }));
        steps.add(new Step("Part 2 click: undo box",mc->click(tweaksScreen,tweaksScreen.tweakControl("Undo"),0),3,null,(mc,check)->checkTweakUndo(check)));
        steps.add(new Step("Part 2 click: replacement preview",mc->{
            tweaksScreen.tweakPage("Preview swap");
        },3,null));
        steps.add(new Step("Part 2 click: apply replacement",mc->click(tweaksScreen,tweaksScreen.tweakControl("Apply filter"),0),3,null,(mc,check)->{
            try { check.check("Part 2 clicking: replacement applied","minecraft:glass".equals(com.smartbuilder.filter.FilteredTargets.loadSchematic(tweakSchematic).replacementFor("cobblestone")),tweakSchematic); }
            catch(Exception e) { check.check("Part 2 clicking: replacement applied",false,e.toString()); }
        }));
        steps.add(new Step("Part 2 click: undo replacement",mc->click(tweaksScreen,tweaksScreen.tweakControl("Undo"),0),3,null,(mc,check)->checkTweakUndo(check)));
        steps.add(new Step("Part 2 Escape: leave subpage",mc->{ tweaksScreen.tweakPage("Preview swap"); tweaksScreen.keyPressed(KEY_ESC,0,0); },3,null,(mc,check)->check.check("Part 2 Escape: subpage returns to Blocks",mc.currentScreen==tweaksScreen&&tweaksScreen.tweakControl("Blocks")!=null,"screen remains open")));
        steps.add(new Step("Part 2 Escape: close root",mc->tweaksScreen.keyPressed(KEY_ESC,0,0),3,null,(mc,check)->check.check("Part 2 Escape: root closes the screen",mc.currentScreen!=tweaksScreen,String.valueOf(mc.currentScreen))));
    }
    private void checkTweakUndo(Check check) {
        try { check.check("Part 2 clicking: Undo restores previous rules",tweakRulesBefore.equals(com.smartbuilder.filter.FilteredTargets.loadSchematic(tweakSchematic).toJson("check")),tweakSchematic); }
        catch(Exception e) { check.check("Part 2 clicking: Undo restores previous rules",false,e.toString()); }
    }

    // ================================================================== the SETTINGS tab and the HUD layout mode, driven through the screen's own input path

    private SmartBuilderScreen settingsScreen;
    private com.smartbuilder.ui.core.HudLayout.Rect dragFrom;
    private int nudgeBefore;

    private static com.smartbuilder.config.SbConfig cfg() {
        return com.smartbuilder.config.SbConfig.get();
    }

    /** A click (press and release) in the middle of {@code b}, through the screen's mouse methods. */
    private static void click(SmartBuilderScreen s, com.smartbuilder.ui.core.Box b, int button) {
        s.pointAt(b.x() + b.w() / 2.0, b.y() + b.h() / 2.0);
        s.mouseClicked(0, 0, button);
        s.mouseReleased(0, 0, button);
    }

    private static void type(SmartBuilderScreen s, String text) {
        for (char ch : text.toCharArray()) s.charTyped(ch, 0);
    }

    private static final int KEY_ENTER = org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER, KEY_BACKSPACE = org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE, KEY_ESC = org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE;
    private static final int CTRL = org.lwjgl.glfw.GLFW.GLFW_MOD_CONTROL;

    private void addSettingsSteps(BuildView running) {
        steps.add(new Step("settings: the whole page", mc -> {
            cfg().resetAll();
            cfg().hud().reset();
            UiModel.get().override(running, Demo.rows());
            mc.setScreen(new SmartBuilderScreen().showing(2, true));
        }, 25, "screen_settings"));
        steps.add(new Step("settings: scrolled down to the planner", mc -> mc.setScreen(new SmartBuilderScreen().showing(2, true).settingsScrolled(18 * 14)), 40, "screen_settings_scrolled"));
        steps.add(new Step("settings: scrolled down to the HUD and the interface", mc -> mc.setScreen(new SmartBuilderScreen().showing(2, true).settingsScrolled(18 * 44)), 40, "screen_settings_end"));
        steps.add(new Step("settings: search", mc -> {
            settingsScreen = new SmartBuilderScreen().showing(2, true).searchingSettings("stuck");
            mc.setScreen(settingsScreen);
        }, 25, "screen_settings_search"));
        // a typed number: click the value, clear it, type 250, Enter
        steps.add(new Step("settings: click the value of stuck-seconds", mc -> {
            var c = settingsScreen.settingControl("stuck-seconds");
            if (c != null) click(settingsScreen, com.smartbuilder.ui.core.Layouts.valueBox(c), 0);
        }, 12, null));
        steps.add(new Step("settings: clear the box", mc -> settingsScreen.keyPressed(KEY_BACKSPACE, 0, CTRL), 6, null));
        steps.add(new Step("settings: type 250 and Enter", mc -> {
            type(settingsScreen, "250");
            settingsScreen.keyPressed(KEY_ENTER, 0, 0);
        }, 12, null, (mc, check) -> {
            check.check("UI settings: a typed number is applied (stuck-seconds 250)", cfg().stuckSeconds.get() == 250, "stuck-seconds = " + cfg().stuckSeconds.get());
            check.check("UI settings: the number was not typed into the search box as well (it still says 'stuck')", "stuck".equals(settingsScreen.settingsSearchText()), "'" + settingsScreen.settingsSearchText() + "'");
            check.check("UI settings: a setting that is not at its default is part of the config file", !cfg().stuckSeconds.isDefault() && cfg().toJson().getAsJsonObject("settings").has("stuck-seconds"), "");
        }));
        steps.add(new Step("settings: right-click puts it back", mc -> {
            var c = settingsScreen.settingControl("stuck-seconds");
            if (c != null) click(settingsScreen, c, 1);
        }, 12, null, (mc, check) -> check.check("UI settings: a right click puts one setting back to its default", cfg().stuckSeconds.get() == 120 && cfg().stuckSeconds.isDefault(), "stuck-seconds = " + cfg().stuckSeconds.get())));
        // a typed number far outside the slider's range but inside the allowed one
        steps.add(new Step("settings: type a value beyond the slider", mc -> {
            var c = settingsScreen.settingControl("stuck-seconds");
            if (c != null) click(settingsScreen, com.smartbuilder.ui.core.Layouts.valueBox(c), 0);
        }, 12, null));
        steps.add(new Step("settings: clear the box again", mc -> settingsScreen.keyPressed(KEY_BACKSPACE, 0, CTRL), 6, null));
        steps.add(new Step("settings: 1500", mc -> {
            type(settingsScreen, "1500");
            settingsScreen.keyPressed(KEY_ENTER, 0, 0);
        }, 12, null, (mc, check) -> {
            check.check("UI settings: the typed value reaches past the slider (1500 of 15..1800, the slider ends at 600)", cfg().stuckSeconds.get() == 1500, "stuck-seconds = " + cfg().stuckSeconds.get());
            cfg().stuckSeconds.reset();
        }));
        // a switch
        steps.add(new Step("settings: the toasts switch", mc -> {
            settingsScreen = new SmartBuilderScreen().showing(2, true).searchingSettings("toasts");
            mc.setScreen(settingsScreen);
        }, 20, null));
        steps.add(new Step("settings: click the switch", mc -> {
            var c = settingsScreen.settingControl("toasts");
            if (c != null) click(settingsScreen, new com.smartbuilder.ui.core.Box(c.right() - 30, c.y(), 30, c.h()), 0);
        }, 12, null, (mc, check) -> {
            check.check("UI settings: a click on a switch turns the setting off", !cfg().toasts.get(), "toasts = " + cfg().toasts.get());
            cfg().toasts.reset();
        }));
        // a drop-down: open (screenshot), choose the second option
        steps.add(new Step("settings: the clear-area drop-down", mc -> {
            settingsScreen = new SmartBuilderScreen().showing(2, true).searchingSettings("clear-area");
            mc.setScreen(settingsScreen);
        }, 20, null));
        steps.add(new Step("settings: open the drop-down", mc -> {
            var c = settingsScreen.settingControl("clear-area");
            if (c != null) click(settingsScreen, c, 0);
        }, 20, "screen_settings_dropdown"));
        steps.add(new Step("settings: choose IN_THE_WAY", mc -> click(settingsScreen, settingsScreen.settingOption(1), 0), 12, null, (mc, check) -> {
            check.check("UI settings: choosing an option of a drop-down sets it (clear-area IN_THE_WAY)", cfg().clearArea.get() == com.smartbuilder.planner.PlannerConfig.ClearMode.IN_THE_WAY, "clear-area = " + cfg().clearArea.get());
            cfg().clearArea.reset();
        }));
        // a colour
        steps.add(new Step("settings: the accent colour", mc -> {
            settingsScreen = new SmartBuilderScreen().showing(2, true).searchingSettings("accent");
            mc.setScreen(settingsScreen);
        }, 20, null));
        steps.add(new Step("settings: click the colour", mc -> {
            var c = settingsScreen.settingControl("accent-color");
            if (c != null) click(settingsScreen, c, 0);
        }, 12, null));
        steps.add(new Step("settings: clear the colour box", mc -> settingsScreen.keyPressed(KEY_BACKSPACE, 0, CTRL), 6, null));
        steps.add(new Step("settings: type #FF8800", mc -> {
            type(settingsScreen, "#FF8800");
            settingsScreen.keyPressed(KEY_ENTER, 0, 0);
        }, 25, "screen_settings_colour", (mc, check) -> {
            check.check("UI settings: a typed colour is applied and the interface follows it", cfg().accentColor.get().equals(new com.smartbuilder.config.Rgba(255, 136, 0, 255))
                && com.smartbuilder.ui.draw.Pal.accent() == 0xFFFF8800, cfg().accentColor.get().hex());
            cfg().accentColor.reset();
        }));
        // the list page of a block list
        steps.add(new Step("settings: the scaffold-blocks list", mc -> {
            settingsScreen = new SmartBuilderScreen().showing(2, true).searchingSettings("scaffold");
            mc.setScreen(settingsScreen);
        }, 20, null));
        steps.add(new Step("settings: open the list page", mc -> {
            var c = settingsScreen.settingControl("scaffold-blocks");
            if (c != null) click(settingsScreen, c, 0);
        }, 20, "screen_settings_list"));
        steps.add(new Step("settings: focus the add box", mc -> {
            var in = settingsScreen.settingListInput();
            if (in != null) click(settingsScreen, in, 0);
        }, 10, null));
        steps.add(new Step("settings: type stone, Enter", mc -> {
            type(settingsScreen, "stone");
            settingsScreen.keyPressed(KEY_ENTER, 0, 0);
        }, 25, "screen_settings_list_added", (mc, check) -> {
            check.check("UI settings: a block typed into a list page is added to the setting", cfg().scaffoldBlocks.get().contains(net.minecraft.block.Blocks.STONE), "scaffold-blocks = " + cfg().scaffoldBlocks.ids());
            cfg().scaffoldBlocks.reset();
        }));
        steps.add(new Step("settings: Escape closes the list page first, then the screen", mc -> {
            settingsScreen.keyPressed(KEY_ESC, 0, 0);
            settingsScreen.keyPressed(KEY_ESC, 0, 0);
        }, 12, null, (mc, check) -> check.check("UI settings: Escape leaves a sub-page before it closes the screen", mc.currentScreen == null, String.valueOf(mc.currentScreen))));

        // the debug outlines in the world (the setting debug-render): every block of the placement that is not there yet is outlined, through the terrain
        steps.add(new Step("debug outlines: on", mc -> {
            mc.setScreen(null);
            UiModel.get().override(null, null);
            UiModel.get().overrideRaw(null);
            cfg().debugRender.set(true);
        }, 80, "world_outlines", (mc, check) -> {
            check.check("UI outlines: the debug render drew outlines for the blocks that are not built yet", com.smartbuilder.render.DebugRender.infoText().contains("to do"), "'" + com.smartbuilder.render.DebugRender.infoText() + "'");
            cfg().debugRender.set(false);
        }));

        // the HUD layout mode
        steps.add(new Step("layout mode: open", mc -> {
            UiModel.get().override(running, Demo.rows());
            cfg().hud().reset();
            settingsScreen = new SmartBuilderScreen().showing(2, true).inLayoutMode(com.smartbuilder.ui.core.HudPlacements.Id.PROGRESS);
            mc.setScreen(settingsScreen);
        }, 30, "hud_layout_mode", (mc, check) -> {
            check.check("UI layout: the layout mode is on and the real HUD stands back (the screen draws the panels)", settingsScreen.inLayout() && com.smartbuilder.ui.hud.HudStack.layoutMode(), "");
            var all = com.smartbuilder.ui.hud.HudStack.bounds();
            check.check("UI layout: the three panels are on the screen in the layout mode", !all.isEmpty(), all.toString());
        }));
        steps.add(new Step("layout mode: press on the info panel", mc -> {
            dragFrom = com.smartbuilder.ui.hud.HudStack.rectOf(com.smartbuilder.ui.core.HudPlacements.Id.INFO);
            int g = (int) mc.getWindow().getScaleFactor();
            settingsScreen.pointAt((dragFrom.x() + dragFrom.w() / 2.0) / g, (dragFrom.y() + dragFrom.h() / 2.0) / g);
            settingsScreen.mouseClicked(0, 0, 0);
        }, 10, null));
        steps.add(new Step("layout mode: drag it to the left", mc -> {
            int g = (int) mc.getWindow().getScaleFactor();
            settingsScreen.pointAt((dragFrom.x() + dragFrom.w() / 2.0) / g - 260, (dragFrom.y() + dragFrom.h() / 2.0) / g + 90);
        }, 15, null));
        steps.add(new Step("layout mode: let go", mc -> settingsScreen.mouseReleased(0, 0, 0), 25, "hud_layout_mode_moved", (mc, check) -> {
            var now = com.smartbuilder.ui.hud.HudStack.rectOf(com.smartbuilder.ui.core.HudPlacements.Id.INFO);
            var pl = cfg().hud().get(com.smartbuilder.ui.core.HudPlacements.Id.INFO);
            check.check("UI layout: a panel dragged out of the stack moves where it was dropped", now.x() < dragFrom.x() - 100 && now.y() > dragFrom.y(), "from " + dragFrom + " to " + now);
            check.check("UI layout: a dragged follower leaves the stack (stack under previous turns off)", !pl.stack(), String.valueOf(pl));
            check.check("UI layout: the collect list is still on the screen (it follows the panel above it)", !com.smartbuilder.ui.hud.HudStack.rectOf(com.smartbuilder.ui.core.HudPlacements.Id.COLLECT).isEmpty(), "");
        }));
        steps.add(new Step("layout mode: arrow keys nudge", mc -> {
            nudgeBefore = com.smartbuilder.ui.hud.HudStack.rectOf(com.smartbuilder.ui.core.HudPlacements.Id.INFO).x();
            settingsScreen.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT, 0, org.lwjgl.glfw.GLFW.GLFW_MOD_SHIFT);
        }, 12, null, (mc, check) -> {
            int g = (int) mc.getWindow().getScaleFactor();
            int now = com.smartbuilder.ui.hud.HudStack.rectOf(com.smartbuilder.ui.core.HudPlacements.Id.INFO).x();
            check.check("UI layout: Shift + an arrow key nudges the selected panel by 4 GUI pixels", Math.abs(now - nudgeBefore - 4 * g) <= g, "moved " + (now - nudgeBefore) + " real pixels at GUI scale " + g);
        }));
        steps.add(new Step("layout mode: Escape leaves it and the layout is saved", mc -> settingsScreen.keyPressed(KEY_ESC, 0, 0), 12, null, (mc, check) -> {
            check.check("UI layout: Escape leaves the layout mode and gives the panels back to the HUD", !settingsScreen.inLayout() && !com.smartbuilder.ui.hud.HudStack.layoutMode(), "");
            var hud = cfg().toJson().getAsJsonObject("hud");
            check.check("UI layout: the changed layout is part of the config file, the default one is not", hud.has("info") && !hud.has("progress"), hud.toString());
            mc.setScreen(null);
            cfg().hud().reset();
        }));
    }

    /** The sample rows with some of the items the build was missing picked up (all of them when {@code all}). */
    private static List<com.smartbuilder.ui.core.MaterialRow> partlyCollected(boolean all) {
        List<com.smartbuilder.ui.core.MaterialRow> out = new ArrayList<>();
        for (var r : Demo.rows()) {
            boolean red = r.missing() > 0;
            boolean pick = red && (all || r.name().equals("Bamboo Slab") || r.name().equals("Crafter"));
            out.add(new com.smartbuilder.ui.core.MaterialRow(r.icon(), r.name(), r.needed(), pick ? r.needed() : r.have(), r.inShulkers(), r.inChests()));
        }
        return out;
    }

    /** The stack's geometry in the game: the progress panel at the top right, the info panel directly under it on the same right edge, the collect list under that. */
    private static void checkStack(MinecraftClient mc, Check check, boolean withCollect) {
        var b = UiShots.panel(com.smartbuilder.ui.core.HudPlacements.Id.PROGRESS);
        var i = UiShots.panel(com.smartbuilder.ui.core.HudPlacements.Id.INFO);
        var c = UiShots.panel(com.smartbuilder.ui.core.HudPlacements.Id.COLLECT);
        int gui = (int) mc.getWindow().getScaleFactor();
        int gap = com.smartbuilder.ui.hud.HudStack.GAP_GUI * gui;
        int fbW = mc.getWindow().getFramebufferWidth();
        check.check("UI HUD: the progress panel is at the top right by default (anchored right and top)", com.smartbuilder.ui.hud.HudStack.anchorX(com.smartbuilder.ui.core.HudPlacements.Id.PROGRESS) == com.smartbuilder.ui.core.HudLayout.XAnchor.RIGHT
            && com.smartbuilder.ui.hud.HudStack.anchorY(com.smartbuilder.ui.core.HudPlacements.Id.PROGRESS) == com.smartbuilder.ui.core.HudLayout.YAnchor.TOP,
            com.smartbuilder.ui.hud.HudStack.anchorX(com.smartbuilder.ui.core.HudPlacements.Id.PROGRESS) + "/" + com.smartbuilder.ui.hud.HudStack.anchorY(com.smartbuilder.ui.core.HudPlacements.Id.PROGRESS));
        check.check("UI HUD: the progress panel hugs the right edge of the window", Math.abs(b.getX() + b.getWidth() - (fbW - 4 * gui)) <= gui, "right edge at " + (b.getX() + b.getWidth()) + " of " + fbW);
        check.check("UI HUD: the info panel is directly below the progress panel with one gap", i.getHeight() > 0 && i.getY() == b.getY() + b.getHeight() + gap, "progress bottom " + (b.getY() + b.getHeight()) + " + gap " + gap + ", info at " + i.getY());
        check.check("UI HUD: the info panel is on the same right edge as the progress panel", i.getX() + i.getWidth() == b.getX() + b.getWidth(), "right edges " + (i.getX() + i.getWidth()) + " and " + (b.getX() + b.getWidth()));
        if (withCollect) {
            check.check("UI HUD: the collect list is directly below the info panel with the same gap, on the same right edge",
                c.getHeight() > 0 && c.getY() == i.getY() + i.getHeight() + gap && c.getX() + c.getWidth() == i.getX() + i.getWidth(), "info bottom " + (i.getY() + i.getHeight()) + ", list at " + c.getY());
        }
    }

    /** The toasts come in below the stack - beside it when the window leaves no room below - and never overlap it, and never run off the bottom of the window. */
    private static void checkToastsBelowStack(MinecraftClient mc, Check check) {
        int k = (int) mc.getWindow().getScaleFactor();
        int guiW = mc.getWindow().getFramebufferWidth() / k, guiH = mc.getWindow().getFramebufferHeight() / k;
        var all = com.smartbuilder.ui.hud.HudStack.bounds();
        var spot = UiHooks.toastSpot(guiW, guiH, k);
        var stack = new com.smartbuilder.ui.core.HudLayout.Rect(all.x() / k, all.y() / k, (all.w() + k - 1) / k, (all.h() + k - 1) / k);
        // the column the toasts use (three toasts of the demo are about 150 GUI pixels high)
        var column = new com.smartbuilder.ui.core.HudLayout.Rect(spot.right() - com.smartbuilder.ui.hud.ToastView.WIDTH, spot.top(), com.smartbuilder.ui.hud.ToastView.WIDTH, 56);
        check.check("UI HUD: the stack is on the screen while the toasts are", !all.isEmpty(), all.toString());
        check.check("UI HUD: the toasts never overlap the HUD stack (below it, or beside it when there is no room below)", !com.smartbuilder.ui.core.HudLayout.overlap(column, stack),
            "toasts at " + spot + ", the stack " + stack + " (GUI pixels)");
        check.check("UI HUD: the first toast is fully on the screen", spot.top() + 56 <= guiH, "toasts start at " + spot.top() + " of " + guiH);
    }

    // ------------------------------------------------------------------------------------------------ setup helpers

    private void setWindow(MinecraftClient mc, int w, int h, int gui) {
        guiNow = gui;
        wantW = w;
        wantH = h;
        mc.setScreen(null);
        UiShots.setWindow(mc, w, h, gui);
    }

    private void lookAtBuild(MinecraftClient mc) {
        var server = mc.getServer();
        if (server == null) return;
        server.submit(() -> {
            ServerPlayerEntity sp = server.getPlayerManager().getPlayerList().get(0);
            sp.networkHandler.requestTeleport(10.5, -60, -5.0, 0f, -10f);
        });
    }

    private void setHud(MinecraftClient mc, HudStyle style) {
        UiShots.setHud(style);
    }

    // ------------------------------------------------------------------------------------------------ the state machine

    /** One client tick; true when every step is done. */
    boolean tick(MinecraftClient mc, Check check) {
        if (index >= steps.size()) return true;
        if (wait > 0) {
            wait--;
            if (wait > 0) return false;
            Step done = steps.get(index);
            if (done.verify() != null) {
                try {
                    done.verify().accept(mc, check);
                } catch (RuntimeException e) {
                    check.check("UI step '" + done.label() + "' verified", false, e.toString());
                }
            }
            if (done.shot() != null) {
                if (!UiShots.windowIs(mc, wantW, wantH, guiNow)) {
                    // something resized the window: put it back and look again (the picture's name always says its real size)
                    mismatches++;
                    SmartBuilder.LOG.warn("UI SELFTEST the window is {}x{} at GUI scale {}, not {}x{} at {}: resizing again", UiShots.framebufferWidth(mc), UiShots.framebufferHeight(mc),
                        (int) mc.getWindow().getScaleFactor(), wantW, wantH, guiNow);
                    if (resizeTries++ < 3) {
                        UiShots.setWindow(mc, wantW, wantH, guiNow);
                        wait = 40;
                        return false;
                    }
                    wrongPictures++; // three tries and it still has another size: this picture is taken at the wrong size
                }
                resizeTries = 0;
                String file = UiShots.capture(mc, shotDir, done.shot(), guiNow);
                if (file == null) check.check("screenshot " + done.shot(), false, "could not be saved");
                else written.add(file);
            }
        }
        index++;
        if (index >= steps.size()) {
            check.check("UI shots: " + written.size() + " screenshots written to " + shotDir.toAbsolutePath(), !written.isEmpty(), String.join(", ", written));
            check.check("UI shots: every picture was taken at the size and GUI scale in its name", wrongPictures == 0, wrongPictures + " wrong, " + mismatches + " time(s) the window had to be put back first (each picture is checked before it is saved)");
            return true;
        }
        Step s = steps.get(index);
        SmartBuilder.LOG.info("UI SELFTEST step: {}", s.label());
        try {
            s.run().accept(mc);
        } catch (RuntimeException e) {
            check.check("UI step '" + s.label() + "' ran", false, e.toString());
            SmartBuilder.LOG.error("UI SELFTEST step failed", e);
        }
        wait = Math.max(1, s.waitTicks());
        return false;
    }
}
