# SmartBuilder movement (Stage 4) - how the player walks by himself

The player is taken to every standing spot of the plan by the addon itself, with the game's normal inputs only: the movement keys
(forward / back / left / right, jump, sprint, sneak) pressed through the real key bindings, and the view turned like a mouse. Nothing
sets the position or the velocity, no packet is made by hand, the tick rate is never touched. So everything the client does is
something a person at a keyboard can do, and the client stays in step with the server (no rubber-banding, no refused clicks).

Packages: `com.smartbuilder.walk` (pure Java, no Minecraft classes, unit-tested against a model of the vanilla physics) and, in
`com.smartbuilder.execute`, the thin game-facing adapter (`Walker`, `LiveGrid`, `Keys`, `PickupAction`).

## 1. One graph for planner and walker

The planner decides where the player may stand and how he gets from one stand to the next with `planner.Walk`: walk, step up 0.6
(slabs, stairs, carpets: the game steps by itself), jump up one block, drop down at most 3, never fly, no parkour. The walker uses
**the same class**:

- `LiveGrid` copies the real world around the player into a `planner.Grid` (a window of 10 blocks around the start and the goal, then
  40), translating every block with the same `BlockRulesMapper` the planner's input uses;
- `RouteBuilder` finds the cheapest walk over `Walk.neighbors` (Dijkstra: a jump costs 4, a drop 2 + 1.5 per block, a cell on an edge
  +0.3, a cell next to something that hurts +8), then pulls it tight: where a straight line between two nodes stays on flat safe ground a
  hitbox wide, the nodes in between are dropped (an open field is crossed diagonally). The nodes before a jump or a drop and the goal
  are kept: those are the exact stops.

So every stand in the plan is a stand the walker can reach, by construction. (Pillaring up / down is not walking: the plan's own
JUMP_PLACE_BELOW and BREAK_BELOW steps do that.)

**Hazards.** `BlockRulesMapper.hazard`: lava and water (any fluid cell, waterlogged plants, bubble columns), fire, soul fire, campfires,
magma, cactus, sweet berry bushes, wither roses, pointed dripstone, cobweb, powder snow, lava cauldrons, pressure plates and tripwire
are not passable for the body and not standable. So no route, no plan and no cleanup ever walks into or stands on them. Cells next to
something that hurts are legal but the route avoids them unless there is no other way. (`BlockRulesMapperTest.hazardsAreNeitherWalkableNorStandable`.)

## 2. The follower: how one route is walked

`PathFollower` gets the player's state every tick (`MoveState`: position, velocity, on ground, sneaking, sprinting, yaw, the block's
slipperiness, hunger) and returns the keys to hold (`Controls`). Four phases:

| Phase | What it does |
|---|---|
| CRUISE | "Pure pursuit": steer to a point `lookahead` blocks ahead on the route (plus 3 x the speed); forward stays held all the way, corners are cut smoothly and the point ahead keeps its place on the path when a waypoint is passed. Sprint starts on a clean straight, flat run of at least `sprintMinRun` blocks with no edge, no jump / drop, no corner near, hunger above 6, never in CAREFUL, is held (one press, one release) until forward is let go, and does not restart within 20 ticks. From a standstill he waits until the view is within 30 degrees of the heading; while walking, forward is let go only when the view is more than 70 degrees off (and pressed again within 40): a corner is an arc, not a stop. |
| POSITION | Stop on a point in ONE smooth approach. Vanilla physics is linear: with input `a` now and nothing afterwards the player comes to rest at `position + (velocity + a) / (1 - friction)`, so one more step of forward moves the rest point 0.216 blocks. APPROACH: forward stays held until pressing once more would leave him farther from the point than letting go now (then he glides; never forward again for this stop). COAST: keys off, the view turns to where it has to be (the jump / drop direction, or the look of the click that comes next). If he stands still more than the tolerance (0.11; an exact click spot 0.04) from the point, ONE correction is chosen (up to 3 ticks of taps in any of the 8 directions, none opposite to an earlier one; up to 4 ticks and partly opposing taps for an exact spot), made after a moment of standing still and with the view where it is, then he glides again. Typical result: walking stop within 0.11, exact stop within 0.05 (115 of 120 random spots in the tests). Never a tap that would end over an edge. |
| JUMP | From a standstill on the middle of the cell, facing the block, jump + forward together. The block's edge is passed only after the feet are above its top (tick 3 of the jump: 1.0013 above the floor) and the player lands about on the middle of the block (a standing jump lands 1.0 blocks from the take-off). Forward stays held, nothing else changes, until the landing; if the walk goes on, the landing tick already acts on it (no gap in the keys). |
| DROP | Press forward only while the predicted rest point is not yet 0.34 beyond the edge (the player falls when his CENTRE is 0.3 beyond it), so he steps off with almost no speed and lands in the middle of the lower cell. Nothing is pressed in the air. |

**The double-tap sprint trap.** In vanilla a second forward press within 6 ticks of the first starts a sprint, whatever the sprint key
says (`ClientPlayerEntity.tickMovement`, `ticksLeftToDoubleTapSprint`), and a sprinting player accelerates 30 % harder and jumps 0.2
blocks further. The follower remembers when forward was last pressed: the tap predictions include the boost when it will happen, and a
jump waits until the window is over (otherwise a jump onto a 1x1 pillar flies over it).

**Edge safety.** Falling off needs the player's centre to be more than 0.3 beyond the block edge. The follower keeps that impossible: no
tap whose rest point is unsupported, and a guard that brakes and sneaks (sneaking cannot fall off an edge) if the current speed would
carry the player over an edge the route does not go over. A goal that needs sneaking anyway is approached sneaking.

**Turning is not done by the follower any more.** It only says where the view should point (`Controls.yaw` / `pitch` are TARGETS). The
view itself is moved by `walk/HeadMotion`, once per rendered frame (see section 11): a critically damped spring follows a heading that
changes a little, a minimum-jerk flick (the curve of an aim) catches up when it is far away (a sharp corner), and an aim for a click is a
minimum-jerk curve that lands exactly. The movement packet of a tick carries the view the player has at that moment (vanilla `sendMovementPackets` reads `getYaw()` / `getPitch()`), so the server sees the yaw the
client walks by.

## 3. The Walker (game side)

- reads the player (`MoveState`: velocity, slipperiness and velocity multiplier of the block below, hunger), builds the live grid and the
  route, runs the follower and presses the keys (`Keys.drive`; the sneak and sprint keys are `StickyKeyBinding`s, which FLIP when the
  player uses "toggle sneak / toggle sprint", so those two are only pressed when their state differs from the wanted one);
- before every tick it checks the next 3 nodes of the route against the live world (a block placed, a floor gone, something that hurts
  appeared): a changed way means a new route;
- **getting stuck** (basic; the full system is Stage 6): no progress for 3 seconds (60 ticks) -> attempt 1: a jump, attempt 2: one step
  back, attempt 3: a new route from the real position; after that the build **pauses with MOVE_STUCK**, the exact position and what
  stands in the way (blocks, mobs). Every attempt and every walk segment is one line in the build log (`WALK ...`);
- it never breaks anything, and while the player eats (an auto-eat mod or by hand) or a screen is open everything waits.

## 4. Before planning: the approach

Farther than 14 blocks (horizontally) from the build, `/sb start` first WALKS to a spot within 5 blocks of the build, then plans from
there. (The trek - a one-way drop, a trench, water - is not part of the planning problem; planning from far away made the whole build
"unreachable" because the plan requires that the player can always get back to where the plan started.) The own walker does the whole way (there is no Baritone integration any more: removed in the standalone migration, MIGRATION.md).

## 5. The movement style (`walk/MovementProfile.java` - ALL the numbers are there)

There is ONE way of moving, the careful one. (Until Task B there were three profiles - CAREFUL, NORMAL, FAST - and an AUTO choice that picked
FAST in single-player and CAREFUL on a server. The owner decided to keep only CAREFUL: a build looks the same everywhere, and nothing is tuned
for speed at the cost of looking like a person. The module setting `profile` is gone. The unit tests still run the walker and the aim with
two faster sets of numbers, `src/test/java/com/smartbuilder/walk/TestProfiles.java`, so the algorithms are proven for a range of speeds; no other
set is shipped. The old profiles are in git history, commit `4750135` and earlier.)

| | CAREFUL |
|---|---|
| duration of a turn (Fitts's law, see section 12) | 0.10 s + 0.060 s x log2(1 + angle / 4 degrees): 1 degree 0.17 s, 20 degrees 0.26 s, 90 degrees 0.47 s (speed pass; before it: 0.12 s + 0.075 s x bits, 90 degrees 0.63 s) |
| speed limit of the view | 360 degrees per second (no frame of a 60 fps screen moves it by more than 6 degrees), acceleration at most 4500 degrees per second squared (before the speed pass: 270 and 3200) |
| shortest aim, variation of the duration of a whole turn | 0.10 s, +-15 % (one random factor per turn, never noise inside a turn) |
| how tightly the view follows the heading of the path (spring) | 9 per s |
| pause between two clicks | 2 - 3 ticks (before the speed pass: 3 - 4) |
| sprint | never |
| stop tolerance | 0.11 blocks (0.03 - 0.06 for a click that needs an exact spot) |
| stand still before a click | full stop + 2 ticks (before the speed pass: 3) |

## 6. Baritone (removed)

There used to be an optional Baritone bridge for the long approach walk (it was OFF by default). It was removed in the migration of 2026-10-04 (MIGRATION.md section 2.11): the own
A* walker walks the whole way to the build, as it already did with the bridge switched off.

## 7. Dropped scaffold blocks

A scaffold block broken from a distance drops where it stood, and is only picked up when the player's hitbox (grown by 1 block) touches
it. After every BREAK a `PickupAction` looks for scaffold-kind item entities: within the detour (setting `pickup-detour`, 3 blocks) the
walker goes to them; before the build ends there is a sweep with a bigger radius (8 blocks). What cannot be reached is written to the log
and to the final report (`LEFT LYING`). Never chased for ever (6 walks per item). Three rules that the farm test taught:

- the player stands on a SOLID cell next to the item (an item lying on the edge of a platform, its box over the void, is picked up from the
  platform), and his whole body stays inside that cell's column (0.3 .. 0.7): an item 0.1 from the edge of its cell must not send him to a
  point where his hitbox is inside the neighbouring column's block;
- during the build a pickup is only done if there is a walking way THERE AND BACK (`Walker.roundTrip`): a drop of 2 - 3 blocks to a dropped
  block would leave the plan's next spot unreachable on foot. Such an item waits for the sweep at the end;
- the sweep at the end reports what is still lying there (the session looks at the world, not at a list).

## 8. Coming down from high up

`/sb start` (or a re-plan) can begin with the player high above the ground: on top of the half-built build, or on this build's own
scaffold. The planner accepts such a start (PLANNER.md: home = the lower of the floor under his scaffold column and the lowest real walking
area). If a plan from up there still fails the independent check, the player is never asked to come down: `Walker.goDown` takes him down
by walking only (steps, one-block jumps, drops of at most 3 - the known safe way, the same graph as everywhere); if there is no such way
but he stands on this build's scaffold, a cleanup-only plan takes the scaffold down pillar by pillar; then the build is planned again from
the ground (`BuildSession.startDescent`). Only when there is neither, the build pauses with `MOVE_STUCK`, the exact position and the reason.

## 9. Clicks and packet order (what the server sees)

A click is made in the executor's own tick - the start of the client tick, before the player entity ticks and sends this tick's movement
packet - and one tick after the aim landed on the final look, so the server already knows that look (`Aim.clickNow`). The packets of a
tick are then [reply to the server's ping, click, movement], the order a real player's client produces (a mouse click is handled by
`MinecraftClient.handleInputEvents` before the entities tick). The first version sent the click from a rotation callback, AFTER the
movement packet, and GrimAC's `Post` check flagged every placement (LESSONS.md S4-13). Movement, turning and reach were never flagged.

## 10. Tests

- `gradlew test`: `HeadMotionTest` (an aim lands exactly with no overshoot or reversal at any frame rate, a new target in mid-turn continues
  smoothly, following a heading never overshoots), `SmoothWalkTest` (key flips, chatter, exact stops incl. sneaking, nothing changes in the air,
  forward held through a landing), `CornerTest` (90 / 135 degree, zigzag and S corners on a 1-wide path over a void: no edge-guard brake, no stop,
  no shake), `PathFollowerTest` (15 walks against the physics model: straight lines, stops within a tenth of a block from anywhere in
  a cell, sprint on / off, diagonal shortcut, walls and lava, jumps from all four directions, onto a 1x1 pillar, a staircase, drops of 1 /
  2 / 3, a 1-wide bridge over a void from 25 random starts, a corner at the end of a sprint run), `PathFollowerLogicTest` (waypoint
  selection, arrival tolerance, edge sneak / brake decisions, the double-tap window, the closed-form physics numbers).
  The model (`PlayerSim`) is written from the game's code (`LivingEntity.travel`, `Entity.move`, `ClientPlayerEntity.tickMovement`).
- `gradlew runSelftest`: the real game. Every scenario starts 21 blocks from the build on a rough course (`dev/TerrainCourse.java`) and
  the player walks (no teleporting): 1- and 2-block steps up, a 2-block drop, a trench to walk around, a lava pool and a pond to avoid, tall
  grass. Checks per scenario: 100 % exact state, no scaffold left, no dropped scaffold left, player on the ground, no damage, never in
  water / lava / fire, no fall over 3 blocks.
- `gradlew runServertest` + `testserver\`: the same builds on a real Paper server watched by GrimAC (see `testserver\README.md`).

### Measured in Stage 4 (dev game, single-player server thread, 20 ticks = 1 second; the owner's farm, 153 blocks, starting 21 blocks away over rough ground)

(History: these are the Stage 4 numbers, taken when FAST and CAREFUL still existed. The FAST profile has been removed since; section 12 has the numbers of the
current, careful-only movement, for the farm and the NEW AUTO BREWER.)

| Run | Steps | Blocks placed (incl. scaffold) | Building ticks | Ticks per placed block (without waiting for the executor) | Total incl. planning |
|---|---|---|---|---|---|
| Farm, FAST profile | 229 | 191 | 5656 (4 min 43 s) | 29.6 (17.0) | 291 s |
| Farm, CAREFUL profile | 229 | 191 | 6202 (5 min 10 s) | 32.5 (18.5) | 319 s |
| Farm, FAST, stopped and started again on top of the half-built farm | 152 | 121 | 4326 | 35.8 (19.4) | 323 s |
| Farm, FAST, plan from up there rejected on purpose (walker takes him down) | 178 | 121 | 4625 | 38.2 (24.8) | 376 s |

All of them: 153 of 153 blocks exactly right (full state), no scaffold left, no dropped scaffold left where the player can walk to, player on
the ground, no damage, no fall over 3 blocks, never in water / lava / fire. CAREFUL costs about 10 % more time than FAST: most of the time
is walking, jumping and pillaring, which the profiles change little; the click pause and the full stop before every click are the difference.
The same farm on the local Paper + GrimAC test server (profile CAREFUL, chosen by itself because it is a server): 229 steps, 6360 building ticks
(33.3 per placed block), 327 s, and NO Grim flag at all - nor in the 7 small builds and the 15-high tower before it (before the click-order fix
the console had 85 `Post` flags for the same runs). The server's own "moved too quickly" warnings in that console are the test harness's
teleports to the start of each scenario, never the builds.

## 11. Smoothness: how the camera and the walking are moved (Stage 4 smoothness pass)

**Measure first.** The setting `movement-trace` (self-test: always on) writes `smartbuilder\logs\trace-<time>.csv`: a row for every rendered
frame (camera yaw / pitch, player position, frame time, partial tick, the entity's yaw and previous yaw), every tick (keys, position, velocity,
yaw and previous yaw, waypoint and steering point, server corrections), every movement packet sent, and events (jump with its reason, route,
re-route, stuck, correction). `python tools\analyze_trace.py <file>` turns it into numbers; `--compare before.json after.json` prints both.

**Before (Stage 4, FAST, single-player): what the numbers said.**

| | before | cause |
|---|---|---|
| frames of a turn in which the camera did not move | 77.5 % (farm), 86.7 % (4-block test) | the view was set once per tick before `baseTick` copied yaw into prevYaw: `prevYaw == yaw` in 100 % of the frames, nothing to interpolate |
| biggest camera jump in one frame | 116 degrees | 80 degrees per tick plus +-1 degree random noise on every step |
| share of a turn done by the 20 % biggest frames | 97 % (a smooth turn: about 25 %) | 20 Hz stepping |
| key flips while walking | 12.3 per second, 14.9 per leg | POSITION re-searched the taps every tick |
| twitches within 5 ticks (forward-back, left-right, key pressed again) | 697 in 5 minutes | same |
| walking ticks in POSITION | 45 % | same |

**How it works now.**

1. `HeadMotion` (pure Java, tested without the game) moves the view over REAL time. AIM = minimum-jerk quintic from the present position,
   velocity and acceleration to the exact target (ease-in, ease-out, exact landing, no overshoot; duration = angle / profile speed, at least
   the profile's minimum, varied by a random factor per WHOLE turn, never per step). TRACK = critically damped spring, with a minimum-jerk flick
   when the target is more than 30 degrees away.
2. `Aim` applies it once per rendered frame, from `MouseMixin` (right after vanilla applies the real mouse), the way `Entity.changeLookDirection`
   does: yaw / pitch and prevYaw / prevPitch move by the same amount, so the camera shows the new view on that frame. If something else moves
   the view (a server correction, the real mouse) the head carries on from there.
3. Every tick, at the start (before the movement packet), the executor notes the view the player has: exactly one rotation per tick,
   equal to what the client really has (the movement packet simply carries it). The click is made only when the view equals the one the previous tick's packet carried (the Stage 4
   order [reply to ping, click, movement] and its 0 Grim flags are kept).
4. While he walks to a spot the view already turns to the look of the click that comes next (`Status.walk(hint, why, lookYaw, lookPitch)`, solved
   from the planned spot): while gliding to a stop it is mostly there, and the aim after the stop is a few degrees.
5. The walking is described in section 2: one approach, at most one committed correction, hysteresis everywhere, corners as arcs.

**After.** 4-block test, single-player FAST: frames of a turn with no camera movement 3 % (never more than one frame in a row: the first frame of
an ease-in), no wobble, no reversal, `prevYaw` shifted with `yaw` (camera equals the entity's yaw in every frame), key flips 3.1 per second
(6.8 per leg, 34 flips in 5 legs), 0 stops in the middle of a walk, 0 left-right-left shakes, 1 twitch (inside a fine correction at an exact
spot), 0 server corrections. The farm run before the corner fixes: frozen frames 1.8 %, key flips 3.6 per second (5.6 per leg), 26 twitches
(against 697), 12 corner brakes and 3 shakes (both fixed since, see LESSONS.md S4b-4, checked with `CornerTest` and the 4-block test).

## 12. Human aim (Task B): how fast the view turns, where it looks, how exactly he stops

(The numbers in this section are those of Task B: speed limit 270 degrees per second. The speed pass of section 13 raised the limits to 360 and shortened the
small turns; the way the aim works is unchanged.)

The owner: "the aim is still sharp". Measured on real builds before the change (section 11's trace + `tools\analyze_trace.py`, metrics `B_*`): the
view turned at up to 1800 degrees per second, one frame of a 60 fps screen could move it by 30 degrees, and a 90 degree turn took about 0.1 s.
After the change there is one movement style (section 5) and these are the numbers of the same two real builds, from the same analyzer:

| Measured in the game, one build each (farm / brewer) | Before (Task A code) | After, single-player (`runSelftest`) | After, on the Grim server (`runServertest`) |
|---|---|---|---|
| peak speed of the view | 1805 deg/s (old FAST) / 1276 (old CAREFUL) | 270.1 / 270.2 - the limit is 270 | 270.3 / 632 (see the note below the table) |
| 95th percentile of the speed | 1462 / 911 | 262 / 265 | 263 / 264 |
| biggest step of one frame of a 60 fps screen | 30.1 / 20.8 degrees | 4.5 / 4.5 degrees | 4.5 / 10.3 (same note) |
| a 90 degree turn (median of the planned durations) | about 0.1 s | 0.62 / 0.60 s | 0.61 / 0.62 s |
| aim curves that overshoot their target by more than 0.3 degrees | (not measured per curve; 1 - 6 rest-to-rest motions per build overshot, the worst by 7 - 51 degrees) | 0 / 0 | 0 / 3 (same note) |
| the view crossing a steady wanted heading by more than 3 degrees and back after a corner | 0 by the strict definition; 8 (up to 15.9 degrees) / 1 (50.5) by the first, looser one | 0 / 0 strict | 0 / 0 |
| stops that needed a correction tap | 30 of 97 / 25 of 107 (up to 3 taps) | 0 of 92 / 3 of 121; never more than ONE tap | 1 of 101 / 0 of 117 |
| stops in the middle of a walk | 0 | 0 (walking sideways at full speed for a few ticks: 1 / 9 times) | 0 |
| key changes per second of walking | 4.0 (farm, old FAST) / 3.2 | 4.9 / 4.3 | 5.3 / 4.1 |
| a key pressed again within 5 ticks while moving | 2 / 13 | 32 / 29 | 33 / 23 |
| server position corrections | 0 | 0 | 0 |
| Grim flags | 0 (earlier Grim runs) | - | 0 in the final full run (farm and brewer, 14 minutes of building) |
| building ticks of the whole build | brewer 5378; farm (Stage 4) 6202 | farm 7380, brewer 6438 (brewer +20 %, farm +19 %) | farm 7403, brewer 6578 |

Note on the 632 deg/s / 10.3 degree / 3 overshoots in the Grim brewer trace: they are one 0.3 s stretch at step 14 in which the view swung 107 degrees while the
aim curve the head had planned only wanted 16 degrees. The head noticed that the view was not where it had put it in EVERY frame of that stretch (it re-planned from
the real view each time), so something other than SmartBuilder was turning it - most likely the real mouse of whoever sat at the machine.
The trace now marks such moments (`OUTSIDE-MOVE`, and the analyzer counts them: `B_outside_moves`, `B_speed_max_deg_s_excluding_outside_moves`), so the next one can
be told at a glance. Without that stretch the same trace peaks at 270.2 deg/s.

An earlier Grim run of the same build had ONE burst of 33 flags (10 `Simulation`, 23 `TimerLimit`, all within one second, together with the server reverting one
placement); the next runs (the brewer alone, then farm and brewer again) had none. Not explained; recorded in LESSONS.md TB-14.

The honest reading: the camera is now smooth and human-paced everywhere and every stop is one tap at most, but the body steers with more key changes
than before (it walks by W A D and does not wait for the slow view), a build takes about 20 % longer, and the trace could not reproduce the "+-10 degree
sway after a sharp corner" the owner saw in Prism (the dev game had none by the strict metric). Watch it in Prism with `movement-trace` on and send the file
if it still sways: `tools\analyze_trace.py` measures it.

### 12.1 How long a turn takes: Fitts's law with hard limits (`walk/MovementProfile.turnSeconds`, `walk/HeadMotion`)

`T = a + b * log2(1 + D / W)` with a = 0.12 s, b = 0.075 s, W = 4 degrees: a small correction is quick, a big turn slower, and the growth is logarithmic like
a hand's. A turn is never planned so short that its peak speed (1.875 x average for the ease-in / ease-out curve) passes 270 degrees per SECOND or its
peak acceleration 3200 degrees per second squared, so at any frame rate no frame moves the view by more than 270 / fps. Three things make the limit a
guarantee and not a hope (LESSONS.md TB-2, TB-3):
1. the limits are HARD in the choice among candidate durations (a curve over a limit costs far more than any overshoot); an overshoot up to 0.25 degrees is
   free; a curve much longer or shorter than the hand's duration costs a little (1 per e-fold) and the CHEAPEST of all candidates wins;
2. the stepper (`HeadMotion.step`) slows the curve's clock when a frame would move the view further than limit x dt - the same path, walked at the limit;
3. `HeadMotionTest`: random targets every tick (a new aim or a new heading), at 30, 60, 144 and 240 fps, for every profile: the speed never passes the limit.

### 12.2 Where the view looks while he walks (`walk/PathFollower.steer`)

- The BODY goes to a point 0.6 blocks ahead on the path (plus twice its speed) by the W A S D combination whose direction is nearest to it, whatever way the
  view points (never backwards); a combination is kept for at least 3 ticks unless it is more than 35 degrees off. So the path is followed exactly however
  slowly the view turns, and there is nothing to swing wide of a corner.
- The VIEW looks 3 - 3.2 blocks ahead along the path, measured from the player's projection on the path (a chord from the player changes with every bit of
  sideways error and made the sway), with a gentle pull back to the path (12 degrees per block of error, at most 6). So it turns once, early, and spreads the
  turn over the approach. On a short hop to a spot whose click look is known it turns to that look at once.
- From a standstill in front of a long straight run (6 blocks or more) that starts more than 60 degrees off, he turns first, then walks.
- (The profile's `lookahead` number is not used any more.)

### 12.3 Stops: one approach, at most one tap (`PathFollower.position`, `bestApproachCombo`)

- "There already" means within the tolerance plus what ONE tap moves: 0.216 blocks walking, 0.065 sneaking (a stop that is further away gets an approach).
- The approach presses the combination that leaves him nearest the point after he glides to a stop; the one being held keeps a small lead over the other
  pressed ones, never over letting go. A profile that must not sprint cannot press forward again for 6 ticks after letting it go (vanilla would start a sprint),
  so whatever lets go of forward while it is held pays for the part of its error that one tap cannot fix - but only when a forward combination really
  improves the rest point (Grim run: with the view facing away from the point, a price on every option without forward made a combination that went the wrong
  way win, and he walked 13 blocks into a wall).
- A stop that ended more than one tap away gets ONE press of two ticks instead of two separate taps.
- A "correction tap" in the metrics is a movement key pressed from (nearly) standing still after the approach ended; a press while he is still moving is the
  approach going on.
- The stuck alarm of the final approach: no progress of 0.15 blocks for 60 ticks (3 s) is STUCK - moving with keys pressed while not getting closer (sliding along a
  wall) is not progress, only gliding with the keys off is - and so is being 2.5 blocks further from the point than he has been (the walker then re-routes).
- When the click is not visible from the spot he stands on, and he is further than 0.04 blocks from the planned spot, the action walks to the exact spot first (the
  plan's line of sight holds for an eye 0.03 off): `BreakAction` and `PlaceAction`, threshold = the walker's tolerance.
- When the click does not exist even from the exact planned spot (100 ticks of waiting), `BreakAction` names the stand it failed from and the next plan is told not to
  break that block from there (`BreakVeto`, PLANNER.md 'Task C'); `PlaceAction` names the neighbour it could not click (`unclickable`). The plan cannot come back identical.

### 12.4 Pillaring: nothing turns in the air (`ClickSolver.topFaceForJump`, `JumpPlaceAction`)

The eye rises more than a block between standing and the click, so a look at a point ahead of the player walks off the block on the way up, and a hand
cannot turn in the three ticks the click works in. The look is solved for the eye at the height of the click (straight below it, or a quarter block towards
the facing the block needs), accepted only if the same look from the standing eye is on the block too, and the steepest one wins; its yaw stays the yaw he had
when the aim began. The view goes there BEFORE the jump (a 0.4 s turn) and stays.

### 12.5 Turning between clicks: measured, not changed

55 % of the turning of a plan is between clicks from the same stand (farm 5133 of 9373 degrees), but the plan is already close to a sweep: the best possible
order of the clicks of one stand, ignoring every dependency, saves at most 13 % of that turning (farm) and 4 % (brewer). The planner's turn price
(`cost-turn`, per degree between two clicks) lowers the farm's turning by 3 % at 0.05 and adds scaffolds, so it stays an option and is off. What turning is left
is walking between stands and what the blocks force.

### 12.6 Measuring it yourself

```
gradlew runSelftest -Ponly=farm+full,brewer                 the two real builds (movement-trace is on in the self-test)
python tools\analyze_trace.py <run-selftest\smartbuilder\logs\trace-....csv>            all numbers of one build
python tools\analyze_trace.py --json out.json <trace>  and  --compare before.json after.json
```
`tools\baseline\before-taskB-*.json` and `after-taskB-*.json` are the numbers of the table above. In Prism: switch `movement-trace` on in the module's Build
settings, build, and send `smartbuilder\logs\trace-<time>.csv`.

## 13. Speed pass (2026-09-28): the owner found the careful movement "insane slow"

**What was measured first** (step logs and traces of the farm and the brewer, the numbers in LESSONS.md section 15): a placement step took 19.8 ticks on
average (about 1 s) although the click itself is one tick; a flat walk took 11.7 ticks plus 4.62 per block (4.63 is full walking speed, so the cruising
was already at the limit and the FIXED cost per walk was the problem); the planned aim curves added up to 20 % of a build.

**What was changed** (no new behaviour, nothing the server sees is different: one click per tick at most, after the view was sent, in the order
[reply to the ping, click, movement]):

1. The bookkeeping phases of a step no longer end their tick: `PlaceAction`, `BreakAction` and `JumpPlaceAction` hand over to the next phase in the
   same tick (`advance`, at most 8 phases per tick), and `BuildSession` starts the next step in the tick the last one ended. `Aim.step` leaves the
   tick's rotation to the caller when the view is final, so the click can follow in that very tick. A click's acknowledgement is looked at in the
   tick of the click (it used to be one tick later). Together: 5 - 6 ticks less per placed block.
2. Numbers in `MovementProfile.CAREFUL` (section 5): turn speed limit 270 -> 360 degrees per second, acceleration 3200 -> 4500, Fitts 0.12 + 0.075 x bits
   -> 0.10 + 0.060 x bits (a 90 degree turn 0.63 s -> 0.47 s, a 5 degree correction 0.21 s -> 0.17 s), shortest aim 0.12 -> 0.10 s, pause between clicks
   3 - 4 -> 2 - 3 ticks, settle time at a stop 3 -> 2 ticks. No frame of a 60 fps screen moves the view by more than 6 degrees (was 4.5); the
   speed limit (360) is still below the unit tests' FAST set (440) and about that of their NORMAL set (340).

**Result** (`runSelftest`, single-player, same scenarios, building ticks = 20 per second; before = the last complete run of the verification pass):

| Scenario | before | after | |
|---|---|---|---|
| owner's farm (153 blocks) | 7797 (40.6 per placed block) | 5745 (29.9) | -26 %, 398 s -> 295 s in all |
| NEW AUTO BREWER | 5878 (69.2) | 4293 (50.5) | -27 %, 302 s -> 222 s |
| 15-high tower (pillar up and down) | 914 | 608 | -33 % |
| hill / sand and gravel / pond inside (clearing) | 3324 / 3402 / 3093 | 2403 / 2392 / 2265 | -28 % / -30 % / -27 % |
| observer stack / chests / repeaters / stairs / slabs / hopper / doors | 296 / 150 / 378 / 433 / 221 / 144 / 246 | 246 / 111 / 263 / 336 / 149 / 96 / 162 | -17 % ... -34 % |

All of them 100 % exact as before (farm 153 of 153, brewer 61 of 62 + the named FLUID_ESCAPE limit), 0 server position corrections, no damage. On the Grim
server: 11 scenarios incl. farm (5480 ticks, was 7403 in Task B) and brewer (4630, was 6578), all exact, 0 corrections, 0 Grim flags during any build (one
`Timer` flag one second after joining, before the first command: Grim was still loading its block mappings).

**Where the time goes now** (farm + brewer): walking 46 % (a flat walk = 10.6 ticks fixed + 4.85 per block; of the fixed part about 6.5 ticks are the end of the
walk: the glide from the last key to a standstill and the settle time), placing 27 % (12.6 ticks per step), breaking 17 % (vanilla makes a player wait 5 ticks
after every finished break), pillaring 10 %.

**Not changed, and what each would be worth** (estimates from the same traces; each needs its own run of the whole acceptance suite):

| Idea | Worth | Cost / risk |
|---|---|---|
| Do the next step's aim while the server still answers the last click (2 - 3 ticks per placed block are only waiting) | about 9 % of a farm, more on a server with ping | the session must hold two steps at once; a rejected click has to be handled while the next is under way |
| Brake with the back key at the end of a walk instead of gliding (about 4 ticks) | up to 7 % | changes how every stop looks |
| Walk backwards / diagonally when the way is behind the view (the follower now waits until the view is within 105 degrees; in 13 % of the walks it waited 5 - 14 ticks) | about 2 % | changes how walks look |
| Sprint on straight runs of 6+ blocks | about 1 % (walks average 4.2 blocks) | a sprint is visible to anti-cheat rules of its own; reintroduces a feature the owner deliberately removed for its own sake, not for speed |

Done in speed pass 2 below: settle time at a stop 2 -> 1 tick, turn speed 360 -> 420 degrees per second, click delay 2-3 -> 1-2 ticks.

## 14. Speed pass 2 (2026-09-29): "i just want it to be fast, do anything you like"

Pushed the turn numbers close to the unit tests' own FAST reference profile (`TestProfiles.FAST`, whose numbers ran for real in Stage 4 - single-player
AND the Grim server, 0 flags - before the owner chose one style for every build): `MovementProfile.CAREFUL` minTurnSeconds/fittsA 0.10 -> 0.085,
fittsB 0.060 -> 0.057, maxTurnSpeed 360 -> 420 deg/s, maxTurnAccel 4500 -> 5800, headSpring (how tightly the view follows the path while walking)
9 -> 12; click delay 2-3 -> 1-2 ticks; settle time at a stop 2 -> 1 tick. Left alone on purpose: sprint (never) and the walker's stop / backward-walk
behaviour - see the table above for why.

**Result** (`runSelftest` then `runServertest`; "pass 1" is section 13's own numbers; "before either pass" is Task B):

| Scenario | before either pass | pass 1 | pass 2 |
|---|---|---|---|
| owner's farm, single-player | 7797 ticks (398 s) | 5745 (295 s) | 5130 (264 s) -34% overall |
| NEW AUTO BREWER, single-player | 5878 ticks (302 s) | 4293 (222 s) | 4191 (217 s) -29% overall |
| owner's farm, Grim server | 7403 ticks | 5480 | 5255 -29% overall |
| NEW AUTO BREWER, Grim server | 6578 ticks | 4630 | 4429 -33% overall |

All exact as before (farm 153/153, brewer 61/62 + the named FLUID_ESCAPE limit), 0 server position corrections, no damage, `gradlew build` 313 tests
0 failed. On the Grim server: 0 Grim flags in the WHOLE run this time, including the incidental startup `Timer` flag (before any command) that every
earlier Grim run of this project had shown once - never chased, since it fires before the addon does anything.

## 15. Speed pass 3 (2026-10-02): taking the scaffold down

The owner: scaffold removal is "far too slow ... it can be sped up significantly". Measured first, then changed (LESSONS.md section 19.1 has every finding and the
idea that did NOT work). `CleanupClock` puts every tick of every scaffold break - and the walk to it and the pick-up after it - into exactly one category;
the table is in the build log ("scaffold cleanup: ...") and in `selftest-result.txt`.

### The vanilla floor (1.21.1 `ClientPlayerInteractionManager`)

A block is broken by 1 START call + N progress calls (the break delta, a float, is added once per call until the sum reaches 1.0), and after EVERY block
finished by progress `blockBreakingCooldown = 5` runs down - only by calls of `updateBlockBreakingProgress`, one per call, and only while the crosshair is
on a block that is not air. An instant break (delta >= 1) has no progress, no STOP packet and no cooldown. So the floor of a block, with the tools carried:

| Scaffold block + tool | delta per call | calls | floor per block |
|---|---|---|---|
| dirt + iron shovel | 0.4 | 3 | 5 + 1 + 3 = **9 ticks** (Stage 3 said "about 3": the cooldown and the start call were missing) |
| netherrack + iron pickaxe | 0.5 | 2 | 5 + 1 + 2 = 8 ticks |
| cobblestone + iron pickaxe | 0.1 | 10 | 5 + 1 + 10 = 16 ticks |
| dirt + Efficiency V shovel | >= 1 | 0 | **1 tick** (instant, no cooldown) |

The server only accepts a STOP when `delta * (server ticks since START + 1) >= 0.7`, so nothing may ever send the STOP early: a client that finishes by the vanilla rule
always satisfies it (`BreakMath`, `BreakMathTest`), and `MiningFlow.tooSoonToFinish` keeps it true after a client stall (R79).

### What changed

1. **The cooldown runs while the player turns, falls and walks** (`MiningFlow.burnCooldown`): the same call a held mouse button makes, only while the cooldown is above 0, so it can never start a block that was not meant.
2. **Pillar down is at the floor**: the look at the top of the block under the feet prefers a ray that goes on into the block below (`ClickSolver.topFaceDown`), so the cooldown also runs during the fall: 9 ticks per block (it was 19).
3. **No waiting for the server's answer**: the next step starts at once, the answer is checked while it goes on (`ExecContext.pendingBreaks`); a block that comes back is a re-plan.
4. **Pick up once per pillar**, with a real detour measure; an item far out of the way is given up at once (it was 38.8 % of the whole cleanup).
5. **Fastest scaffold block and tool** by the break delta incl. Efficiency (`BreakEstimate`, `ScaffoldChoice`), shown in `/sb materials` with its ticks per block.
6. **Order**: standing on a pillar that goes on below - pillar it down (cheaper than walking off: measured); otherwise the break needing least walking, nearest scaffold top first (`Fallbacks.cleanupTemps`).
7. The same overlap (cooldown burned while turning, deferred server answer, no VERIFY / PICKUP phase) in `BreakWorldAction` (wrong blocks, clear phase).
8. **Real-time guards for the anti-cheat** (found by the first Grim run, LESSONS.md SP3-9): GrimAC's `FastBreak` measures the REAL time from the packet that finishes a block to the packet that starts the next (vanilla: 6 ticks = 300 ms) and flags when starts keep coming under 275 ms. The overlap had let a start come 5 ticks (250 ms) after the finish, one flag, the server put the block back. Now the cooldown burn makes no call in the tick that finished the block, and the start call waits until 290 ms of real time have passed (`MiningFlow.tooSoonToStart`; it never waits when the ticks are on time), the stop call until 0.4 of a tick under the vanilla break time (`BreakMath.minProgressNanos`). Cost: about 8 ticks on the tower of 10 (86 -> 94), nothing measurable on the farm.

### Result (`runSelftest` and `runServertest`, same scenarios, before = commit ad4f5dd; the farm varies by about 10 % from run to run, because the drops roll and the walks differ - the range of the four runs made on the final code is given)

| Scenario | before | after | |
|---|---|---|---|
| tower of 10 (8 scaffold blocks, all under the feet) | 249 ticks (12.5 s) = 31.1 / block | **94 - 95 ticks (4.7 s) = 11.8 / block** | 2.6x |
| tower of 10, netherrack + iron pickaxe chosen | - | 87 - 88 ticks = 10.9 / block | |
| tower of 10, dirt + Efficiency V shovel | - | 61 - 62 ticks = 7.6 / block | (4x) |
| owner's farm, 41 scaffold blocks (19 under the feet) | 1474 ticks (73.7 s) = 36.0 / block | **887 - 977 ticks (44 - 49 s), average 924 = 22.5 / block** (single-player 887 and 977, Grim server 931 and 902) | 1.5 - 1.66x, average 1.6x |
| NEW AUTO BREWER, 21 scaffold blocks | - | 516 - 585 ticks = 24.6 - 27.9 / block | |

Where the farm's cleanup went (ticks; measured on the first run after the speed-up, 889 ticks, before the anti-cheat guards of item 8 which changed nothing measurable; "turning while the cooldown ran" is turning that now costs no extra time):

| | before | after |
|---|---|---|
| walking to the spot | 204 | 131 |
| tool / standing still / finding the click | 25 | 16 |
| turning to the block | 206 | 156 |
| turning while the cooldown ran (overlapped) | - | 137 |
| vanilla break cooldown (not overlapped) | 205 | 32 |
| start call | 41 | 41 |
| mining progress | 82 | 123 |
| waiting for the server | 82 | 0 (checked while the next block goes on) |
| falling / landing | 57 | 19 |
| drop pick-up | 572 (42 pick-ups) | 234 (12 pick-ups) |
| **total** | **1474** | **889** |

**Honest reading of the numbers.** The pure-mining floor of this farm's 41 dirt blocks is 41 x 9 = 369 ticks. The 19 blocks that are broken from under the feet are at the floor (9 each); the
blocks broken from the ground cost 11 - 13 each, and what is left over is the walk between pillars (131), the first turn at each pillar, and the pick-ups (234). That is 1.6x faster on average (1.5 - 1.66x), not the 2x asked for,
and 2.5x the floor, not within 25% of it. What the data says is no longer slow in this phase is the BREAKING; what remains is distance and drops, and the one big lever left is the TOOL: with an
Efficiency enchanted shovel the same tower is 4x faster (instant breaks have no cooldown). Ideas measured and NOT kept: not waiting for a drop whose pickup delay is nearly over
(231 ticks of pick-ups instead of 137), and breaking pillars from the ground (11 - 13 per block plus 30 - 60 ticks of walking, versus 9 per block standing on the pillar).

## A key that moves nobody (2026-10-04, LESSONS.md BB-5, BB-8, R95)

* The final approach picks the key combination from a free-space model (`PathFollower.bestApproachCombo`). A scaffold column or wall beside the stand point is not in that model: Bone Bottem stood 0.29 off its line and pressed forward into a dirt column for 60 ticks. `watchBlocked`: a combination that moved the body less than 0.004 blocks for 4 ticks is left out of the choice until the body has moved 0.12 from where it was banned; forward + a side slides along the wall (`PathFollowerTest.anApproachAgainstAWallBesideThePointSlidesAlongItInsteadOfPressingForEver`).
* A drop INTO a bowl (composter) goes on to the middle of the cell (`DROP_PAST_EDGE_HOLLOW = 0.47`), and the walk graph knows the bowl rules (LESSONS.md BB-5).
* Grim, Bone Bottem: one burst of 10 `Simulation` flags (offsets .0073 to .0011, falling by 0.91 per tick) during a standing step-up jump in one of three runs; the identical rerun and the full server suite had none (LESSONS.md BB-15, TB-14).


## Stage8 precise-stop correction (2026-10-20)

Exact placement stops keep their requested tolerance; they never use the ordinary2.5x loose arrival. A residual smaller than half a sneak tap can lie between every fixed-heading WASD point. After the bounded fixed-heading search and one corrective turn, one two-heading maneuver may use a supported, collision-checked intermediate point inside the same standing cell. It re-solves the second tap from the actual stop, then placement re-solves its required view. Both legs use swept body clearance; the native adapter offsets the body to the supplied future pose. No position, velocity, packet or tolerance override is used. Twelve recorded observer-pocket headings pass, and native SP tick20377 exercised it before observer109,-57,4013 was placed with0 retries/replans. Lava clearance uses a separate pre-pour live check and nearby valid stand, documented in FLUIDS.md.
