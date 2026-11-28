# UI.md - the SmartBuilder interface: look, rules and how to add to it

Interface Part 2 adds Tweaks, Problems and Presets; the A+B design rules below still apply.

Every screen, HUD panel and toast of SmartBuilder follows the rules below. **Read this file before writing any interface code** (Part 2 and
Part 3 of the interface work, and every later prompt that adds a tab, a widget or a notice). The rules are the written form of `ui/draw/Pal.java`,
`ui/draw/Px.java`, `ui/core/Layouts.java` and the widgets in `ui/widgets/`: change them together or not at all.

The interface only LOOKS and CLICKS. It never changes what the builder does: it reads `UiModel` (a picture of the placement, the world, the
inventory, the marked chests and the running `BuildSession`) and calls the same functions the `/sb` commands call. The one call into a running build is
"pause while the screen is open, resume when it closes" (`BuildSession.pauseForMenu / resumeAfterMenu`).

## 0. How we got here (do not repeat it)

The first version was a dark translucent glass design (blur, gradients, rounded cards, soft shadows, a custom font, a progress ring). The owner watched it run
and called it generic "AI slop". It was thrown away completely. Three honest directions were drawn as real in-game screenshots (A Minecraft-native refined,
B flat modern client, C technical tool; `docs/screenshots/directions/`); the owner chose **a mix of A and B**, and this file describes that. The list of
things that made the first version look generated is the list of things this design must never contain (section 1).

**Removed on 2026-10-05 (Stage 8, Part 0):** the in-world panel that floated above the schematic (`ui/world/WorldDisplay`, `render/Projector`, the settings
`world-display`, `-height`, `-distance`, `-size`, its screenshots and tests). The owner does not want anything floating over the build. Do not bring it back; the HUD
stack, the collect list and the toasts are the information on the screen. Old `smartbuilder.json` files that still carry the four settings load without errors
(unknown keys are skipped) and lose the keys on the next save (`SettingsContractTest`).

## 1. The look

A flat, dark panel that looks like it belongs in the game: **the vanilla font**, vanilla item slots, a framed notched progress bar like the experience bar,
a black outer edge like the game's own windows. From B: flat fills, a sidebar of tabs, one confident accent, big numbers for the three things that matter.

Never, anywhere: blur, glass/translucent panels, glow, neon, gradients, drop shadows (the vanilla one-pixel text shadow is allowed and only used where the
game itself uses it), emoji, decorative icons, rounded corners, a custom font, "card soup" (a box around every group: groups are separated by spacing and
alignment, a hairline under a section title is the most that is allowed).

Rules that hold on every screen:

1. **Two text sizes plus bold.** 1x (the vanilla 8 px font) and 2x (exactly twice, only for the three big numbers of the Dashboard). Bold is the vanilla bold.
2. **Numbers** are right-aligned in columns of **equal-width digits** (`Px.num`, `Px.numWidth`): a column of counts lines up digit under digit.
3. **One accent** (the experience-bar lime by default; module setting `accent-color`) only for the progress bar and the one primary button of a page. Never
   for text, borders or decoration.
4. **Green / yellow / red only mean** *enough in the inventory* / *in a shulker box you carry or a chest (the builder fetches it)* / *missing everywhere*. Nothing
   else is ever those colours (a problem toast has a red stripe because it IS a problem, a finished toast / the ticks of the collect list are green because
   they ARE "enough": the allowed uses beyond items).
5. **Everything on the pixel grid**: all positions and sizes are integers in GUI pixels; the HUD and the toasts are drawn at a whole multiple of the GUI
   scale (`Px.scaled(k)`), so an edge is never half a pixel and the text is never blurry.
6. **Real content only**: screenshots and the HUD editor preview use the owner's real farm (`ui/model/Demo`), never "Lorem ipsum" or "Item 1".
7. **Readable at a glance**: progress, time left and what is missing are the first things the eye finds on the Dashboard and in the HUD.

## 2. Tokens (use these, never a bare colour or number)

| Token | Value | Where |
|---|---|---|
| Surfaces | `BLACK` outer edge, `EDGE 2E2E33` inner edge, `BG 121214` page, `SIDE 0B0B0C` sidebar, `SEL 1A1A1E` selected tab / hover, `LINE 26262B` hairlines, `TRACK 222226` | `Pal` |
| Veil over the game | `0x78000000` flat (no blur) | `Pal.VEIL` |
| Text | `TXT E6E6EA`, `DIM 8B8B94` (secondary), `DIM2 5E5E66` (hints, disabled) | `Pal` |
| Status | `GOOD 4CB782`, `WARN E0B341`, `BAD E5534B` | `Pal` |
| Accent | `Pal.accent()` (default `80FF20`), `accentHover()`, `ON_ACCENT` for text on it | `Pal` |
| Controls | `BTN_LINE`, `BTN_LINE_HOVER`, `BTN_HOVER`, `SLOT_IN`, `SLOT_LIGHT` | `Pal` |
| Panel | at most 416 x 264 GUI pixels, 4 px margin to the window; edges 2 px; sidebar 88 px; padding 12 px (8 px when the tabs are a strip) | `Layouts` |
| Rows | key/value line 11 px, table row 20 px, event line 9 px, button 14 px, slot 18 px, gap 6 px | `Layouts` |

## 3. Widgets (`ui/widgets/`)

Small classes that remember only their own animation; build ONE instance per thing on screen and call `render` every frame. All draw through `Px`.

| Widget | Notes |
|---|---|
| `Btn` | flat 1 px outline, a lighter outline on hover; **primary** = filled with the accent (one per page); disabled = dim; `tip` text shows a tooltip |
| `Bar` | the framed notched progress bar (like the experience bar: segments every tenth); the fill glides to each new value |
| `Slots` | the game's own 18 px inventory slot (dark inset, light edge) with the item icon and a count; tint red = missing, yellow = in a chest |
| `Scroll` | wheel + thin draggable bar (in a 6 px lane the numbers stay out of: `Layouts.SCROLL_LANE`); rows are laid out at `view.y - offset` and clipped; `Scroll.visible(box, view)`. The Materials grid, the marked chests AND the Dashboard's "Short on" table use it - a list is never cut to "+8 more" |
| `Field` | the search box (placeholder, caret, Esc/click-away to leave) |
| `Tip` | flat tooltip with a 1 px outline, after 0.3 s, always inside the window; a newline in its text starts a new line |
| `UiInput` | the mouse (GUI pixels, exact), clicks (`takeClick(box)` so a click is used once), scroll, typed characters of the frame |

## 4. Drawing: `Px`

`Px` wraps a `DrawContext` and works only in integer GUI pixels: `fill`, `border`, `clip` / `unclip`, `text` / `bold` / `textRight` / `boldRight` / `text2x`,
`num` / `numLeft` / `numWidth`, `fit` (ellipsis, at a word where it can), `wrap` (word wrap, newlines respected), `item`, `itemCount`, `alpha`,
`scaled(k)` / `endScaled()` (draw at k real pixels per pixel), `raise(z)` / `lower()`, `flush()`.

* **Depth**: everything shares one depth buffer; each pass that draws on the game view starts above the one before (HUD 0, tooltips 400,
  toasts 600). Text and items sit above the shapes of the same pass. Items draw 150 units higher; counts are raised 200 more.
* **Clipping**: `unclip` flushes the buffered drawing BEFORE disabling the scissor (otherwise the last text escapes the clip: LESSONS UI-4).
* **2x text** is drawn with a translate then a scale, so it starts on exactly the requested pixel, odd or even.

## 5. Layouts and scaling (`ui/core/Layouts.java`, pure Java, unit-tested)

* **The panel** (`Layouts.fit(guiW, guiH)`): at most 416 x 264, shrinks to fit the window, centred on an even pixel. At 330 pixels wide or more the tabs are a
  **sidebar** (88 px) on the left; narrower, a **strip** along the top (short names when the full ones do not fit). `Fit.content()` is the page area; its origin
  is always even (so the 2x text lands on whole GUI pixels).
* **The "Short on" table** (`Layouts.table(w)`): Need / Have / **Shulker** / Chest (four columns from 250 px; narrower: Need / Have / Stored = shulker + chest together;
  narrower still: Need / Have), each a column of equal-width digits, the last one 6 px short of the right edge for the scroll bar. Shulker = items inside shulker boxes
  the owner CARRIES, read from the item stacks' container data (the same count as everywhere: `materials/MaterialStock`). A "Show on HUD" button sits in the header row
  after the "Short on" label (`Layouts.collectButton`: only when it fits before the first column label); the Materials tab has the same button beside "Mark looked-at chest".
* **Dashboard** (`Layouts.dashboard(w, h, wantedLines)`): the rows in order of importance - header, three big numbers, the bar, one "what it is doing" line,
  the buttons - and then, as height allows: the subtitle, the "short on" table (1, 2, 3... rows), the second and third "doing" lines, the event lines. A row is
  only added when every more important one is in, so **more room never takes anything away** (a unit test walks every height).
* **Materials** (`Layouts.materials(w, h)`): search + sort, the mark button, the colour legend, the grid (takes what is left, in a recessed frame), the marked
  chests list (loses rows, then goes, before the grid shrinks), the scaffold line.
* `UiLayoutTest` checks every window from 854x480 to 3840x2160 at every GUI scale the game offers (and two beyond): the panel is on screen, nothing overlaps,
  nothing is outside its page. A feature that does not fit is dropped; it is never drawn on top of another.
* **HUD and toasts** are drawn on raw window pixels at `k` = GUI scale x the element's own whole-number scale.

## 6. Motion

`Smooth` is the only animation primitive: exponential smoothing with a half-life, so it looks the same at 30 and 240 fps and never overshoots. **Subtle and
short: 100-150 ms ease-out, only on opening, hover and a progress change** (half-life 0.035 s = 95 % there after 0.15 s). Nothing else moves: no spinners, no
pulsing, no sweeping lights, no sliding tabs. A step is capped at 0.1 s (`UiClock.step`) so a hitch cannot make an animation jump.

## 7. Where things are drawn

| Thing | Class | Notes |
|---|---|---|
| The screen | `SmartBuilderScreen` | flat veil over the game, the panel, sidebar (tabs, and at its bottom the hint "J or Esc closes" / "the build is paused while this is open"); opens with the key from Controls (category "SmartBuilder", default **J**: B is taken by Xaero's Minimap), or `/sb gui` |
| Dashboard | `DashboardTab` | state-dependent buttons: Start / Pause + Stop / Resume + Stop / Try again + Stop / Build again |
| Materials | `MaterialsTab` | grid of slots, search, 3 sorts, "Mark looked-at chest as source", the marked chests with a remove x each, the scaffold line |
| Settings | `SettingsTab` (+ `HudLayoutMode`) | every setting of `SbConfig` in sections (General, Filters, Debug render, Planner, Clearing, Build, Restocking, Interface, HUD) as flat rows: label left (brighter when not at the default), control right - a switch (On / Off), a slider with a value box (click the value to type; the slider covers the usual range, the typed value the whole allowed one), a drop-down for a choice, a swatch with "#RRGGBB", a button that opens a list page (block lists and replace rules: entries with a remove x, an add box, matching block ids to click). The tooltip says what a setting does and its default; right-click puts one setting back; search box; "Reset all" (two clicks); footer button **Edit HUD layout**. Saved in `config/smartbuilder.json` (`SbConfig`) when it changes and when the screen closes |
| Tweaks | `TweaksTab` / `TweakEditor` | raw schematic block types with icons/counts, searchable icon picker, labelled replacement warnings, wood/colour palette previews, ignore categories and per-block Skip/Keep, inclusive X/Y/Z selection sliders (Y = layer range), Undo and Reset. Writes existing per-schematic filters; an active build must be stopped before editing. |
| Problems | `ProblemsTab` | session manual steps, fluid/redstone refusals, stuck/given-up blocks and missing materials from the shared stock count. Show me draws a temporary beam/outline; Copy coords uses the clipboard; Confirm seal calls the existing approval action. |
| Presets | `PresetsTab` / `Presets` | Safe server restores default verification/server timing; Fast single-player selects 5-tick verification; Quiet disables sounds/toasts; save/load numbered owner presets containing settings and HUD layout. Active builds must be stopped first. |
| History | `PlaceholderTab` | named, "coming soon", one honest sentence about what will be there |
| HUD stack | `HudStack` (drawn on Fabric API's `HudRenderCallback`, on raw window pixels via `render/RawGui`) | three flat panels of one width (156 GUI px): PROGRESS, INFO, COLLECT LIST; **top right by default**, one under the other with one gap and one shared edge (`HudLayout.follow`). Their place is `ui/core/HudPlacements` (anchor, offset in GUI px, whole-number scale 1-4, shown, "stack under previous"), kept in `config/smartbuilder.json` and edited in **Settings > Edit HUD layout** (`HudLayoutMode`: drag, snap to the window edges / centre lines / the other panels, arrow keys nudge, Smaller / Bigger, Stacked, Shown, Reset, Done). Settings: `hud-style` (MINIMAL / DETAILED), `hud-hide-when-no-build`, `hud-missing-items`, `hud-collect-rows`. The panels read only the model |
| Progress panel | `BuildHud` | name, %, bar, blocks, time left (or "paused") |
| Info panel | `InfoHud` + `model/InfoText` | what it does / why it waits / what it did last ("Game menu open" + "Was: placing Observer"), then the items it is short of (left out while the collect list is on the screen: a fact is said once) |
| Collect list | `CollectHud` + `core/CollectList` | "Show on HUD" / key **K**: the items short EVERYWHERE (not in the inventory, not in a shulker box carried, not in a known chest) with icon, name, how many; follows the live count, ticks items off (a 7 x 6 pixel tick drawn from pixels), says so with a toast and hides itself 2.5 s after the last one |
| Toasts | `UiHooks` + `ToastView` (the HUD pass) | top right BELOW the HUD stack, or beside it (on its left) when less than 56 GUI px are left under it (`HudLayout.toastSpot`; gliding when the stack moves), at most 3, newest on top, a coloured stripe at the left, up to 3 lines of detail in whole words, 4 s; also drawn above the SmartBuilder screen |
| Sounds | `UiHooks` | vanilla button click, note-block chime (finished), bass (problem); quiet; module settings `sounds`, `sound-volume` |

## 8. Adding to the interface

* **A tab:** write a `ScreenTab` (it gets `Px, UiInput, content Box, Tip`), add its name to `TABS` in `SmartBuilderScreen`; replace a `PlaceholderTab`. Put its
  row arithmetic in `Layouts` (pure Java) with a test in `UiLayoutTest`.
* **A notice:** `UiEvents.post(Toast.Kind.X, "plain words")` - it becomes a toast, a line in the Dashboard's event list and (start / finish / problem) a quiet
  sound. Write for a player with no technical knowledge: no class names, no codes, say what happened and what to do (`UiBridge.friendly`). **A chat line** goes through
  `ui/Chat` only (`Chat.say` also puts it in the events list, `Chat.chatOnly` when a toast already told it): by default NOTHING is written to the chat (module setting
  `chat-messages`: OFF / ERRORS / ALL); the answer to a typed command (`Chat.asReply`) is always written.
* **Words (the 2026-10-03 rules):** never a class name or a code - a screen that paused the build is named with `execute/ScreenWords` ("game menu open", "inventory open",
  "SmartBuilder menu open", matched with `instanceof`, because the owner's game has intermediary class names); **a fact is said once** - the state word ("Paused") belongs
  to the progress panel and the Dashboard header, so the info panel / Dashboard say the REASON and the last real action, never "Doing: Paused"; a toast's detail is written
  to fit 3 lines (about 85 characters) and the events list wraps an event to whole lines or leaves it out - it is never cut in the middle of a sentence.
* **A number on the screen:** add it to `BuildView` / `UiModel`; a widget never reads the session or the world itself.
* **A setting:** add it to `config/SbConfig` (a group, a name, a default, a range, one sentence of description: the SETTINGS tab shows it by itself, and `SettingsContractTest` lists the names) and read it through `UiConfig` (or `SbConfig.get().x.get()`); the "Interface" and "HUD" groups hold the interface ones.
* **Something on the HUD:** a panel is a `HudPlacements.Id` plus a case in `HudStack.contentFor`; where it sits is `HudPlacements` and the layout mode edits it with no further code.
* Every feature must also be usable by clicks; the `/sb` commands keep working.

Stage 8 fluid approval uses the Dashboard's primary button: **Confirm seal** (or **Seal** in a narrow window). While approval is pending, the table becomes a scrollable **Outside seal** list with every proposed coordinate and block type from `UiModel.sealCells()`; hovering one row shows its full text. The paused reason also names the proposal. The button calls the same action as `/sb seal confirm`; Resume does not approve permanent blocks. The `seal-fluid-leaks-outside-the-build` setting defaults to ASK, with OFF and AUTO alternatives. Pending seal data is read with the model snapshot, never by querying the world during drawing.

## 9. Performance rules

* HUD + toasts together must stay under **1 ms per frame** (`FrameCost`; `-Pui=farm` measures it during the real farm build). No per-frame
  file or registry access, no `String.format` in a hot path.
* The farm performance probe keeps the owner's **60 FPS** limit. Its direct draw meter measures UI cost; capped on/off FPS is only a sanity check. Never uncap the game for this measurement.
  October 19 probe: farm153/153 exact; HUD0.412ms +toasts0.185ms average per frame,58-59FPS across all four windows, menu pause/resume passed (`build/stage8-ui-farm-60fps.result.txt`).
* `UiModel` reads the Litematica placement only when its fingerprint changes and compares it with the world at most every 10-20 ticks (backing off for big
  builds); it does nothing at all unless something asked for it in the last 4 seconds (`touch()`).

## 10. Checking your work (do all of it)

1. `gradlew test` - `UiCoreTest` (animation, formatting, boxes, toasts, events, materials sorting, colours), `UiLayoutTest` (every window size and GUI scale),
   `UiModelTest`, `UiBridgeTest`. The classes in `ui/core` and the plain values of `ui/model` must reference no Minecraft code (a test checks the class files).
2. `gradlew runSelftest -Pvisible=true -Pui=shots` - saves every screen state, the HUD stack (progress + info, + collect list, ticks, finished, minimal, paused, moved to
   the left) and the toasts below the stack at 1280x720 and 1920x1080, GUI scale 2 and 3, into `docs/screenshots/` (the harness checks the real
   framebuffer size and GUI scale before each picture, and checks the stack's geometry in the game: top right, the second panel directly below on the same edge, toasts
   below the stack, the key K). **Open the pictures and look at them**: anything ugly, misaligned, cut off, blurry or generic is a bug. Test the "is this AI slop"
   question honestly against section 1.
3. `gradlew runSelftest -Pvisible=true -Pui=farm -Ponly=farm+full` - the farm built for real with the interface running: opening the screen pauses the build,
   closing resumes it, the frame cost and the FPS with and without the interface are measured, and the farm must still be exact.
4. The farm and the NEW AUTO BREWER must still build 100 % exact and Grim must show 0 flags (the normal `runSelftest` / `runServertest`).

## 11. Known limits

* The default stack sits at the top right, 4 GUI pixels from the edges. Another mod that draws in that corner (a minimap, a status list) is not known to us: move the stack in the layout mode.
* At a big GUI scale on a small window (1280x720 at scale 3: 240 GUI px high) the stack takes most of the right column: the toasts then sit beside it, and the collect
  list shows fewer rows (`max-rows` and the window height). The `scale` setting only goes up (1-4 times the GUI scale).

* History remains a placeholder (Part 3).
* The vanilla font has one bold weight and no real ellipsis character: cut text ends in "...".
* The screenshot run checks the size and GUI scale of each picture, not WHICH screen is on it. In one pass two pictures at 1920x1080 / scale 2 showed another menu
  and an empty world instead of the SmartBuilder screen (a key press reached the window while the machine was in use); the next pass was right. After every pass:
  open the pictures and look - the first pass after a change is never evidence by itself (LESSONS.md R84).

## Interface Part 2: filter and file contracts

`FilterRules` now also stores named ignore categories and an inclusive six-coordinate selection box relative to the placement origin. `FilterApplier` removes these cells through the same ignored-cell path as command filters. There is no separate UI-only target set used by the builder. Per-schematic rules still override global replacements; ignores still win. Undo holds up to 30 edits for the open screen. Reset clears this schematic's filters, leaving global settings alone.

`EditedSchematic.save` writes a new native Litematica schematic from the filtered schematic-world snapshot. This **bakes rotation/mirroring** and enabled regions into one region: load it with no rotation/mirror at the original placement origin. It exports **block states only**, without entities/container contents. Ignored cells are air. Saves are staged, reloaded through Litematica, and every state (including air) is compared before the destination is touched. Existing files require explicit overwrite, and get timestamped backup siblings. Overwrite original is only available with one file-backed placement selected. The loaded placement itself is never mutated.

World selection hints show at most 2,000 block outlines; the saved selection/filter itself has no such limit. Problem locators last 30 seconds and never move/aim/click for the player. These are render hints, not a floating information panel.

Part 2 screenshot names: `screen_tweaks_blocks`, `_palette`, `_ignore`, `_part`, `_cheaper`, `_save`, `_pick_replacement`, `_preview_swap`, plus `screen_problems` and `screen_presets`, each with the normal size/GUI suffix. The native UI test also round-trips farm, brewer and Bone Bottem with replacements, checks refusal of implicit overwrites and verifies backup/original bytes.

Part 2 interaction checks also drag a layer slider to an intermediate value, click Apply/Undo for the box and a replacement, and check Escape through the subpage and root. The picker and family lists cache registry data outside drawing. Broken preset structures leave current settings intact, and incomplete/unloaded schematic snapshots cannot be exported.

Completed builds use the existing final owner report in Problems too (dropped scaffold items, open holes and terrain), keeping its specific action text. The tab reads that report; it does not schedule repairs.

Replacement previews count actual state differences after active ignores and replacements; palette rows show source counts with a tooltip. Full filter comparisons run once when opening the preview, not on each rendered frame.
