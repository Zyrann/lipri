# SmartBuilder planner (Stage 2) - how it works, how to test it

Package `com.smartbuilder.planner` (zero Minecraft imports; `PlannerPurityTest` scans the sources and fails if one appears).
The Minecraft-facing part is only `com.smartbuilder.export` (block state -> `BlockRules`) and the `/sb export` command.
How every orientation rule follows from the game's code, and the real-placement proof for each: **ORIENTATION.md**.

## The idea in plain words
1. The planner works on a simulated copy of the world (a box of cells with an undo journal). The player is a model: 0.6 x 1.8 blocks,
   eye 1.62 standing / 1.27 sneaking, reach 4.5 minus a safety margin (0.25), walks / steps up 0.6 / jumps 1 / drops up to 3.
2. **How a click is chosen (Placer).** A quick pass puts the player in the middle of a reachable stand cell, standing, and tries 5
   points on each face that may be clicked. If that finds nothing, the thorough pass tries more combinations. The player's centre can
   be anywhere from 0.3 to 0.7 inside the stand cell (the hitbox is 0.6 wide), so 9 positions are tried. Standing and sneaking eye
   heights are both tried, and 13 points per face, some 0.1 from the edges. That is how a person places a block that needs a steep
   look: sneak, press against the column, click the nearest edge of the face. Look direction and facing must win by a 2 % margin.
   Every step records the exact player position (`px`, `pz`) and whether he sneaks or jumps.
3. For every block that is still to be placed the planner keeps a **witness**: one legal click for it (point 2), assuming the
   other blocks of the build that it would be clicked against already exist.
4. **Commit rule**: a block is only placed in the simulation if, afterwards, every block that was still placeable keeps a witness,
   or could still be reached from a temporary pillar. Before a block is declared dead, the thorough search is tried as well.
5. Candidates are tried in the order phase | dependencies | height | enclosure | distance. A later-phase block may be placed early
   (logged as PHASE_OVERRIDE) if that is the only way not to cut something off. If placing A would kill B, B is tried first.
6. **Dead end**: bounded backtracking (undo up to 8 decisions), then the fallbacks, each an atomic macro that is rolled back
   completely if any part fails or if its result breaks another block:
   - the thorough click search from the reachable stands;
   - a **temporary pillar** to stand on (jump-placed under the player, broken again afterwards, up to 20 high);
   - **helper blocks**: a column of temporary blocks from the first solid block below up to a free (non-target) cell next to the
     block, the block clicked against the top helper, then the helpers broken again top first. Placing or breaking a helper may
     itself use a temporary pillar. This covers floating blocks (a floating farm platform) and blocks whose existing faces give the
     wrong look direction (a helper beside an observer gives a face that can be clicked while looking up or down). Blocks that a
     stuck block would click against are helped first: top-down, e.g. build the block above, then click its underside.
   - **one ROOT goes MANUAL**, with a precise reason. Blocks that only fail because of a MANUAL block get **BLOCKED_BY** (with the
     positions) and are retried with helpers first. Reasons: UNREACHABLE / NO_FACE / NO_LOS / ENCLOSED / SUPPORT_MISSING /
     ATTACH_MISSING / OCCUPIED / **ORIENTATION_IMPOSSIBLE** (reachable and visible, but no position, sneak or order gives the needed
     look; the note says the best angle reached) / BUDGET_EXCEEDED. NO_LOS, UNREACHABLE and NO_FACE are only reported when they
     hold even if every other block of the build existed.
7. After the plan, every MANUAL block gets a second chance in the final world. This pass has no caps on the pillar search and uses
   the last fifth of the time budget. A BLOCKED_BY whose blocker got placed there is re-diagnosed.

Every search has a time or step budget, so the planner can never loop silently. A search that failed for a block is retried only
when something near it changed, with a doubling back-off.

## Planning like a skilled player (Stage 2 efficiency pass)
The goal is few scaffold blocks, few changes of standing spot and short walks - without ever making a plan less correct. Every rule
below only changes WHICH legal step comes next; each step still goes through the commit rule and the independent checker.

**Never stranded (round trip).** A stand only counts as reachable if the player can get there AND get back to the ground from it
(`Walk.reachHome`: walking, stepping, jumping one block, dropping up to 3, pillaring down). So no witness, pillar base or cleanup spot
is ever a place he cannot leave (inside a room whose walls are already too high, on a roof). A commit that would leave him without a
way back is rejected, and the checker fails a plan whose player ends stranded. (LESSONS.md RC10: the old plans ended on the roof.)
Fast: the part of the build he can walk both ways is searched once; only stands reached by one-way moves get a backwards search.

**Step types** (`Plan.PlanStep.action()`):
- `CLICK` - place a block (target or scaffold) by clicking a face from a stand.
- `JUMP_PLACE_BELOW` - pillar up ("nerd pole"): stand on a full block, jump, and at the top of the jump (feet 1.0 to 1.25 above the
  floor) place a block into the cell the feet just left, looking straight down at the floor's top face; he lands on the new block.
  Only from a full-height floor (from a slab the feet never get above the new block's top). Used for scaffold pillars and, when
  nothing else works, for a target block right under the player.
- `BREAK` - break a scaffold block from a stand that sees one of its faces.
- `BREAK_BELOW` - pillar down: standing on a scaffold block with a full block below it, break it (looking straight down) and land
  one block lower. This is also how the player gets down from a pillar he left standing: the walk graph has a "pillar down" move, and
  when the only way to the next spot is down a pillar, those BREAK_BELOW steps are part of that step (`Planner.descendTo`).
- `NONE` - MANUAL.

**Persistent scaffolds.** A pillar built for a block stays up: the player keeps using its top for the next blocks, walks from it
onto the build, and pillars down it only when a later step needs to be lower. Scaffold blocks are taken down at the end of the plan
(`Fallbacks.cleanupTemps`): while he stands on a pillar that goes on downwards, pillar it down from the top (measured 2026-10-02: 9 ticks per block, the vanilla
floor, against 11 - 13 from the ground plus 30 - 60 ticks of walking to a ground stand); otherwise break what can be reached from where he is - the break
that needs the least walking first (no walk at all, then the nearest stand; the highest block among equally far ones) and only if he can still get down
afterwards - then pillar down the one he stands on, walk to the NEAREST scaffold top and pillar down that one. Invariants checked after every commit:
every scaffold block stays removable (the top of its pillar reachable, or one of its faces visible from a reachable spot) and the
player keeps his way back to the ground. Blocks of the build are never attached to or rested on a scaffold block. A pillar that the
next block would wall in is taken down first (a checked step of its own; the same pillar at most twice), instead of refusing the block.

**A spot he can leave.** If placing a block from the chosen spot would wall the player in (standing in a pocket under the build and
the new block closes its exit), the same block is tried again from a spot that still has a way home once the block is there.
The end-of-plan cleanup checks the same before every pillar-down step. The second-chance pass for MANUAL blocks is repeated after
each cleanup while it still helps (scaffolding built to rescue one block can stand in the way of the next).

**Cost-based choice** (`PlannerConfig.Efficiency`, also settings of the SmartBuilder module, group "Planner"). The next 12
candidates of the current phase (in the usual order) are compared by the work each is for the player from where he is now:
| weight | default | per |
|---|---|---|
| new scaffold block | 25 | temporary block placed (and broken again) |
| pillar down | 20 | scaffold block he must break under his feet to get to the spot, or block of height given up by a one-way drop |
| new standing spot | 3 | moving at all |
| height change | 2 | block up or down between spots |
| walking | 0.5 | block walked |
| out of order | 1 | place further back in the usual order |
The cheapest one that passes the commit rule is placed. A candidate whose placement would cut off another block is not tried again
by this look-ahead until that block is placed (the ordinary loop still tries everything, so nothing is lost). Pillar spots are
compared the same way: new scaffold blocks, then getting there. Up to 20 pillars that work (per spot the lowest height that works
and two more) are compared; each block of the build a pillar's top opens (a block nothing can place now) counts 0.15 of a scaffold
block, so between two equally cheap pillars the one that opens more wins.

**Access pillars in the commit rule.** A block is also alive if a short pillar lets the player climb onto a spot he cannot reach now
(a gap left in a wall, the top of a wall) from which he can place it and come back. Without this, two blocks placed from two
different such gaps looked like they killed each other.

**What the reports show** (`gradlew planFile`, `/sb plan`): temporary steps, scaffold blocks needed (the most in place at once =
what to carry; `/sb materials` compares it with the scaffold blocks in the inventory), pillar up / down steps, standing-spot changes,
walking distance, highest spot climbed, scaffold built twice, estimated build time at the default speed.

## The independent checker (`planner.validate`)
It is separate code: its own world storage, its own collision physics, its own exact line of sight, its own reachability, and its
own look rules written from the game source. It replays every step in a fresh world, with the recorded player position and sneak,
and fails on any illegal step. Illegal means:
- out of reach, the face not facing the eye, a look or facing the state does not get, or no line of sight;
- air-placing, a block in the way, missing support or attachment;
- the body not fitting at the recorded position;
- a final world that differs from the schematic, or temporary blocks left behind;
- a BLOCKED_BY that names a non-MANUAL block.

For every MANUAL block it searches for a legal way to place it anyway: directly (9 positions x 2 eye heights x 13 points),
jump-placing, with one removable helper block, or from the top of one temporary pillar. If it finds one, the plan fails. The replay
accepts looks a hair less clear than the planner demands, and this search demands a hair more, so a way it finds is always one the
planner would accept too. Not searched here: helper columns of several blocks, pillar + helper combinations, breaking blocks.

## Files
- `gradlew test`: unit tests, scenarios, root-cause tests (one per LESSONS.md cause, incl. RC8), the owner's real farm
  (`RealFarmTest`: grounded, +1, +3, the 153-block variant, and the efficiency acceptance on the fresh export `farm_v3.json`),
  `EfficiencyTest` (1x1 tower 15 high: pillar up and down; 3x3 hollow tower with roof), 300-case fuzz (`-Dfuzz.cases=50` for a quick
  one; prints the average work per structure), and the 51k-block performance test.
- Speed: a pillar search that failed for a block is not repeated until something near that block changes (the final second-chance
  pass searches everything again); spots that can never give a block's required look are skipped by a cheap box test first.
- `gradlew planFile -Pfile=<export.json>` plans a file written by `/sb export` and prints stats and the MANUAL list: ROOT problems
  first, then "blocked by root #N". It writes `build/plans/plan-<name>.txt` and `plan-<name>-steps.txt` (`-PoutDir=`,
  `-PmaxMillis=` optional). The step list shows the exact player position, sneaking and jumping for every click.
- `gradlew runSelftest` starts the dev game and checks the in-game code, including `/sb export` -> planner -> validator, and places
  118 orientation cases for real (ORIENTATION.md).
- File format: see `planner/io/PlanInputFile.java` (JSON: states, interned rules, flat 5-number arrays for targets and world).

## Known limits (see the STAGE REPORT)
- Helper columns (a face to click for a floating block) are still built and removed per block; only pillars to stand on persist.
- The planner does not plan a whole climbing strategy ahead (e.g. "build a pillar next to the tower, then climb the tower on its own
  walls"); it chooses step by step with the costs above and a short look-ahead.
- A block that needs a look UP while sitting directly on flat ground is impossible without digging; the planner reports it as ONE
  root with a fix hint, and plans the rest.
- The trapdoor is planned only by clicking a side face. Double slabs count as one solid block (two slabs in Stage 3). Chest merging,
  stair corner shapes, rail shapes, door hinges, repeater delay, note tuning and open/closed states are Stage 3 (PlacementSolver).
  Soil for plants is not checked.
- 58 block kinds with a facing property are not modelled yet; `/sb export` lists them.
- Standing on a block edge (the centre beyond the cell, as in sneak-bridging) is not used; positions stay inside the stand cell.

## Stage 3: building a plan in the real game (`execute`)

**One reach for everything.** Planner, independent checker, click re-solver and executor all use `PlannerConfig.effectiveReach()` =
4.5 - the module setting `reach-margin` (default `PlannerConfig.DEFAULT_REACH_MARGIN` = 0.25, so 4.25 from the eye to the exact hit
point). Why 4.5: in 1.21.1 the attribute `player.block_interaction_range` is 4.5 (`EntityAttributes.PLAYER_BLOCK_INTERACTION_RANGE`);
the client's crosshair picks blocks up to that distance along the view ray (`GameRenderer.findCrosshairTarget`); the server accepts
a click when the block's box is within 4.5 + 1.0 of the eye (`ServerPlayNetworkHandler.onPlayerInteractBlock` ->
`canInteractWithBlockAt(pos, 1.0)`). Clicking at most 4.25 from the eye is always something a hand-played client does, with 0.25
to spare for rounding and for anti-cheat plugins that measure from the previous tick or to a block corner. The executor's last
check before every click is the game's own crosshair ray limited to that same 4.25, so the planner can never plan a click the
executor would refuse for distance.

**The plan's stand is a target, never a requirement.** Before every click `execute.solve.ClickSolver` (no Minecraft imports; unit
tests with recorded eye positions in `ClickSolverTest`) re-solves from the player's REAL eye and sneak state: which neighbour face,
where on it, which look. A click counts only if it is within reach, the game's raycast from the eye reaches exactly that face first
(`World.raycast`, OUTLINE shapes), the look / facing the state needs wins clearly, and the game's own placement code
(`ItemPlacementContext` -> `BlockItem.getPlacementContext` -> `Block.getPlacementState` -> `canPlaceAt` + `World.canPlace` with
the player) gives the wanted state for the exact look AND for the look shaken by 0.5 degrees. If no click works from where the player
is, the HUD says "Go to x y z (sneak: ...)" or "Move closer" and nothing is clicked. The player must be within 1 block of the
planned point, at the same floor height, with nothing solid in between (so a click can never seal him in on the wrong side of a
wall).

**Exact states - the Stage 3 comparison rule** (`execute.StateMatch`, built on the Stage 1 rule of `compare.TargetComparator`):
- *Transient* properties are never "wrong": `powered, lit, triggered, power, distance, snowy, enabled, crafting`.
- *Growth* is never "wrong": `age, leaves, stage` (bamboo); a bamboo shoot counts as bamboo; an upper segment of bamboo / sugar
  cane / cactus that is missing while the segment below is there grows back by itself (a bamboo farm's piston breaks it on purpose,
  even during the build). Dirt and grass block turn into each other by themselves (reported as NATURAL).
- *Connections* follow the neighbours and are never "wrong": `north, east, south, west, up, down, in_wall`, a note block's
  `instrument`.
- *Shape* (stairs, rails) follows the neighbours but IS checked at the end, when every neighbour exists.
- Right after the click, properties set by a follow-up click are not expected yet: `open` (wooden door / trapdoor, fence gate),
  `delay` (repeater), `mode` (comparator), `note` (note block), the second half of a double slab, and a chest's `type` while its
  partner does not exist yet (then it must be single - an accidental merge is wrong).
- Everything else must be equal: facing, half, hinge, axis, type, attachment, waterlogged, ...

**Follow-up clicks** (`execute.FollowUp`) are worked out from the block's ACTUAL state after the server confirmed the previous click,
one click at a time: second slab, open, delay +1, mode, note +1. So the right number of clicks is made even when the build was
interrupted in the middle, and nothing is clicked twice after a relog. Fence gates are opened while NOT facing their back
(`FenceGateBlock.onUse` would turn the gate). Right-clicks are made with an empty hand when there is an empty hotbar slot.

**Chests**: the game's prediction decides sneak or not: sneaking blocks the automatic merge with a neighbouring single chest; a
wanted double is made by placing the second half so the game merges it. **Sneaking** is always used when the clicked block would
open (chest, hopper, crafter, dispenser, furnace, door, ...), with the real sneak key.

**After every action** the executor waits for the server's answer (sequence number acknowledgement + 1 tick, at most `verify-ticks`)
and compares the full state. Reverted -> up to 3 retries with a fresh re-solve, then stop (ANTICHEAT_REJECTED / PLACEMENT_FAILED).
Wrong state -> the log line with target, actual, face, hit point, look and eye position, then stop (breaking wrong blocks is
Stage 5). Every 10 ticks it also compares the blocks already done, its own scaffold and the cells still to fill with what the plan
expects; any difference (a block appeared or vanished, sand fell, water flowed) or the player leaving his scaffold pillar ->
re-read the world and PLAN AGAIN from the real situation (validated like every plan; at most 4 re-plans without a finished step).
Mid-build re-plans pass this build's scaffold to the planner (`PlanInput.temps`), so it is used and removed like planned scaffold.

**Mining** (breaking our scaffold) is the game's own: best tool, look at the block, then `updateBlockBreakingProgress(pos, face)` every
tick like holding the attack key, with the face the crosshair really sees. Vanilla aborts mining in every tick the attack key is not
held; a small mixin on `ClientPlayerInteractionManager.cancelBlockBreaking` stops that
only in ticks where the executor itself mined. Dirt and grass block turn into each other by themselves and are never "wrong" for
each other (reported as NATURAL).

**Resume** after a relog or restart always re-reads the world and plans again; the saved step index is never used. The progress
file (`smartbuilder/progress/<placement>.json`) only holds this build's scaffold positions: nothing else is ever broken.

## Stage 4: what changed in the planner for walking (see MOVEMENT.md for the walker itself)

- **Hazards are not walkable** (`BlockRulesMapper.hazard`): every fluid cell (water, lava, waterlogged plants, bubble columns), fire, soul fire,
  campfires, magma, cactus, sweet berry bushes, wither roses, pointed dripstone, cobweb, powder snow, lava cauldrons, pressure plates and
  tripwire are neither passable for the body nor standable. `Walk`, the planner, the checker and the walker's live graph all read the same
  rules, so no plan and no route ever puts the player into or on them.
- **The player may start above the ground** (a re-plan while he stands on the half-built build or on this build's scaffold): "home" - the
  place he must always be able to get back to - is then the ground below (the lowest level with at least 9 reachable stands, the nearest
  stand of it), not the roof he happens to stand on (`Planner.groundAnchor`; the checker has the same rule, written again on its own
  movement code). `ElevatedStartTest`.
- **Side faces of slabs and stairs are half height.** `Placer` used to aim at the middle and upper part of the side of a BOTTOM slab (a point
  in the air) to place a top slab next to it. Now the click points on a neighbour's side face are kept to the neighbour's own half
  (`SlabNeighbourTest`, which fails without the fix).
- **The plan's exact point can matter to 0.05 blocks.** Steep looks sit on knife edges, so the executor walks to the exact planned point
  (within 0.04) when the click solver finds no click from where the player stands - up to 3 times, before it waits or re-plans.
- **Approach first.** The plan requires that the player can always get back to where the plan started. A trek to the build (a one-way drop, a
  trench) is not part of that: `/sb start` walks to within 5 blocks of the build first (farther than 14 blocks), then plans.
- **A planned click must survive a small error of the eye** (`PlayerModel.EYE_SLACK` = 0.03, `Placer.steady`, rule R19 in LESSONS.md). The
  walker never stands exactly on the planned point (it stops within 0.03 - 0.05), and the executor's own aim check needs a line to clear an
  edge by 0.02. So a click is only planned if, from every corner of a box of 0.03 around the planned eye, the same hit point is still
  within reach, in clear view (the exact voxel test) and, for blocks that need a look direction or facing, that still wins by the margin
  (breaking a scaffold block gets the same test). The farm plan needed a line that passed 0.005 above a block's edge and a click 4.24
  blocks away (reach 4.25); both are now refused. If the quick search sees a click that fails only this test, the thorough search (9
  positions inside the stand, 13 hit points per face) runs before the block is given up. Effect on the owner's farm: none (72 scaffold
  steps before and after); the mandatory scenarios and the 300 fuzz structures are unchanged.
- **A re-plan in the middle of a build sees all of the build's scaffold.** The planner's grid now always covers the scaffold blocks of the
  earlier plan and the ground below them (before, a pillar 8 blocks high reached below the grid: the planner could not take it down and
  planned as if it did not exist). `PlanInput.temps` is also saved in the planner input file (`"temps"`), and `PlanJob` writes
  `plan-<name>-input.json` whenever a plan fails the independent check or leaves blocks MANUAL, so any failed re-plan of the owner's game
  can be replayed on the computer: `gradlew planFile -Pfile=...plan-<name>-input.json`.
- **Home for a start above the ground** (`Planner.groundAnchor`): the LOWER of (a) the floor under the scaffold column the player stands
  on (pillaring down it is a way home that always exists) and (b) the nearest stand of the lowest level with a real walking area (9 or
  more stands, scaffold blocks never count). It is never a scaffold block. The independent checker has the same rule, written again.
- **A re-plan searches harder for a block that already holds a witness** (`Planner.findNow`): the quick search alone can call a block
  unplaceable that the thorough search found a way for; it is then parked and sealed in. Only in a re-plan (scaffold standing): for fresh
  builds this changes the order of some plans and one of the 300 fuzz structures ended with scaffold it could not take down.
- **`MidBuildReplanTest`** replays the owner's farm plan and plans again from all 227 of its moments (player wherever the plan left him, on
  a pillar, in the middle of the build, scaffold standing): every re-plan passes the independent check and leaves at most 3 blocks for
  the player (in fact one moment, after step 117, leaves 2 observers that must be placed looking up).
- **Only neighbours with a real face are clicked** (`BlockRulesMapper.faceCoverage`, minimum 0.4 of a face seen from some side): bamboo,
  fence posts and lone panes are obstacles but never something to click against (the plan's hit points lie on the cell's face, beside
  such a thin shape). When the executor still finds no click that the plan had, the neighbour is remembered and the next plan (the
  world snapshot with that block marked not clickable, `PlanExporter`) uses another way.

## NEW AUTO BREWER pass: click surfaces and steadier clicks (see LESSONS.md section 8)

- **`BlockRules.faces` (`ClickFaces`)**: for every block that is not a full cube, the exposed surfaces of its real OUTLINE shape, per side
  (the side the clicked face looks to), as rectangles `{depth, u0, u1, v0, v1}`: `depth` = how far inside the cell the surface is (a chest's
  side 0.0625, a brewing stand's base plate 0.875 below the top of its cell, a full slab side 0), `u`/`v` the other two coordinates. The
  exporter computes them on the 16 x 16 grid every vanilla shape lies on (`export/ClickSurfaces`: for each grid cell the outermost box wins,
  equal depths are merged, rectangles thinner than 1 px are dropped). A cube has `null`. A chest half always uses the SINGLE chest's shape
  (its partner may not exist yet). Saved in the planner input file as `"faces"` (six lists, `Face` order, 5 numbers per rectangle; a file
  without it means a cube).
- **The planner aims on those surfaces** (`Geometry.clickPoints` / `surfacePoints`: each rectangle's middle, the middles of its halves and,
  in the thorough pass, four points near its corners; thin rectangles only along their long side; shallow surfaces first; the target's
  required hit half still filters). The hit point lies INSIDE the neighbour's cell, so the line of sight (`Geometry.lineClear` with an
  exempt cell, and the validator's `Sight.clear` with an exempt cell) does not count that one cell as blocking; every other cell the ray
  crosses does - a hopper under a brewing stand blocks a ray that climbs into the plate's side. The validator checks the hit point against
  the same rectangles with its own segment-versus-cube test.
- **A click must survive an aim that is a quarter degree off** (`Geometry.rayStaysOnFace`, `PlayerModel.RAY_SHAKE_DEG`, used by
  `Placer.steady` next to the eye-slack test): the four rays turned by 0.25 degrees in yaw and pitch must still meet the same face
  rectangle within reach with a free line. This is the test the executor's solver applies (`ClickSolver.RAY_SHAKE`); before, a click 4.2
  blocks away, 0.1 from an edge, 10 degrees down passed the planner and could never be repeated.
- **Standing on a low block in the feet cell** (a repeater, a comparator, a carpet, a slab): the start stand search begins at the feet
  cell (`Planner.findStartStand`, the validator too).
- Tests: `RealBrewerTest` (the brewer plans completely from four start places, independent check OK; the input file is
  `src/test/resources/real/new_auto_brewer.json`, its rules re-derived from the states with the current mapper like `RealFarmTest` does for
  the farm), `ClickSolverTest` (parts of a block, the plan's own point, the facing of a pillar click), the whole fuzz / farm / performance
  suite unchanged.

## Task B: turning between clicks, measured (nothing in the plan changed; see MOVEMENT.md section 12 and LESSONS.md TB-8, TB-9)

- **The turn price** (`PlannerConfig.Efficiency.turn`, module setting `cost-turn`, per degree the view turns from one click to the next, `Planner.cost`) exists
  and is OFF (0). Measured with `PlanMetrics.turnDegrees` on the two real plans: the farm turns 9373 degrees over 227 steps; a price of 0.01 - 0.02 changes
  nothing useful (10037 - 10002, with 6 more scaffolds), 0.05 gives 9121 (-3 %) with 10 more scaffolds and 6 more steps, 0.1 gives -18 % with 40 % more
  standing-spot changes. The brewer does not change at all.
- **Where the turning is**: 55 % of the farm's turning (5133 of 9373 degrees, 120 transitions, mean 43) is between clicks from the SAME stand and 45 % between
  different stands (106 transitions, mean 40); the brewer 2058 of 7516 (41 transitions, mean 50) and 5458 (87 transitions, mean 63). The best possible order of
  the clicks of one stand, ignoring EVERY dependency (brute force over the runs of up to 8 clicks), would save 5133 -> 4457 degrees on the farm and 2058 -> 1967 on the
  brewer: the plan already sweeps. A reordering pass was therefore not built (it would need the validator as its oracle for a few percent).
- **Plants that grow**: bamboo (a target of the owner's farm, `bamboo[age=1,stage=0]`) grows a block in the minute after it is planted (random ticks), and the new
  block stood in the ray of a later click ("in the way: -68,-52,215"): one re-plan in a farm run. Bamboo, sugar cane, cactus, kelp, vines and saplings should be planned
  in the LAST phase, with the fluids (`BlockRulesMapper` phase assignment): not done yet, recorded for the next stage.

## Task C: the planner's breaks and the executor's clicks are one test (see LESSONS.md TC-1, TC-2, R39, R40)

- **Breaking scaffold from a spot** (`Placer.searchBreak`) now applies the same steadiness test as placing: the click must still end on the SAME face of the
  block, within reach and in clear view, when the look is a quarter degree off in yaw and in pitch (`Geometry.rayStaysOnFace`, target cell = the clicked block, its face =
  the clicked face). Before, a break could rest on a ray that passed 0.013 blocks from the wall next to it, which the executor (rightly: the server gets a rounded look)
  refuses.
- **New clicks are checked from the sideways corners of the eye slack too** (`Placer.steady(..., sideways = true)`, used by the search only; the re-check of an
  accepted click stays at the planned eye): the executor finds the plan's click wherever within 0.03 of the planned spot the walker stops. Measured: +6 % planning
  time on the 50 000 block farm (the same check in the witness re-checks was +60 %).
- **The executor's aim for a break** (`ClickSolver.hit`, `use`) tries the middle points of the faces first (0.25 / 0.5 / 0.75, the natural aim) and only when they find
  nothing the whole grid of the plan (0.1 ... 0.9) and the plan's own point (`BreakAction.planned()`, `Planned`): it can never refuse a click the plan promised.
- **`BreakVeto(target, stand)`** (`PlanInput.breakVetoes`, `Grid.breakVetoed`, input file field `"breakVetoes": [tx,ty,tz,sx,sy,sz, ...]`): when the executor still cannot
  make a planned break from the planned spot, the next plan does not break that block from that stand again (it used to come back identical until REPLAN_LOOP).
- Tests: `PlanExecutorAgreementTest` (random cube structures: every planned break from a spot and every pillar-down is a click the executor's solver finds, also
  0.03 off the spot; the exact world of the failed run from `src/test/resources/regression/taskc_scaffold_cleanup.txt`; the grazing click of that run is refused),
  `BreakVetoTest` (a vetoed stand is not used again, nothing is given up; the input file round trip).
- **Known limit (measured, not fixed): observers before the cell they watch.** The rule "observers AFTER the blocks they observe" is soft (sort key `dep`, the look-ahead may
  go against it, a phase override does too). `DependencyOrderTest` counts on the real plans: farm 3 of 8 observers, brewer 2 of 2, filtered farm 3 of 8 are placed before their
  watched cell, mostly observers that watch observers. In the filtered farm run a piston fired because of it; the executor noticed, re-planned, and the build ended exact.
  The test fails if the numbers get worse. LESSONS.md TC-7.

## Stage 5: breaking wrong blocks, clearing terrain, exact outlines (see LESSONS.md section 11-13 for the findings and the full scope notes)

- **Line of sight is the real OUTLINE, not a two-way guess.** `BlockRules.traits().outline()` (`Outline`, in `planner/Outline.java`: boxes plus
  an exact closed slab-method ray test) comes from the game's own `BlockState.getOutlineShape` (`export/BlockRulesMapper.outlineOf`, asked at
  the block's real position for a block with a per-position random offset - bamboo, grass, ferns: `BlockState.hasModelOffset()`); null still
  means the old rule (a cube if not passable, nothing if it is), so every block that never needed the distinction is unaffected. `Grid` keeps a
  per-cell free/full/partial byte so `Geometry.lineClear`'s hot path stays an array lookup except inside a partial cell. The independent
  validator has its own, separately written copy (`validate/Sight.java`) that a property test (`validate/OutlineAgreementTest`) checks against
  the planner's on random cells built from real shapes: the planner may never call a ray clear the checker calls blocked.
- **`planner/ClearPhase`** runs once, first thing in `Planner.init()`, before any target is registered as remaining:
  1. a target cell holding a DIFFERENT block gets `BREAK_WORLD(BreakKind.WRONG)` (setting `allow-break-wrong-blocks`, default ON; off = the old
     `MANUAL(OCCUPIED)`);
  2. real blocks inside an ENABLED Litematica placement box (`schematic.TargetSet.boxes()`) that sit where the schematic marks AIR are cleared
     (`BREAK_WORLD(BreakKind.CLEAR)`) per the setting `clear-area` (OFF / IN_THE_WAY / FULL - **IN_THE_WAY's own growing rounds are not built
     yet: it behaves like OFF today**);
  3. gravity blocks and anything attached above/beside a cell to clear come down with it, top/hanging-thing first, automatically
     (`BreakKind.COLLATERAL`) - unless something that STAYS (a correct target, a `PlanInput.keep` cell from an earlier plan of this build, or
     an unbreakable block) rests on it, in which case the cell stays too (`ManualReason.HOLDS_UP`); this has to look at targets that are not
     built YET as well as real blocks already there, or clearing would casually remove the ground out from under the plan's own later work;
  4. a body of water/lava entirely inside the cells to clear is sealed (a scaffold block placed INTO the fluid cell - the ray goes through
     water, so this works from the bank or the bottom) and then broken; a body that continues outside the cells to clear is left alone in full,
     and so is every cell touching it (`ManualReason.WOULD_FLOOD`) - one connected-body check, no partial breach;
  5. an unbreakable block (`BlockState.getHardness() == -1`, `Traits.breakable`) or one nothing can reach is reported
     (`ManualReason.UNBREAKABLE` / `CLEAR_UNREACHABLE`), never retried forever.
  `Fallbacks.breakWorldWithPillar` gives the same fallback (a temporary pillar) that ordinary placement already has, for a clear-candidate
  nothing on the ground can reach. `PlanInput.clear/clearable/keep` (see its own javadoc) carry the required cells, the candidate cells (for
  the not-yet-built IN_THE_WAY rounds) and the finished-parts-of-an-earlier-plan set into the planner; `PlanExporter` computes `clear` from the
  real Litematica boxes and `BuildSession` supplies `keep` from its own `done` set.
- **The independent validator** has its own `BREAK_WORLD` rules (`validate/PlanValidator.breakWorld`): every break is checked for reach, sight,
  support and what it does to a fluid or gravity neighbour exactly like a placement is; every cell the plan left un-cleared is re-justified in
  the FINAL world (`Oracle.couldBreak` - if a legal break exists after all, the plan fails validation, the same principle the MANUAL-placement
  oracle already used).
- **Fluids, the one piece the acceptance schematics need**: a waterlogged target is placed dry, then really filled with a water bucket
  (`execute.FollowUp.Kind.FILL_WATER` - the same aim-at-the-block-itself click an existing USE follow-up makes, since `BucketItem.placeFluid`
  fills the clicked `FluidFillable` block directly; only the item in hand differs). `MaterialMapper` counts the bucket now; a block still dry at
  the very end is a real, reported failure (the old "later stage" exception is gone). Standalone fluid SOURCE targets are sorted into
  `Phase.FLUIDS` (last) by construction; no infinite source and no refilling.
- **The fluid safety guard (verification pass, CLAUDE.md task 4; LESSONS.md section 14).** Before a water/lava source or a waterlogged block is
  committed, `Planner.fluidEscapeNote` simulates its flow with vanilla's rules (`planner/FluidFlow`, pure Java): water spreads 7 cells, lava 3,
  a fall resets the range, fluid only enters a FILLABLE cell (air, no-collision blocks such as torches/levers, waterloggable blocks, fluid -
  never a hopper or chest) and a shared face stops it only when the two blocks' faces TOGETHER cover the square. If the flow would reach any
  cell the schematic does not put fluid in, the block is refused: `MANUAL`, `ManualReason.FLUID_ESCAPE`, the note listing the escape cells
  (those inside the schematic's bounding box first), the rest of the build carries on, and it counts as NOT done. Three properties matter:
  1. it judges the FINISHED structure (`Planner.finishedRulesAt`: targets still to be built count, scaffold and cells to clear are air, blocks
     given up on are holes), so it gives the same answer whenever it is asked and is cached inside the oracle;
  2. it is asked at every commit path (`commitBest`, `commitCheapest`, `promote`, the fallback macros through `placeIfSafe`/`placeWith`), and
     `Fallbacks.handle()` sweeps every remaining fluid target first so no scaffold is built for a fluid that will be refused;
  3. the second-chance pass never retries it (`retryManuals` skips FLUID_ESCAPE, and never counts "given up on again" as progress).
  The refused block is left out ENTIRELY, not placed dry (placing it dry and skipping only the bucket would need the executor to know the plan
  refused that block's fluid - not built; ask before adding it). The independent validator re-simulates every refusal in its own end-of-plan
  world (`PlanValidator.fluidEscapeJustification`). Tests: `FluidFlowTest` (the rules), `FluidGuardPlannerTest` (sealed placed, open refused,
  inside/outside labels, no false positive next to a chest, the cache, the validator rejecting a forged refusal), `export.RealBrewerTest`
  (the real trapdoor: 61 placed + one FLUID_ESCAPE, ~110 steps).
- **Ponds and containers, as found by the in-game verification scenarios (LESSONS.md S5-15..S5-18).** (1) A waterlogged block is `Phase.FLUIDS`
  (last) and `Planner.fluidNotYet` keeps any fluid back until the world AS IT IS NOW holds its water in, at every commit path. (2)
  `ClearPhase.sealBodies` seals every body of fluid to remove WHOLE or not at all: from the ground where a spot can click a neighbour of the
  cell, else from the top of a pillar (`Fallbacks.sealWithPillar`); if one cell cannot be sealed the whole body is undone and left alone with
  its neighbours (`WOULD_FLOOD`), because a half-sealed pond would flood the site when the seals come down. The validator counts a fluid
  neighbour that is itself left alone; the final report says per reason why cells to clear were left (`Clear area left alone: ...`). (3) The
  executor never breaks a container that holds items (setting `allow-break-containers-with-items`, off): it LOOKS INSIDE first, the way a player
  does - right-click, read the container slots the server sends, close the screen (`BreakWorldAction` phases `LOOK_*`; the client's own block
  entity of a chest is always empty) - waits and asks when it holds items or cannot be opened, and looks again every 10 s.
- **Redstone hard rules and the temporary pit: done in Stage 6** (next section); they were "not attempted" here.
- Tests: `planner.ClearPhaseTest` (9 cases: wrong-block break-then-place, the setting off, an unbreakable wrong block, FULL clearing a hill
  inside the box, clearing off, a gravity chain coming down top-first, a target that stays never dropping what it rests on, a leaking pond left
  alone in full, a sealed pond taken down with no scaffold left), `planner.OutlineLosTest`, `planner.validate.OutlineAgreementTest`,
  `export.BlockRulesMapperTest` (the new outline / fluid / breakable / container / replaceable cases), `materials.MaterialMapperTest` (the
  illegal list, the waterlogged bucket), `filter.IllegalBlocksTest`.

## Stage 6: redstone hard rules, the temporary pit, Clear area IN_THE_WAY (see LESSONS.md section 17)

**1. Redstone hard rules** (`planner/Redstone.java`, `RedstoneGuard.java`, checked again by `validate/RedstoneCheck.java` with a second, independently
written power model; the two agree on 2000 random structures, `RedstoneFuzzTest`):
- An observer is placed only after the block it faces is final, and no later placement (target, scaffold, helper, break) changes that cell.
- Power sources (redstone block, torch, lever/button, plate, daylight sensor, target...) come after the dust, repeaters, comparators and machines they
  feed. A ring of observers watching each other (a clock) and an observer watching a growing plant are sources too.
- Pistons, sticky pistons, dispensers, droppers and crafters never receive power (direct, dust, repeater/comparator, observer pulse, quasi-connectivity)
  while a block within 2 cells (a piston: also its push line) is still to be built. TNT is never placed while anything nearby could power it, goes last,
  and needs `/sb start confirm-tnt`.
- If a rule cannot be met the block is left out as `MANUAL(UNSAFE_REDSTONE)` with the exact blocks, never silently (`PlanValidator` re-simulates the
  finished plan and refuses a refusal that is not true).
- Every commit path asks the guard (`Planner.redstoneNotYet`), like the fluid guard. Temporary blocks may not stand in a cell an observer watches
  (`Planner.tempCellFree`). Setting `redstone-guard` exists only in `PlannerConfig` (tests switch it off to prove the rules are what keeps a build quiet).
- A helper block may now stand, as a last resort, in a cell of the build that is still empty (`Fallbacks.support`, second pass): two hoppers that face
  each other need it (whichever goes first needs a helper where the other one will be).
- In game (`BuildSelfTest`, `dev/RedstoneCases`): the world is watched EVERY tick; a piston that moves or a dispenser/dropper/crafter that fires while a
  block of the build is missing fails the scenario. Scenarios: observer+piston clock, hopper clock with a lock torch, dust line into a dispenser; the
  farm (plain and filtered) and the brewer get the same check.

**2. The temporary pit** (`planner/Pits.java`, setting `allow-pits`, default on): a block that must be placed while looking UP (an upward observer, a
downward piston/dropper) cannot be clicked from flat ground - every face is lower than the eyes. The plan digs 1-3 cells of plain ground next to it
(`BREAK_WORLD` kind `OPEN`, a 2-deep pit always has a step so the player can jump out), places the block from inside (with a helper block to click if the
pit shows no face), and fills every cell again (`RESTORE` steps, deepest first). Never dug: a cell of the schematic, anything that is not plain ground
(`Traits.diggable`: dirt, grass, stone, netherrack...; ore, glass, chests, plants never), a cell next to water or lava (26 neighbours), under a gravity
block or with a block hanging on it, a cell an observer watches, a cell that shares a face with a redstone part that stands. The validator checks all of
that in its own world, that every RESTORE puts back exactly what was dug, and that every pit cell is what it was at the end. In game the executor
restores with the dug block if it has it, else its usual drop (grass -> dirt, stone -> cobblestone) else a scaffold block, logs each difference
(`PitLedger`) and lists a hole that is still open at the end.

**3. Clear area IN_THE_WAY** (`planner/InTheWay.java`): plan once in a world where every clearable cell is empty (cheap, no clearing steps), collect what
that plan uses (cells acted on, the player's body at every stand, the corridor between stands, every cell within 0.3 of an eye-to-hit line), then plan
for real in the real world required to clear exactly those cells and validate it. Blocks that end up MANUAL and were not in the first plan grow the set
(at most 3 rounds), then FULL. Every plan is validated; IN_THE_WAY is never worse than FULL. Measured offline (`InTheWayTest`): the hill scene 3 cells (FULL 3),
a 144-cell hill far from the build 0 (FULL 144), a block walled in by terrain 4 (FULL 74).

**What the in-game runs added** (each one a failing run, see LESSONS.md S6-8 ... S6-16):
- *Sources last of the whole build* (`RedstoneGuard.lastNote`): a source (a clock included) waits for every other block that is no source, except what
  rests on / hangs on / watches it. Blocks that are given up for now and retried at the end (`pendingSecondChance`) hold it too, unless they can never be
  placed (`hopeless`), or are redstone / fluid refusals. It is given up once, logged, at a dead end where a stuck block itself needs a source (`relaxLast`),
  so it cannot deadlock a plan. `NoEarlyFiringTest` proves zero firings before the last block on the farm, the filtered farm and the brewer.
- *Re-plans see the world*: the guard and the validator count machines, observers, sources and TNT that already STAND like placed targets.
- *Hollow floors* (`Traits.hollow`, a hopper's bowl): the player's stand is the middle of the cell, nothing else.
- *The walker's route search* lost every step onto a slab / mud block (a stale check that compared a rounded key with the exact cost); fixed in `RouteBuilder`,
  `MudStandRouteTest` reproduces the game's own diagnosis line.

## Stage 6 audit pass: power-sensitive blocks, stuck watchdog, verification sweep, end report (LESSONS.md section 18)

### Power-sensitive blocks (the power-model audit)

**What was wrong.** The power model (`Redstone`, `RedstoneGuard.Power`, and the checker's own `RedstoneCheck.Eval`) knew sources, relays (dust, repeater, comparator),
observers, the machines (piston, dispenser/dropper, crafter) and TNT. It did not know that many other blocks change their OWN state when power reaches them. An
observer fires whenever the block it faces changes, so "power reaches a hopper" is a pulse - and the brewer fired a dispenser through exactly that (LESSONS.md
S6-17: repeater placed, two hoppers disabled, the observer watching them pulsed, the dispenser fired) while `NoEarlyFiringTest` said "no firing".

**The rule now (both models, written separately and compared by a fuzz test).** A block whose state follows power is a RECEIVER (`Redstone.Kind.HOPPER ... SKULL`,
`Redstone.isReceiver()`). When power reaches a receiver - or a machine, TNT, dust, a repeater or a comparator (`Redstone.reactsToPower()`) - every observer that
faces it pulses, and from then on gives power like any emitter (to the block behind it; strongly, so a conductor passes it on). Like the rest of the model it is a
SUPERSET: a pulse that has happened is kept on, also for an observer put next to a block that changed long ago (the game would show nothing there; the model
asks the observer to wait for the machine's missing blocks - never a wrong plan, at worst a stricter order). Consequences, all through the existing rules:
`fedBy(source)` (a source waits for every machine it reaches through such a pulse), `fireNote` (placing dust / a repeater / a receiver is refused while that would
fire a machine with unfinished surroundings), `justifyUnsafe`, the validator's `changed()` / `earlyFirings`. Doors: either half moves both
(`DoorBlock.neighborUpdate`), so power on the other half counts. Rails: powered rails chain with powered rails, activator rails with activator rails, along the
track up to 8 rails (`PoweredRailBlock.isPoweredByOtherRails`); the planner pushes the chain outwards from the rails that get power, the checker asks each rail
whether a chain leads to one that does. The copper bulb is also a machine (rule 3): its `lit` flips on EVERY rising edge, so power that arrives early can leave
it the wrong way round.

| Block (1.21.1 class) | What power does (vanilla source) | Kind in the model | Early power changes the build how |
|---|---|---|---|
| hopper (`HopperBlock`) | `updateEnabled`: `enabled = !isReceivingRedstonePower` | HOPPER | an observer watching it pulses; it stops moving items |
| powered rail (`PoweredRailBlock`) | `updateBlockState`: own power, or a chain of up to 8 powered rails | POWERED_RAIL | observer pulse; minecarts boosted |
| activator rail (same class, other block) | same, chains only with activator rails | ACTIVATOR_RAIL | observer pulse |
| doors, wood / iron / copper (`DoorBlock`) | `neighborUpdate`: power on either half sets `powered` AND `open` | DOOR | the door opens: observer pulse, and the walker's route / the standing spot change |
| trapdoors (`TrapdoorBlock`) | `neighborUpdate`: `powered` + `open` | TRAPDOOR | same (a trapdoor the player stands on drops him) |
| fence gates (`FenceGateBlock`) | `neighborUpdate`: `powered` + `open` | FENCE_GATE | same |
| note block (`NoteBlock`) | `neighborUpdate`: `powered`, plays a note on a rising edge | NOTE_BLOCK | observer pulse, noise; conductor |
| bell (`BellBlock`) | `neighborUpdate`: `powered`, rings on a rising edge | BELL | observer pulse |
| redstone lamp (`RedstoneLampBlock`) | `neighborUpdate`: `lit` (off after 4 ticks) | LAMP | observer pulse; conductor |
| copper bulb (`BulbBlock`, 8 blocks with the waxed ones) | `update`: `powered`, `lit` TOGGLES on each rising edge | COPPER_BULB (receiver AND machine) | the end state can be wrong; observer pulse |
| mob heads / skulls (`AbstractSkullBlock`) | `neighborUpdate`: `powered` (dragon / piglin heads animate) | SKULL | observer pulse |
| piston, sticky piston (`PistonBlock`) | `shouldExtend` (+ quasi-connectivity) | PISTON (machine) | blocks move; observer pulse |
| dispenser, dropper (`DispenserBlock`) | `neighborUpdate`: `triggered` (+ quasi-connectivity) | DISPENSER (machine) | fires items; observer pulse |
| crafter (`CrafterBlock`) | `neighborUpdate`: `triggered` (+ quasi-connectivity) | CRAFTER (machine) | crafts; observer pulse |
| TNT (`TntBlock`) | primes when powered | TNT | explodes; needs `/sb start confirm-tnt` |
| redstone dust, repeater, comparator | relays: `power` / `powered` | DUST, REPEATER, COMPARATOR | observer pulse |
| redstone torch | `lit` follows the block it hangs on | TORCH (a source, always taken as lit: the superset) | not modelled flipping |
| observer | pulses on a change | OBSERVER | - |
| lever, button, pressure plates, redstone block, daylight detector, target, tripwire hook, lightning rod, detector rail, sculk sensor, calibrated sculk sensor | give power (the builder's own steps and placements trigger plates, tripwires and sculk sensors) | SOURCE / SWITCH / PLATE / BLOCK | sources go LAST of the whole build, so these can only fire once everything is built |
| trapped chest, lectern, jukebox | give power only while a player uses them (open chest, page turned, record playing) | not modelled | the builder never uses them; `BreakWorldAction` refuses to open a TRAPPED chest to look inside (it would power its neighbours) and asks the owner instead |
| tripwire (string) | triggers its hook when an entity touches it | not modelled | the hook is a source (last); the builder only walks there after it |
| sculk shrieker | shrieks on vibrations; no redstone effect (`can_summon` is false when placed) | not modelled | none |
| big dripleaf | power stops it tilting | not modelled | none |
| command block, structure block, jigsaw | power-sensitive, creative-only | not modelled | on the survival-illegal list: ignored by the builder |

**Tests (every row above that is modelled has one).** `PowerSensitiveBlocksTest`: for each of the 11 receiver kinds (a) the MODEL test - a source next to the block,
an observer facing it, a dropper behind the observer: the dropper is powered - with its mutation (the same block unknown to the model: not powered) and the
"no power, no change" control; (b) the ORDER test - the source stands in the world, the dust that completes the line to the block is a target in the first phase,
a stone beside the dropper in the last: with the new rule the plan puts the stone first and the independent check finds no early firing; (c) the mutation of
(b) - planned with the block unknown to the model, the plan puts the dust first and the independent check REJECTS it (so the test can fail); plus the door's other
half, the rail chain (8 beyond the first, not 9; an activator rail breaks a powered chain), dust and a piston as watched blocks, the copper bulb as a machine.
`PowerAuditTest` walks the game's own block registry: all 79 receiver blocks map to the audited kind and nothing else is a receiver (a block class that is added
or forgotten fails the test naming the block). `RedstoneFuzzTest.whateverThePlannerBuildsWithReceiversInTheStructureTheIndependentCheckAccepts`: 300 random
structures with receivers mixed in (the planner's push model and the checker's pull model must agree).

### Stuck watchdog, three strikes (Stage 6, CLAUDE.md "THE #1 RULE" point 6)

`watch/StuckWatchdog` counts running ticks (a pause is not time) without REAL progress - a block of the schematic placed, a block of the world mined, a pit cell
filled; never scaffold (LESSONS.md R7). Setting `stuck-seconds` (default 120, 15 - 1800). It stands still while the owner's turn is on (a screen, eating, a chest that
holds items) and while only clean-up is left. When it trips, `BuildSession.onStuck` stops the action, classifies it as one of eight (`watch/StuckKind`: UNREACHABLE,
NO_FACE, MISSING_ITEM, PATH_BLOCKED, WRONG_BLOCK, SERVER_REJECTED, UNSAFE_REDSTONE, FLUID_ESCAPE), writes `STUCK WATCHDOG <kind>` to the build log and the chat,
and recovers: a strike for the block (`watch/StrikeLedger`, kept across re-plans, pauses and relogs), the click that was tried forbidden for the next plan, a plan from
the real world. Every failure of an action (`PLACEMENT_FAILED`, `ANTICHEAT_REJECTED`, `WRONG_STATE`, `JUMP_FAILED`, `BREAK_FAILED`, `UNSUPPORTED`, a re-plan caused by
the action, a walk without a way) is a strike too - none of them ends the build any more. **The third strike gives the block up**: it is left out of the next plans
(`launchPlanning`), listed at the end with the reason, and the verification sweep gives it exactly one more try. A server that turns down more than 8 actions in a build
pauses the build (`SERVER_REJECTED`) instead of being hammered. Strike-driven re-plans do not use up the `REPLAN_LOOP` guard (they end by themselves).

### Verification sweep (point 7)

When the plan has run to its end `BuildSession.finishBuild` compares EVERY schematic position with the world (block and full state, the "Exact states" rules). The
positions that differ and are not a documented limit (a block survival cannot make, a fluid escape, TNT without confirmation, a block given up three times) are
planned again - only those (`launchPlanning` already plans just what is not right) - and the loop repeats until the world matches or a round would change nothing
(`watch/SweepControl`: the same set twice in a row stops it; hard limit 6 rounds). The planner's own MANUAL leftovers get that second look from the finished world too.
Open pits (a relog or re-plan interrupted the dig) are filled again in the same sweep: the player walks out of the hole first, then the hole is a target like any
other block. The open pits are in the progress file, so even a restart of the game keeps them.

### End-of-build report, HUD, waiting for an item

`watch/LeftItem` + `watch/LeftReport`: everything left for the owner, with coordinates, block, reason (one of the eight, or CREATIVE_ONLY / PIT_OPEN / LEFT_LYING /
SCAFFOLD_LEFT / TERRAIN_LEFT) and what to do ("place a Light block of level 15", "close the gap the water would escape through, then fill it with a water bucket"). It
goes to the chat (the coordinates are click-to-copy links, Minecraft's own `COPY_TO_CLIPBOARD` click event; `/sb left` prints it again) and to
`smartbuilder/reports/left-for-you-<name>-<time>.txt`. The HUD's first line: progress %, blocks done/total, step x/y, the current PHASE and the ETA from the measured speed
(`watch/SpeedMeter`: running ticks per step over the last 40 steps; "measuring" before 6 steps); then the current action, the next spot and, while a block is
failing, `STUCK <kind> at x,y,z (try n of 3): ...`. A missing item stops the build with the exact item and count and it goes on BY ITSELF when the inventory has the
whole count again (also when a re-plan in the middle of a build finds the materials short: it waits, it does not fail; only the very first plan still fails).

### Tests added (all in game, `-Pvisible=true`, never focused, no mouse grab: LESSONS.md S6-20)

`runSelftest` scenarios: `disruptions` (the world is disturbed in the middle of one build: a finished block is broken, a wrong block appears in a cell still to be
built, a finished block is replaced by a wrong one, the item the build needs most is taken out of the inventory), `watchdog` (an action hangs: three watchdog
trips on one block, given up, one more try by the sweep, 29 of 29 exact), `relog` x 5 (the game is left and entered again in the middle of a build, during the clear
phase, with a pit open, in the middle of redstone, on a scaffold pillar; then `/sb resume`). The HUD line is checked in every build.

## Scaffold cleanup, order and cost (2026-10-02, LESSONS.md section 19)

The cleanup's order is chosen by what the executor MEASURED, not by what looks tidy (`CleanupOrderTest`):

* **Standing on a pillar that goes on below him: pillar down.** A block under the feet costs 9 ticks (5 cooldown + 1 start + 3 progress for an iron shovel on dirt - the floor
  of vanilla mining, and the fall of one block is as long as the cooldown so the two overlap). A block broken from the ground costs 11 - 13, and stepping off a 3-high pillar
  onto a ground stand cost 30 - 60 ticks of walking in the tower scenario. The owner's idea ("pillar down only while taller than reach, break the rest from the ground")
  assumed that a fall-and-land costs time; with the cooldown overlapped it does not. The ground is still used where the player already is on it.
* **Break order: least walking first.** `breakOneInReach` looks at every block that can be broken from somewhere the player can walk to, and takes the one needing the
  least walk (none, then the nearest stand), the highest first among equally far ones; `walkToTempTop` goes to the nearest scaffold top. Four towers of 12: 16 -> 10 stand
  changes, 40.3 -> 35.3 blocks of walking; the hollow tower 61.2 -> 60.1; the farm's plan is unchanged (its pillars are inside the farm). The guards (the way back to the
  ground, every other scaffold block still removable) and the independent validator judge each choice as before.

## Fluid cells, flowing fluid and bowls (Bone Bottem, 2026-10-03, LESSONS.md section 21.2)

* **Expected fluid cells (`PlanInput.fluid`).** The schematic's water and lava cells (source AND flowing levels) are listed in the plan file. The simulator knows where fluid will legitimately be, so the validator can tell a planned pool from a flood. Only SOURCE cells are placed (with a bucket); a flowing cell (`level` 1-7 or falling) is a named limit: "flowing fluid cannot be placed directly, only source blocks".
* **Where flowing fluid may go (`FluidFlow.flowCanEnter`).** Copied from vanilla `FlowableFluid.canFill`: a fluid cell: yes; a waterloggable block: NEVER (a flowing fluid does not fill a slab or a stair, only a placed bucket does); anything else only if it is passable and has no standing surface. The planner's `fluidSaferNow` judges a refused fluid again after the rescue pass, because later blocks may have walled the flow in.
* **Bowls (`BlockRules.hollow`: composter, hopper, cauldron).** The surface lies below a rim of full height. `Walk.computeMask` and `Motion.stepOk` agree: a bowl is left only onto a surface at rim height or above (a jump up over the rim), entered only from rim height or above (a drop in), and two bowls side by side are no walkway. The walker's drop into a bowl goes on to the middle of the cell (`PathFollower.DROP_PAST_EDGE_HOLLOW`).
* **Named limits still open on Bone Bottem** are listed in `BuildSelfTest.BONE_LEFT_FOR_THE_OWNER` and in the result file; none is counted as success.

## Bone Bottem follow-ups (2026-10-04, LESSONS.md BB-7 to BB-16)

* **Wet floors are no floors.** A waterlogged block whose surface lies below 8/9 of its cell (a bottom trapdoor, a bottom slab) is not standable (`BlockRulesMapper`): the feet would stand in the water, a jump cannot climb a step from there, and "never in water" would be broken. The planner and the validator read the same rule.
* **Note blocks.** A note block's state follows the block below and above it (instrument), so an observer that watches one is placed after both (`dependsOnNeighbors` UP and DOWN). With it the planner builds all 388 placeable blocks of Bone Bottem, the cluster of seven that no plan could build included (`RealBoneTest`).
* **Click surfaces of pockets.** The inside floor of a composter, hopper or cauldron (a surface sunk 2/16 or more with shallower cells on all four sides) is not a click surface; only the rim is (`ClickSurfaces.dropPockets`, `ClickSurfacesTest`). A ray from beside the block stops at the wall.
* **Two power models disagree somewhere.** `planner/io/SafePlan` (used by `PlanJob`): a plan the independent check refuses because of a power chain is planned again without the source the check names (the verification sweep places it at the end, when nothing else is left); a block the planner left to the owner that the check calls "not justified" is accepted as it is (`bone_bottem_replan2.json`, `bone_bottem_replan16.json`).
* **The owner's blocks count.** While blocks the owner must place by hand are missing (given up after three tries, water / lava sources) the power sources are left to him too (`BuildSession.launchPlanning`).
