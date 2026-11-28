# VERSIONS.md — dependency versions and where each came from

**Since 2026-10-04 SmartBuilder is a standalone Fabric mod: it needs only Fabric API + Litematica + MaLiLib** (MIGRATION.md). Meteor Client and Baritone are no
longer dependencies, compile-time or run-time; the rows and sections that described them are removed or marked as history below. The owner's game may still
contain both jars - SmartBuilder does not use them.

Source of truth: the owner's Prism instance. Read on 2026-09-20, read-only, from
`%APPDATA%\PrismLauncher\instances\1.21.1\minecraft\mods` (each jar's `fabric.mod.json`)
and `...\instances\1.21.1\mmc-pack.json` (loader), cross-checked with `minecraft\logs\latest.log`.

## What the game runs (from the owner's instance)

| Component | Version | Source |
|---|---|---|
| Minecraft | 1.21.1 | mmc-pack.json (`net.minecraft`) |
| Intermediary mappings | 1.21.1 | mmc-pack.json |
| Fabric Loader | 0.19.2 | mmc-pack.json (`net.fabricmc.fabric-loader`), latest.log ("Fabric Loader 0.19.2") |
| Fabric API | 0.116.12+1.21.1 | `fabric-api-0.116.12+1.21.1.jar` → fabric.mod.json id `fabric-api` |
| Litematica | 0.19.61 | `litematica-fabric-1.21-0.19.61.jar` → id `litematica` (needs malilib >= 0.21.10) |
| MaLiLib | 0.21.10 | `malilib-fabric-1.21-0.21.10.jar` → id `malilib` |
| Java | Temurin 21.0.12.1 | `java -version`; `C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot` (JAVA_HOME not set, `java` on PATH) |
| Git | 2.55.0 | `git --version`, `C:\Program Files\Git\cmd\git.exe` |

## What the project builds against (`gradle.properties` / `build.gradle`)

| Component | Version | How it is obtained | Verified |
|---|---|---|---|
| Fabric Loader | 0.19.2 | maven.fabricmc.net | same as the game |
| Fabric API | 0.116.12+1.21.1 | maven.fabricmc.net | jar **byte-identical** (SHA-256) to the owner's jar |
| Litematica | 0.19.61 | Modrinth Maven `maven.modrinth:litematica:o7i8oi1Z` (`o7i8oi1Z` = Modrinth version id of "Litematica 1.21.1-0.19.61") | jar **byte-identical** (SHA-256, 1,642,590 bytes) to the owner's jar |
| MaLiLib | 0.21.10 | Modrinth Maven `maven.modrinth:malilib:C99LEy6r` (version id of "MaLiLib 1.21.1-0.21.10") | jar **byte-identical** (SHA-256, 1,411,200 bytes) to the owner's jar |
| Yarn mappings | 1.21.1+build.3 | maven.fabricmc.net. Not in the instance (mods there use intermediary names). The value the project has always used (it came from the Meteor addon template when the project started; nothing of that template is used any more). | exists on the Fabric Maven |
| Fabric Loom | 1.14.10 | Fabric Maven. Loom **refuses a mod built with a newer Loom** ("Mod was built with a newer version of Loom (1.14.10)"), and the owner's Litematica jar was built with Loom 1.14.10. So 1.14.10 is the minimum. | build passes |
| Gradle | 9.2.0 | services.gradle.org. Loom 1.14 was itself built with Gradle 9.2.0. | build passes |
| JUnit | 5.10.2 (+ `fabric-loader-junit` 0.19.2) | Maven Central / Fabric Maven; tests only | tests pass |

No local jars are needed: nothing had to be copied into `libs\`. The dev game is started by `gradlew runSelftest` / `runServertest` with Fabric API + Litematica + MaLiLib + SmartBuilder and nothing else (`-PextraMod=<jar>` puts ONE more mod jar on its runtime classpath for the coexistence check, MIGRATION.md section 4).

## Where the source code of the dependencies was read (for API citations)

| Mod | Repository / ref | Why this one |
|---|---|---|
| Litematica 0.19.61 | https://github.com/sakura-ryoko/litematica, branch `LTS/1.21` (`gradle.properties` says `mod_version = 0.19.61`, `malilib_version = 0.21.10`, commit `3d65fae`) | The public masa repo's 1.21.1 branch is only at 0.19.50; the 1.21.1 releases (0.19.5x–0.19.61) are maintained by sakura-ryoko (Modrinth project source_url). The owner's jar is byte-identical to the file Modrinth serves for that version. |
| MaLiLib 0.21.10 | https://github.com/sakura-ryoko/malilib, branch `LTS/1.21` (`mod_version = 0.21.10`, commit `180a054`) | same |
| Fabric API 0.116.12+1.21.1 | the `-sources.jar` files of its modules in the Gradle cache (`fabric-rendering-v1` 5.0.5, `fabric-command-api-v2` 2.2.28, `fabric-networking-api-v1` 4.2.2, ...) | the migration read `WorldRenderEvents` (`LAST`: the model-view matrix is already the camera view, `positionMatrix()` / `projectionMatrix()`), `HudRenderCallback`, `ClientCommandRegistrationCallback`, `ClientCommandManager`, `ClientCommandInternals.executeCommand` (what `sendChatCommand` hands a `/sb` line to) and `ClientPlayConnectionEvents.DISCONNECT` (fires at connection close: too late for us, see `MinecraftClientMixin`) there |
| Minecraft 1.21.1 (Yarn 1.21.1+build.3) | the Yarn-named sources jar Loom generates in `.gradle/loom-cache/minecraftMaven/...-sources.jar` | Stage 3 read `ClientPlayerInteractionManager` (interactBlock, attackBlock, updateBlockBreakingProgress, cancelBlockBreaking), `MinecraftClient.handleBlockBreaking`, `Entity.raycast`, `ClientPlayerEntity.isSneaking`, `PendingUpdateManager`, `HopperBlock` shapes, `GameRenderer.render` (pause on lost focus) there |

Stage 3 used a few Meteor 0.5.8 APIs (history; all replaced in the 2026-10-04 migration, MIGRATION.md section 2: rotation requests, inventory swaps, chat helpers, the
HUD system, packet / game-left / tick / 3D-render events). Litematica: `SchematicPlacementManager.setSelectedSchematicPlacement` and `getAllSchematicsPlacements`
(self-test only).

## Other jars in the owner's mods folder that are NOT ours (never touch)
Everything except a `smartbuilder*.jar`. In particular `smart-printer-addon-1.0.0.jar` (id `smart-printer-addon`, entrypoint `com.printer.PrinterAddon`) is the earlier printer addon (post-mortem in LESSONS.md). It is loaded in the owner's game and also reads Litematica placements: test SmartBuilder with it disabled.

## Stage 4 additions (walking, test server)

### What the local test server runs (`testserver\setup.ps1`, exact values also in `testserver\versions.txt`)

| Component | Version | Where it came from |
|---|---|---|
| Paper | 1.21.1, build 133 (`paper-1.21.1-133.jar`, channel STABLE, built 2025-03-28) | PaperMC Fill v3 API `https://fill.papermc.io/v3/projects/paper/versions/1.21.1/builds` (newest STABLE build of 1.21.1); download `https://fill-data.papermc.io/v1/objects/39bd8c00b9e18de91dcabd3cc3dcfa5328685a53b7187a2f63280c22e2d287b9/paper-1.21.1-133.jar`, 49,394,394 bytes, SHA-256 `39bd8c00b9e18de91dcabd3cc3dcfa5328685a53b7187a2f63280c22e2d287b9` (the script checks it) |
| GrimAC | 2.3.73 (`grimac-bukkit-2.3.73.jar`, release, published 2026-03-09) | Modrinth API `https://api.modrinth.com/v2/project/grimac/version` (project `LJNGWSvH`, version id `1FIGlM6Q`); download `https://cdn.modrinth.com/data/LJNGWSvH/versions/1FIGlM6Q/grimac-bukkit-2.3.73.jar`, 10,578,230 bytes, SHA-512 `bf9be1194eb45afe1dec6bd8e98d078dacf41539025c8aabe24d31337cbea86625774e30842568b47f34ca174472c724c7876cc30793945e7408b03609672655` (the script checks it) |
| Java for the server | the same Temurin 21 as the project | `java -version` |

GrimAC is used only as a CHECKER: `testserver\grim-config\punishments.yml` contains no kick / ban / setback commands and lowers every
threshold to 1 flag, so each thing a vanilla client cannot do is printed as `Grim » <player> failed <Check> (xN)` in the server console.
The Grim configuration keys were read from the jar's own default `config.yml` / `punishments.yml` (2.3.73).

### Baritone (history)

Stage 4 had an optional Baritone bridge for the long approach walk (reflection only). It was removed in the migration of 2026-10-04: the own walker does all walking.

### Minecraft 1.21.1 classes read for the movement model (Yarn 1.21.1+build.3 sources, Loom cache)

`LivingEntity` (`travel`, `jump`, `applyMovementInput`, `tickMovement`), `Entity` (`move`, `adjustMovementForSneaking`, `updateVelocity`),
`ClientPlayerEntity` (`tickMovement`: sneak / sprint / double-tap sprint, `sendMovementPackets`), `net.minecraft.client.input.KeyboardInput`,
`net.minecraft.client.option.KeyBinding` and `StickyKeyBinding` (toggle sneak / sprint), `GameOptions` (`autoJump`), `PlayerEntity` (reach
attribute `block_interaction_range` = 4.5, `adjustMovementForSneaking` / `clipAtLedge`), `ChestBlock.getPlacementState` (sneak-merge rule), `ObserverBlock`,
`ItemEntity` and `PlayerEntity.tickMovement` (the pickup box is the hitbox grown by 1.0 / 0.5 / 1.0), `LivingEntity.handleFallDamage` /
`computeFallDamage` (no damage up to a 3 block fall).

## Bundled primitive collections (building performance, 2026-10-30)

Fluid simulation uses Minecraft's existing Fastutil **8.5.12**, not a new mod dependency.
Source: the resolved Minecraft runtime library at
`~/.gradle/caches/modules-2/files-2.1/it.unimi.dsi/fastutil/8.5.12`;
`javap` verified `Long2IntOpenHashMap`, `LongOpenHashSet` and `IntArrayFIFOQueue` before use.
Primitive coordinates and a primitive FIFO preserve the flow rules while avoiding
boxed coordinates and one array per queued cell. The 113-cell allocation regression
measured 24,659 bytes before and 8,272 after; all four real schematic planner tests passed.

## Interface (visual work, Part 1) - what it uses and where each thing was read

| What | Where it comes from / was read |
|---|---|
| Font | None added: the game's own font (the vanilla bitmap font, 8 px, one bold weight) - a flat tool that looks like the game has no reason to ship a font. An earlier version used a custom font; it is gone together with its files and licence. |
| Drawing | Minecraft 1.21.1 (Yarn sources in the Loom cache): `DrawContext` (`fill`, `drawText`, `getMatrices`, `drawItemWithoutEntity`, `enableScissor` / `disableScissor` + `draw()` to flush), `Screen` (`render`, `keyPressed`, `mouseClicked`, `mouseScrolled`, `shouldPause`), `ScreenshotRecorder.takeScreenshot` (dev). Nothing custom is rendered: only flat fills, vanilla text and vanilla item icons. |
| HUD | Our own `ui/hud/HudStack`, drawn on Fabric API's `HudRenderCallback` (the end of `InGameHud.render`) in RAW window pixels: `render/RawGui` swaps in `new Matrix4f().setOrtho(0, framebufferWidth, framebufferHeight, 0, 1000, 21000)` and puts back the GUI one that `GameRenderer.render` builds (read there). |
| Key | Fabric API `KeyBindingHelper.registerKeyBinding`, registered from the Fabric `client` entry point (`SmartBuilderClient`, the first thing it does): Fabric's registry refuses a key once `GameOptions` exists ("GameOptions has already been initialised" - found by the first run, when the key was registered later). Default **J**: B clashes with Xaero's Minimap "New Waypoint" in the owner's game (read with `javap` from `xaerominimap-fabric-1.21.1-25.3.12.jar`, `MinimapKeyMappings`); the other keys of the owner's mods read the same way: Xaero minimap B U Z KP+, Xaero world map M ] RShift, Simple Voice Chat M N H V G Caps. |
| Sounds | `PositionedSoundInstance.master(SoundEvent, pitch, volume)`, `SoundEvents.UI_BUTTON_CLICK`, `BLOCK_NOTE_BLOCK_CHIME`, `BLOCK_NOTE_BLOCK_BASS` (vanilla, quiet). |

## Standalone migration (2026-10-04) - what the replacements use and where each was read

| What | Where it comes from / was read |
|---|---|
| Events | Fabric API `ClientTickEvents.START_CLIENT_TICK` / `END_CLIENT_TICK` (injected at the head / return of `MinecraftClient.tick`), `WorldRenderEvents.LAST`, `HudRenderCallback`, `ClientLifecycleEvents.CLIENT_STOPPING`; `event/Ev.java` fans them out to removable listeners. |
| Packets | Our `mixin/ClientConnectionMixin` on `ClientConnection.send(Packet, PacketCallbacks)` (head) and `channelRead0` (before `handlePacket`), read in the Yarn sources; `mixin/MinecraftClientMixin` on `MinecraftClient.disconnect(Screen, boolean)` (head, world loaded). |
| Commands | Fabric API `fabric-command-api-v2`: `ClientCommandRegistrationCallback`, `ClientCommandManager.literal`, `FabricClientCommandSource`; a typed `/sb` line reaches the dispatcher through `ClientPlayNetworkHandler.sendChatCommand` (Fabric's own mixin). |
| Boxes in the world | `Tessellator.begin(DrawMode.QUADS / DEBUG_LINES, VertexFormats.POSITION_COLOR)`, `BufferRenderer.drawWithGlobalProgram`, `GameRenderer::getPositionColorProgram`, `RenderSystem` blend / cull / depth calls (`render/Boxes`); vertices camera-relative like `WorldRenderer.drawBlockOutline`. |
| Inventory | `PlayerInventory.selectedSlot`, the private `ClientPlayerInteractionManager.syncSelectedSlot()` (a Mixin `@Invoker`), `ClientPlayerInteractionManager.clickSlot` with `SlotActionType.PICKUP`, `PlayerScreenHandler` slot ids (`execute/InvMoves`). |
| Rotation | `ClientPlayerEntity.sendMovementPackets` reads `getYaw()` / `getPitch()` (nothing to request: MIGRATION.md section 2.7). |
| Chat | `InGameHud.getChatHud().addMessage(Text)`. |
| Old settings | `NbtIo.readCompressed(Path, NbtSizeTracker)` (gzip NBT) on Meteor 0.5.8's `modules.nbt` / `hud.nbt`; their layout was read in Meteor's source (read-only; nothing of it is copied). |
| Config file | Gson (shipped with Minecraft): `config/smartbuilder.json`. |
