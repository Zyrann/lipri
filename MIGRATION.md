# MIGRATION.md - SmartBuilder without Meteor Client and without Baritone

SmartBuilder was a Meteor Client addon. It is now a **standalone Fabric mod** that needs only **Fabric API + Litematica + MaLiLib**
(Minecraft 1.21.1, Fabric Loader 0.19.2). This was a pure migration: the planner, the executor, the walker, the aim, the clicking and the
restock code are untouched - only what they plugged into changed. Section 1 is the inventory that was written BEFORE any code changed;
section 2 is what happened to each item; sections 3-5 are the checks.

## 1. Inventory: everything that used Meteor or Baritone (written first)

34 source files imported `meteordevelopment.*`, one more used Baritone by reflection. Grouped by what the code used them for:

| # | What the code used | Where | What it did for us |
|---|---|---|---|
| 1 | `Module`, `Modules`, `Category`, `Settings`, `SettingGroup`, `Setting`, `BoolSetting`, `IntSetting`, `DoubleSetting`, `EnumSetting`, `ColorSetting`, `BlockListSetting`, `StringListSetting`, `SettingColor`, `Color` | `module/SmartBuilderModule` (51 settings in 8 groups), read everywhere through `Modules.get().get(SmartBuilderModule.class)` (`BuildSession`, `UiConfig`, `UiModel`, `UiActions`, `FilteredTargets`, the three command classes, the dev harness) | the settings store, its file (`meteor-client/modules.nbt`), its GUI, the on/off switch of the debug outlines |
| 2 | `Commands.add`, `Command` (`info/warning/error`, `literal`, `SINGLE_SUCCESS`), `Commands.dispatch` | `command/SmartBuilderCommand`, `FilterCommands`, `SourceCommands`; the dev harness types commands with `Commands.dispatch("sb ...")` | the `.sb ...` chat commands (Brigadier already; only the registration, the reply writer and the source type were Meteor's) |
| 3 | `MeteorClient.EVENT_BUS` + `@EventHandler` + `TickEvent.Pre/Post` | `BuildSession` (the executor tick, the trace tick), `SmartBuilderModule` (outline refresh), `UiHooks` | the 20 Hz heartbeat of everything |
| 4 | `PacketEvent.Send` / `PacketEvent.Receive` | `Acks` (server acknowledgements of clicks), `BuildSession.onPacketSent` (movement trace) | seeing every packet the client sends and the one the server answers a click with |
| 5 | `GameLeftEvent` | `BuildSession.onGameLeft` | pause + save when the world is left |
| 6 | `Render3DEvent` + `Renderer3D.box(...)` + `ShapeMode` | `SmartBuilderModule` (debug outlines of missing / wrong blocks), `BuildSession.onRender` (next standing spot, click point, target block) | boxes in the world, drawn through walls |
| 7 | `Render2DEvent`, `NametagUtils.to2D`, `Utils.getWindowWidth/Height` | `UiHooks` (toasts) | 2D drawing after the game's HUD. (The floating panel above the schematic and the world-to-screen projection that came with it were removed in Stage 8 Part 0.) |
| 8 | the HUD system: `Hud`, `HudElement`, `HudElementInfo`, `HudGroup`, `HudRenderer`, `HudBox`, `XAnchor`, `YAnchor`, Meteor's HUD editor, `hud.nbt` | `ui/hud/StackedHud`, `BuildHud`, `InfoHud`, `CollectHud`, `HudStack`, `SmartBuilder.HUD_GROUP`, `UiHooks.init`, dev harness (`UiShots`, `UiSelfTest`, `UiFarmProbe`) | the three-panel HUD stack: where it sits, its per-panel settings, the editor in which the owner moves it |
| 9 | `Rotations.rotate(yaw, pitch, priority, null)` | `execute/Aim` (once per tick, with the view the player really has) | sending the tick's rotation in the movement packet (see 2.7: with one request per tick it is a no-op) |
| 10 | `InvUtils.swap(slot, false)`, `InvUtils.move().from(i).toHotbar(j)` | `execute/Hands` | selecting a hotbar slot (and telling the server), moving a stack from the main inventory to the hotbar |
| 11 | `ChatUtils.infoPrefix/warningPrefix/errorPrefix/sendMsg` | `ui/Chat`, `ui/hud/HudStack` | writing a line to the chat |
| 12 | `MeteorAddon` entry point (`"meteor"` entrypoint in `fabric.mod.json`), `onRegisterCategories`, `getPackage`, the `"meteor-client:color"` custom value, `"meteor-client": ">=0.5.8"` in `depends` | `SmartBuilderAddon`, `fabric.mod.json` | being loaded; a Meteor category; the key had to be registered from a second `client` entry because Meteor starts addons too late (UI-1) |
| 13 | `meteordevelopment.meteorclient.gui.WidgetScreen` | `execute/ScreenWords` | naming the screen that paused a build ("Meteor menu") |
| 14 | the mining hook | `mixin/ClientPlayerInteractionManagerMixin` | **already our own mixin** (it only *cites* Meteor's as precedent); `MiningHold` is ours |
| 15 | Meteor's maven repositories + `modImplementation "meteordevelopment:meteor-client"`, the `-PwithBaritone` runtime block + the `babbaj` repository | `build.gradle`, `gradle.properties` (`meteor_version`) | compiling and running |
| 16 | **Baritone** (by reflection, mod ids `baritone` / `baritone-meteor`) | `execute/BaritoneBridge`, `OptionalMods`, `BuildSession.approachOrPlan/baritoneTick/releaseAll/onGameLeft`, `ExecSettings` (`useBaritone`, `baritoneMinDistance`), settings `use-baritone-if-present` and `baritone-min-distance`, `SmartBuilder.environmentLines`, `.sb status`, the dev flags `-PwithBaritone` / `-Pbaritonetest`, the docs | the optional long walk from far away to the build |
| 17 | tests that name Meteor | `PlannerPurityTest`, `UiModelTest` (forbidden-package lists), `BuildLogTest`, `TestProfiles` (comments) | purity checks |
| 18 | docs | `CLAUDE.md`, `UI.md`, `VERSIONS.md`, `MOVEMENT.md`, `PLANNER.md`, `FILTERS.md`, `RESTOCK.md`, `ORIENTATION.md`, `LESSONS.md` | `.sb` commands, "Meteor module", "Meteor's HUD editor", Baritone settings |

Meteor behaviours the code depended on without importing them (found by reading Meteor 0.5.8's source, not by guessing):

* **Tick timing.** Meteor's `TickEvent.Pre` / `Post` are injected at the HEAD / TAIL of `MinecraftClient.tick()`. Fabric's
  `ClientTickEvents.START_CLIENT_TICK` / `END_CLIENT_TICK` are injected at the same two places. The executor still runs before
  `handleInputEvents` and the entity tick, so a click still comes BEFORE the tick's movement packet (the GrimAC "Post" lesson of Stage 4).
* **Packet timing.** Meteor's `PacketEvent.Receive` fires inside `ClientConnection.channelRead0`, on the network thread, BEFORE the packet is handed to the game
  thread (`Acks` uses atomics because of that); `Send` fires at the head of `ClientConnection.send(Packet, PacketCallbacks)`. Fabric API has no packet-level event,
  so these two are our own small mixin on the same two methods (section 2.4).
* **Rotation hold.** Meteor's `Rotations` keeps the LAST requested rotation for `rotationHoldTicks` (4) ticks after the last request. See 2.7.
* **Line / box drawing.** Meteor's `Renderer3D` meshes have `depthTest = false`: outlines show through walls. Kept.

## 2. What replaced each item

### 2.1 Settings - `com.smartbuilder.config`

`SbConfig` (was `SmartBuilderModule`) owns the same 51 settings under the same names, groups, defaults, ranges and slider ranges. Types:
`BoolSetting`, `IntSetting`, `DoubleSetting`, `EnumSetting`, `ColorSetting`, `BlockListSetting`, `StringListSetting` (`config/Setting*.java`, no Minecraft
code except the block list's registry lookup). Stored as JSON in **`<game dir>/config/smartbuilder.json`** (only changed values are written; unknown
or out-of-range values are repaired on load: a broken file never stops the game). A change is saved at once.

Two things that were Meteor's and have no equal outside Meteor, stated honestly:

* The module's **on/off switch** and the `debug-render` setting were two switches for one thing (outlines needed BOTH). They are one now: `debug-render`.
  Its default is **OFF**, because the module was OFF by default - so the default behaviour is unchanged. (The one-time migration sets it from
  "module was on AND debug-render was on".)
* The HUD elements' own settings (`scale`, `style`, `hide-when-no-build`, `missing-items`, `max-rows`, `stack-under-previous`) were per element, edited in
  Meteor's HUD editor. `style`, `hide-when-no-build`, `missing-items` and `max-rows` are ordinary settings in the new **HUD** group (the two
  `hide-when-no-build` of the progress and info panel are one setting); `scale` and `stack-under-previous` are per panel and are edited in the layout mode (2.5).

**One-time migration** (`config/MeteorMigration`): when `config/smartbuilder.json` does not exist yet and `<game dir>/meteor-client/modules.nbt` does, the
values of the module `smart-builder` (and the SmartBuilder HUD elements of `hud.nbt`: anchors, offsets, scale, stack flag, style...) are copied into the new
file, once. The Meteor files are only READ, never changed. After that Meteor's files are ignored. The file `config/smartbuilder.json` records `"migratedFrom"`.

### 2.2 Commands - `/sb ...` (Fabric client commands)

`SmartBuilderCommand`, `FilterCommands`, `SourceCommands` register one Brigadier tree on `ClientCommandManager` (`ClientCommandRegistrationCallback`,
Fabric API `fabric-command-api-v2`): `/sb plan | materials | export | status | left | start [confirm-tnt] | pause | resume | stop | step | gui | ignore ... |
replace ... | source ...`. The subcommands, the arguments, the block-id tab completion and every handler are the same code as before; the replies still go
through `ui/Chat.asReply`. Everything the code says to the player now says `/sb` instead of `.sb`. `CommandOut` replaces Meteor's `Command.info/warning/error`.

### 2.3 Events - `com.smartbuilder.event.Ev`

One place registers with Fabric API once and fans out to listeners that can be added AND removed (a build subscribes while it runs):
`ClientTickEvents.START_CLIENT_TICK` / `END_CLIENT_TICK` (was `TickEvent.Pre/Post`), `WorldRenderEvents.LAST` (was `Render3DEvent`),
`HudRenderCallback` (was `Render2DEvent`), `ClientPlayConnectionEvents.DISCONNECT` (was `GameLeftEvent`).

### 2.4 Packets - `mixin/ClientConnectionMixin`

Two injections on the same methods Meteor used (`send(Packet, PacketCallbacks)` HEAD; `channelRead0` just before `handlePacket`, which also looks into
`BundleS2CPacket`), feeding `Ev.PACKET_SEND` / `Ev.PACKET_RECEIVE`. They only read; they never cancel.

### 2.5 HUD - `ui/hud/*`, our own layer

`HudSystem` draws the three panels on `HudRenderCallback`. Their place is stored in `config/smartbuilder.json` (`"hud"`): per panel an anchor (left /
centre / right x top / centre / bottom), an offset in GUI pixels from that edge, a whole-number scale, and (for the second and third panel) "stack under
the one above". **Edit HUD layout** (a button in SETTINGS > HUD, key-free, click to enter, Esc or Done to leave) shows the three panels with the demo
farm, lets you drag them (snapping to the window edges, to the window's centre lines and to each other, in whole GUI pixels), change a panel's scale,
switch "stack under previous", and **Reset to defaults** (the top-right stack: progress, info, collect list). Default: top right, margin 4 GUI pixels
(Meteor's list of active modules no longer pushes it down; there is no such list).

### 2.6 Drawing in the world - `render/DebugRender`, `render/Boxes`

`WorldRenderEvents.LAST` + a `Tessellator` `BufferBuilder` (`POSITION_COLOR`, lines and quads) drawn with the depth test off, camera-relative like
vanilla's block outline (`WorldRenderer.drawBlockOutline` / `VertexRendering`). Used by the debug outlines (colours and limits unchanged) and by the
builder's standing-spot / click-point / target boxes.

### 2.7 Rotation - `execute/Aim` (no behaviour change; the proof)

Meteor's `Rotations.rotate(yaw, pitch, ...)` stores a request; at the start of `ClientPlayerEntity.sendMovementPackets` it sets the player's yaw / pitch to
the request, and puts them back right after the packets. `Aim` asked for ONE rotation per tick, and always the view the player ALREADY has
(`request(p.getYaw(), p.getPitch())`), so setting the view to itself and back changed nothing: **the movement packet carried the player's own view
before, and it does now** (`ClientPlayerEntity.sendMovementPackets` reads `getYaw()` / `getPitch()`). The class keeps its bookkeeping (which tick requested,
what the previous tick's packet carried) because the click rule needs it; the call into Meteor is simply gone.
The one nuance: Meteor kept the last request for 4 more ticks after the last request ("rotation hold"). That mattered only if the view moved in those
ticks without a request, i.e. the owner's real mouse right after a build was stopped; vanilla (and now we) send the view the player actually has,
which is what a mouse does.

### 2.8 Inventory - `execute/InvMoves`

`select(slot)` sets `PlayerInventory.selectedSlot` and calls the vanilla `ClientPlayerInteractionManager.syncSelectedSlot()` (private; an `@Invoker` in
`ClientPlayerInteractionManagerAccessor`), which sends `UpdateSelectedSlotC2SPacket` only when the slot changed - exactly what Meteor's `swap` did.
`moveToHotbar(from, to)` = two `PICKUP` clicks through `ClientPlayerInteractionManager.clickSlot` on the player's screen handler (slot ids 9-35 main,
36-44 hotbar) and a third to put back what was swapped out - the same three clicks as Meteor's `move().from().toHotbar()`.

### 2.9 Chat - `ui/Chat`

`MinecraftClient.inGameHud.getChatHud().addMessage(Text)` with the same `[SmartBuilder]` prefix and the same colours (grey, yellow, red); the policy
(`chat-messages`: OFF / ERRORS / ALL, replies always) is unchanged.

### 2.10 World-to-screen - removed

This section described `render/Projector` and `ui/world/WorldDisplay` (the floating panel above the schematic). Both were deleted in Stage 8 Part 0 at the owner's
request; nothing projects a world point to the screen any more.

### 2.11 Baritone

Removed completely: `BaritoneBridge`, `OptionalMods`' Baritone half, the two settings, the two `ExecSettings` fields, the approach code in
`BuildSession` (the own walker always walks the way to the build; `APPROACH` logging is unchanged), `-PwithBaritone` / `-Pbaritonetest`, the docs.
A walk of 40+ blocks now always uses the own A* walker, as it already did with the setting off (it was OFF by default).

### 2.12 Build and metadata

* `build.gradle`: no Meteor / babbaj repositories, no Meteor dependency, no Baritone block. New task **`verifyNoMeteor`** (part of `check`, so of `build`,
  and a dependency of `deployToPrism`): reads every class file of the main output AND the remapped jar and fails if any constant-pool string starts a
  class or package of `meteordevelopment` or `baritone` (both `/` and `.` forms), and fails if `fabric.mod.json` / a mixin config mentions Meteor or Baritone.
* `fabric.mod.json`: one `client` entry point (`SmartBuilderClient`), no `meteor` entry point, no `custom` Meteor colour; `depends`: `fabricloader`,
  `fabric-api`, `minecraft`, `java`, `litematica`, `malilib`.
* `gradle.properties`: `meteor_version` removed. `VERSIONS.md`, `CLAUDE.md`, the other docs and a new `README.md` updated.

## 3. Proof of "no behaviour change"

The last run BEFORE the migration (commit `e9656fd`) is the yardstick; its result files are kept in `docs/migration-baseline/` (`*-before.txt`), the runs after it next to them
(`*-after.txt`). `python tools/compare_runs.py <before> <after>` lines every scenario up (ticks, steps, seconds).

| What | Before (last run, 2026-10-04) | After the migration | Verdict |
|---|---|---|---|
| `gradlew build` (compile, all tests, jar checks) | 6 min 35 s | 5 min 49 s (with the 50,000-block performance guard) | same within noise |
| unit tests | all green | 572 run, 0 failures (1 skipped, as before) | pass |
| `runSelftest` (the whole thing: farm in 5 variants, NEW AUTO BREWER, Bone Bottem, restocking, redstone, clearing, relog, watchdog, interface) | 72 min 56 s, 1106 checks PASS, 0 FAIL | **73 min 58 s (+1.4 %), 1105 checks PASS, 0 FAIL** | pass (see below for the one check that did not run) |
| the three acceptance builds, exact | farm 4164 ticks / 235 steps, brewer 2906 / 104, Bone Bottem 18381 / 562 | farm 4112 / 235, brewer 2860 / 104, Bone Bottem 18110 / 562 | **-1.2 %, -1.6 %, -1.5 %; the same step counts**; every block's full state exact |
| all 47 build scenarios together | 65 466 ticks | 65 042 ticks | -0.6 % |
| `runServertest` (Grim) | 51 min 11 s, 603 checks PASS, 0 Grim flags | 53 min 5 s, 602 PASS, **1 FAIL, 13 Grim flags** | **not clean, see "The server run" below** |
| the interface pass (`-Pvisible=true -Pui=shots`), 4 window sizes / GUI scales | - | 173 checks PASS (the new Settings tab and layout mode are driven by real clicks, typing and a drag) | pass |

What differs between the two `runSelftest` runs, and why each is not a change in behaviour:

* **One check fewer (1105 vs 1106).** "relog in the middle of redstone: the HUD shows progress..." is only evaluated when the build happens to be mid-action at one moment; in the
  new run the scenario ran 5 ticks differently and never got there. Run alone, it appears and passes (`-Ponly=relog+redstone`). The renamed checks (`.sb` -> `/sb`, "module info string"
  -> "debug render info") are the same checks.
* **Scenarios that moved more than a few percent.** The two ends are noise or an explained iteration-order effect: "forced descent" -20 %, "pond fully inside" +4.6 %, "two shulker
  boxes" +8.6 %: these small scenarios differ by up to 87 % between two PRE-migration runs of the same code. The one that looked systematic, "owner's farm from two marked chests and a
  shulker box" (233 steps / 0 re-plans in all three old runs, 259 steps / 4 re-plans in both new full runs), was run ALONE on the new code: **193 placed, 40 scaffold broken,
  0 re-plans, 233 steps - the old result exactly.** In both cases the order in which the restocker takes the items out of the shulker box is different (it comes from a `HashMap`
  keyed by `Item`, whose order follows identity hash codes, and those shift with whatever ran before). So the outcome of that scenario depends on a pre-existing iteration order,
  not on the migration. It is recorded as a fragility (LESSONS.md M-13), not changed here: this migration changes no behaviour.
* The log of every run starts with `Litematica ..., MaLiLib ...`: no Meteor, no Baritone.

### The server run (Grim) - what happened, said plainly

The full `runServertest` is NOT a clean pass:

1. **Cold start (3 flags and 1 failed check).** I started the Grim server and the game within the same second. In the first scenario the game had a 453 ms hitch on its very first walking
   tick (the earlier, aborted attempt: 850 ms; the previous full run, with a server that had been up for a while: 37 ms), and at that second Grim flagged `Timer`, `TimerLimit` and one
   `Simulation` and the server set the player back once: the check "downward observer stack: no server position correction" failed. Repeating that scenario against a server that had
   settled for 3 minutes: **PASS, 0 flags, no correction, first-walk hitch 38 ms.**
2. **A burst of tiny `Simulation` flags in Bone Bottem (10 flags at 10:25:28).** The same signature as the one recorded in LESSONS.md as BB-15 / TB-14 (ten flags, offsets .009 falling by about
   x0.91 per tick, no setback): an unexplained intermittent. It happened in a pre-migration run too (`bone-server1`, 10 flags, right after a standing step-up jump), and not in two others.
3. **To see whether it got more frequent, Bone Bottem alone was run twice more on the server:** run 1 **PASS, 0 flags**; run 2 **PASS with 5 `Simulation` flags (offsets .0066 .. .0017)** at the
   end of the build, during a plain walk with no jump. Bone Bottem on the server, before the migration: 1 of 3 runs with flags; after: 2 of 3 (plus the cold start). Over every recorded
   server run, old and new (`run-server-*.out`, `build/*server*.out`), such bursts appear in 4 of the 14 recorded server runs (several of them short). Three runs each cannot tell "the same intermittent" from "slightly more often".
   **What I can say:** nothing that goes on the wire changed except by construction (the rotation call was a no-op, see 2.7); the flags are of the kind that was already there; I found no
   cause and did not change anything to hide it. If you want a firm answer, the way is the old commit (`e9656fd`) in a second checkout, Bone Bottem on the server five or six times each,
   which is a few hours.

### Checks specific to the migration

* **The gate.** `gradlew build` fails when any class (game classes AND the dev harness), the release jar, `fabric.mod.json` or a mixin config mentions `meteordevelopment` or `baritone`
  (task `verifyNoMeteor`). It failed once for real (an unused `baritoneForLongWalks` field of `MovementProfile`, removed) and once on purpose (a planted class, then removed).
* **Production names.** The new mixins in the release jar carry the game's production (intermediary) names inside their annotations (`method_10752` = `ClientConnection.send`,
  `method_10770` = `channelRead0`, `method_10759` = `handlePacket`, `method_18096` = `MinecraftClient.disconnect`, `field_1687` = `world`, `method_2911` = `syncSelectedSlot`), as the
  old jar's mixin had: Loom remaps them inside the class files, there is no refmap file (checked in both jars).
* **Your real Meteor files** (a COPY of `meteor-client\modules.nbt` / `hud.nbt` and `smartbuilder\ui.properties`; the originals were never touched) go through the migration: your
  `smart-builder` module had nothing but defaults (module off), so `config/smartbuilder.json` will say `"migratedFrom": "meteor-client/modules.nbt"` and nothing else; your HUD file holds
  the first interface version's single panel at the top left, which the old code would have replaced by the new stack at the next start - so the default stack (top right) it is.
  This check found that Meteor writes its files as PLAIN NBT, not gzip: the reader accepts both now (and the tests write the real format).
* **Rotation / Baritone / Meteor-only behaviour.** Nothing is left to compare: the walk-to-the-build of 40+ blocks was Baritone only when the setting was on (it was off); it is the own walker
  now, as before.

## 4. Starting with Meteor ABSENT and PRESENT

* **Absent** is every dev run: the game starts with Fabric API, Litematica, MaLiLib and SmartBuilder only (its startup lines: `Litematica 0.19.61, MaLiLib 0.21.10`; no `meteor-client` among the 57 loaded mods, Fabric API's modules counted), the small scenario (253 checks), the full self-test, the interface pass and the server runs all went through it.
* **Present:** `gradlew runSelftest -PextraMod=<copy of your Meteor-Client-Mod-Fabric-1.21.1.jar> -Ponly=observer`: 58 mods loaded (`meteor-client 0.5.8` and `smartbuilder 0.1.0` among them), both
  initialised, **253 checks PASS, 0 FAIL**, SmartBuilder's key (J) has no clash, no mixin conflict. The only warning in the log is Meteor's own: its Baritone mixin target is missing (there is no
  Baritone in the dev game).
* **What this is not:** your Prism instance with its other mods (Meteor and its six addons, Baritone, Xaero, ...). I cannot start Prism from here. The dev game is the same Minecraft 1.21.1,
  Fabric Loader 0.19.2, Fabric API 0.116.12, Litematica 0.19.61, MaLiLib 0.21.10, so the first start in Prism is the last check - steps below.
* `deployToPrism`, dry run against a scratch folder with decoys: it removed only the old `smartbuilder-0.0.9.jar`, left `Meteor-Client-Mod-Fabric-1.21.1.jar`, `smart-printer-addon-1.0.0.jar` and
  another mod untouched, copied only `smartbuilder-0.1.0.jar`, and printed that Meteor can stay or go.

## 5. For the owner (Windows, PowerShell, in `D:\Tools\lipriv2`)

1. Close Minecraft completely (and the Prism instance window).
2. Turn Meteor off if you want to see SmartBuilder alone: in Prism open the 1.21.1 instance > **Mods** and untick `Meteor-Client-Mod-Fabric-1.21.1.jar` (and the Meteor addons and Baritone if you like;
   unticking renames them to `.disabled`, nothing is deleted). You can also leave everything as it is: SmartBuilder works with and without Meteor. Also disable `smart-printer-addon-1.0.0.jar` while testing
   (two builders at once can conflict).
3. Install:
   ```powershell
   .\gradlew.bat deployToPrism
   ```
   (about 6 minutes the first time; it deletes only the old `smartbuilder*.jar` in the mods folder and copies the new one.)
4. Launch the 1.21.1 instance. In `logs\latest.log` the lines `Initializing SmartBuilder 0.1.0` and `SmartBuilder loaded: command '/sb' registered, key J opens the screen.` are the proof it started.
5. In a world: press **J** (SmartBuilder screen), open the **Settings** tab, change something (for example a switch), close the screen and look at `config\smartbuilder.json` in the instance's
   `minecraft` folder: it holds exactly what you changed (and `"migratedFrom": "meteor-client/modules.nbt"` the first time).
6. Type `/sb` in the chat (a slash, not a dot): the help; `/sb status`, `/sb plan`, `/sb materials` with a Litematica placement loaded; press Tab after `/sb ignore add cob` to see block ids complete.
7. Settings > **Edit HUD layout**: drag a panel somewhere else, press Smaller / Bigger, **Reset**, **Done** (or Esc). Close and reopen the game: the layout stays.
8. A real build: `/sb start` on a small schematic. If anything looks wrong, send `smartbuilder\logs\build-<time>.log` and `logs\latest.log`.
