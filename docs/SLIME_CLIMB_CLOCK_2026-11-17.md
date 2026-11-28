# Slime1 scaffold funding and early-crafter investigation

## Checkpoints

- ee3833f preserves all supplied working-tree changes before the investigation.
- 4fcb4e4 and dddfa43 implement the first safety changes.
- 805583e keeps the strict Slime machine watcher through final power placements.
- f00c67a preserves the established independent final TNT phase.
- f53b9b0 fixes ground recognition on the raised grass foundation.
- f2b1c8e repeats preflight after a pickup before entering execution.

## Root causes

The old reserve boundary ended at the next scaffold break. A break acknowledgement says the block disappeared, but its dirt item can fall beyond walking reach. The archived Slime continuation's steps 262–423 consume 61 dirt before reaching ground again. It requires 65 with the normal reserve of four even if every elevated drop is lost. The new pure-Java ScaffoldBudget counts those placements, preserves inherited owned supports and records ground returns. It never gives an elevated break inventory credit. Ground pickup checks a real walking return, and loose MaterialStock stock must satisfy the next climb. The executor physically returns to ground where the plan's budget relies on that return. Startup, commands, UI rows and collect-list rows use that demand. A one-item minimum buffer applies when the configured reserve is zero.

The historical live log identifies the first firing at tick 22032, immediately after step 400 of replan 3 placed the north-facing observer at 104,-58,6007. It completed the clock with the south-facing observer at 104,-58,6006. Its rear output strongly powered concrete at 104,-58,6005, beneath the crafter at 104,-57,6005. Step 401 added the west-facing observer at 105,-58,6006. It watched the clock and its rear output powered concrete beneath the second crafter at 106,-57,6006, firing at tick 22088. Step 402 added the south-facing observer at 105,-58,6005, whose pulse powered concrete below the third crafter at 105,-57,6004, firing at tick 22144. The hoppers changed as effects of those pulses. The initiating placement was a clock-closing observer.

Both power models missed propagation from an observer's POWERED state into another observer watching it. Both now propagate that chain. Vanilla 1.21.1 ObserverBlock.getStateForNeighborUpdate, ObserverBlock.scheduledTick, RedstoneView.getEmittedRedstonePower and CrafterBlock.neighborUpdate were read from the exact Yarn source jar in the Loom cache. CrafterBlock only reads its own position. Both models had incorrectly given it dispenser-style quasi-connectivity as well. Relaxing source order can still allow inert support placement, but any placement newly powering a machine must satisfy the whole-construction gate. Omitted pending construction survives recovery exports. The independent checker also checks that gate.

## Verification

The complete build on f53b9b0 passed in 18m11s. All 781 tests ran, with zero failures and one skipped. Evidence is build/slime1-raised-ground-build.out. The subsequent one-line preflight correction passed scaffold budget, scaffold recovery, Slime clock and real farm/brewer early-firing tests in build/slime1-preflight-repeat-tests.out.

The first visible native run is a failed run. Its capped case stopped on ground, but its initial ground-height calculation exaggerated the required stock, and its following funded scenario inherited the paused capped session. Its three older fixtures finished exactly. It recorded seven Simulation flags during Bone Bottem's return from a refill trip. Evidence is build/grim-slime-climb-clock-1.result.txt and .server.log. The second run was intentionally closed after identifying the preflight callback state mismatch, and its result is INCOMPLETE. Neither is acceptance.

The current corrected run is build/grim-slime-preflight-repeat-1.out. Its capped eight-dirt Slime case stopped before placing anything, with “need 117 more dirt” and a 125-dirt full-plan climb requirement. The funded case had 384 dirt available and reached 533/566, with minimum 302 dirt while elevated and zero machine firings. Every one of its 21 machines was watched. It stopped after three identical movement failures beside the upper chest at 105,-33,6009. The walker initially missed a 0.025-tolerance stand at 106,-35,6009 by about 0.04, retried with a jump, then found itself at feet cell 106,-33,6009 with no route back to that stand. Two replans returned the same failure. It left 78 scaffold blocks. This is a failed full-build check, and the three-attempt project rule prevents repeating speculative fixes at that failure.

The corrected native run finished at 23:29 on November 17 with SERVERTEST RESULT: FAIL. Farm is 153/153, brewer 62/62 and Bone Bottem 425/425, all with zero temporary blocks and zero early firings. Slime remains 533/566 with 78 temporary blocks and zero early firings. The result contains seven Grim Simulation flags, again during Bone Bottem's return from refill. They occur immediately after step-up jump onto 111,-55,4011 on the way to the waterlogged slab at 112,-56,4007. Evidence is build/grim-slime-preflight-repeat-1.result.txt, .server.log, .trace.csv and .out. Every test case ran to its result writer and the managed Paper server shut down.

The final package/release checks passed with build --offline -x test in build/slime1-final-release-check.out. This explicitly skipped tests because the complete 781-test run had already passed before the one-line preflight callback fix, which then passed the focused tests. A clean integrated selftest, complete unit rerun after that final correction, UI screenshot audit and Prism deployment remain outstanding. No release completion is claimed.

## Owner testing

Close Minecraft. Open PowerShell and run the following to build and copy the current development jar.

```powershell
cd D:\Tools\lipriv2
.\gradlew.bat deployToPrism
```

Open Prism, choose the 1.21.1 instance, disable the other printer addon for the test, and launch. Load Slime1 in Litematica. Use /sb materials or the Materials tab to inspect the dirt requirement. With less than the requirement and no accessible restock source, /sb start should stop on ground and name the missing dirt. The upper-chest movement blocker means this revision is not accepted for unattended completion.

## STAGE REPORT

Built and checkpointed the segment budget, ground stock gate, shared material display, observer propagation corrections, cross-replan construction gate and strict Slime machine/dirt watchers. The capped scenario successfully refuses the climb. The funded Slime scenario reached the upper chests without exhausting dirt but did not complete.

Test evidence covers a full passing 781-test build before the final one-line callback fix, focused passing regressions after that fix, and a passing final package/release check with tests explicitly skipped. The corrected visible Grim run is FAIL. See the exact fixture counts and seven flags above. No existing test assertion, timeout, fixture or Grim threshold was loosened.

Known blockers are the repeated upper-chest movement failure and the repeatable Bone refill-route Simulation burst. The incomplete Slime run has not exercised final activation, so zero observed firings is evidence for that executed prefix only. The chosen stocked test uses 384 dirt and one minimum buffer item at reserve zero. More exact drop collection can reduce the conservative segment stock requirement in a later verified change.

The owner's optional Prism testing steps are above. Disable the other printer addon during that test because two active builders can conflict. This revision is not accepted for unattended completion.

## Upper-chest and refill-climb follow-up

The funded Slime recording stopped at 533/566 with 78 owned scaffold blocks. The first failure was a single-node walk for step 563, the south-facing left chest at `105,-33,6009`. The floor was dirt at `106,-35,6009`. The precise crouched stop was `106.34,-34.00,6009.69` after the executor moved the planned point clear of the placement cell. At tick 18909 the walker was in `POSITION 0/0 COAST`, at `106.359568115,-34.000000000,6009.658569782`, and switched to its hard stop with zero taps. Both candidate corrections were outside the old centre band. The generic recovery then released sneak and jumped forward. At tick 18919 the player's bounding box overlapped the rim of the hopper at `105,-34,6009` and landed one block above the dirt stand.

The next two failures were cleanup walks at 23:02:49 and 23:04:45. Both started near `106.23,-33.00,6009.89` and returned `NO_PATH` before a movement node was followed. Both requested the same floor and also targeted that dirt block for an underfoot break. The traces show dirt in place and the hopper rim supporting the player. The chest collision shape did not prevent the original walk.

The walker now permits a crouched correction through the open side of the tread while checking support and sweeping the body along both legs. A failed precise stop on that tread goes back to planning without a blind jump. Failed target and floor pairs are carried in the planner export and checked by independent validation. The 78-block recovery snapshot replays the old first cleanup step and verifies a removal plan that avoids it. After a terminal walking failure, the executor tries one independently validated removal-only plan and logs the coordinates of scaffold that remains.

Bone Bottem's two recorded Simulation bursts begin after the same step-up onto `111,-55,4011` from `111,-56,4012`. At tick 14181 in the second run, the player pressed forward with roughly 0.01925 blocks between the body and the ledge. The 0.0196-block air push hit the ledge and vanilla cleared the clipped axis before the feet rose over it. No placement or mining packets were sent in the flag window. The recorded take-off reproduces the collision in the movement test. The walker now skips that first airborne push when a live collision sweep shows that the push is blocked. Existing low-ceiling jumps retain their earlier timing when the sweep is clear. Native testing is needed to establish whether the change resolves the Grim flags.

On November 21, two fresh visible Bone runs finished 425/425 with zero Grim flags. The next run stopped at 22:45:46 after the dev window briefly took focus. The callback logged `NOACTIVATE=true, TOOLWINDOW=true, APPWINDOW=false`; the initiating Windows event was not captured. The dev window now disables desktop input through Win32 before it is revealed, and the desktop audit also fails if the window is re-enabled. The automated harness still drives Minecraft through its own controls. The aborted run ends the consecutive-pass count.

The November 22 visible attempt reached the funded Slime setup with the watch-only window active. Grim's bundled packet reader rejected the 1,405-byte shulker command, Paper reported a 2.605-second stall, and the server recorded 132 TimerLimit flags while the client was starting the funded case. The client trace begins the burst at tick 183 during planning with movement keys released. A setback returned the player to the walking course, where the funded run failed preparing a refill pool. The owner stopped the test during the farm. The timing evidence does not isolate what caused the stall. Remote fixture packing now limits the length of each shulker command to 1,024 bytes and preserves the exact stock and the four-slot inventory reserve. The focused packing regression passes.

The November 24 unit build passed. In the following incomplete visible run, the server log recorded no Grim flags through the archived portion. Farm and brewer completed exactly. Slime stopped at 0/566 because an interrupted November 22 build had left a `BUILDING` water-pool claim at `78,-60,6005`. The new fixture had cleared its walls and seed cells, but the saved record still bypassed discovery of the course's water at `93,-61,6005`. Recovery now returns to source discovery when every cell in the saved pool's above-ground footprint is loaded and empty. An unloaded cell, remaining wall, or remaining water keeps the recovery path in place.

The next visible run found the course's source and reached 523/566 in Slime. The watchdog opened a replan while the player was crouched at `101.5014,-49,6003.1283`, overhanging a tread. The planner was given the air column `101,-49,6003` even though the player's foot box rested on `101,-50,6002`. It stopped with 25 scaffold blocks, all listed in the log. Plan exports now use the supporting tread when vanilla reports a floor one block down and the column under the centre is air.

The same visible run finished the farm at 153/153 and the brewer at 62/62. Bone stopped at 330/425 after repeated failures at the crouched stand `110.50,-57,4015.12`, on floor `110,-58,4014`, for scaffold at `110,-58,4015`. It recorded the veto and removed its scaffold. The executor had gone straight into terminal cleanup after the walk's internal retries. Precise final steps now report the failure to the executor so a new stand veto can trigger replanning before the terminal retry count is reached. This run had zero Grim flags and zero focus or mouse captures, and it failed schematic acceptance.

On November 25 the visible run placed the original upper chest at `105,-33,6009` from another stand with zero retries. Slime finished 557/566 with zero temporary blocks and zero early firings across 21 machines watched through the final placement. Farm finished 153/153. Brewer finished 62/62 with the creative-only light excluded. Bone finished 425/425 with all scaffold removed. The desktop audit recorded zero focus or cursor capture across 79,740 observations.

The interrupted Slime snapshot reproduces the new failure at cobweb `105,-40,6005`. The first replan followed a crafter click miss at `106,-57,6006`, and built that crafter from another face. Its access check accepted the west glass at `104,-40,6005` by replacing the cobweb's direct witness with a speculative scaffold approach to the unbuilt north glass at `105,-40,6004`. That glass was never brought into usable click geometry before the cobweb was handed off as enclosed. Four observers and two levers stayed behind the early-firing gate, leaving two piston heads missing as well.

Bone recorded five new Simulation flags at ticks 15899–15900. At tick 15893 it placed dirt `110,-58,4015` while crouched beyond the edge of the packed-ice tread at `110,-58,4014`. Both blocks then supported the player's footprint. The return walk started on tick 15896, crossed the seam, and changed its retained horizontal speed from about 0.546 to 0.892 of the pre-drag speed as support switched to ice. The five reports followed that transition. Ground contact stayed true, and no jump or break occurred in the interval. The packet and input trace is in `build/bone-riser-grim-2026-11-25.csv`. This burst occurred in a different movement sequence from the earlier airborne clip at `111,-55,4011`.

The next full unit build passed with both recorded planner replays. The visible run placed the cobweb and reproduced the original upper-chest approach successfully. It reached `106.35,-34.00,6009.70` over `106,-35,6009` without jumping and placed the chest at `105,-33,6009` on the first attempt. The first post-restock plan reported the hopper at `105,-55,6005` as enclosed. The next movement veto triggered an independently validated replan, which placed the lower supporting hopper and then the missing hopper from a new stand.

Slime finished at 564/566 with zero scaffold and zero server corrections. The missing cells were the north-facing sticky piston heads at `107,-41,6007` and `107,-37,6007`. The schematic requires powered levers at `108,-40,6009` and `108,-36,6009`. Vanilla installs a lever unpowered, and the executor currently accepts `powered` as transient without a lever follow-up. The heads are generated by piston movement and cannot be placed as inventory blocks.

The same run caught 12 early crafter triggers while watching all 21 machines through the last placement. At tick 32024, placing observer `104,-58,6007` closed the lower clock. The observer at `104,-58,6006` powered at tick 32026 along with the crafter at `104,-57,6005`. The upper clock was still missing the observer at `103,-56,6001`, which was placed at tick 32480 and triggered its own crafters two ticks later. The planner's whole-build power gate counts other power sources separately from unfinished construction. This allows one installed clock to start while another circuit and other final blocks are pending. In vanilla 1.21.1, `ObserverBlock.getStateForNeighborUpdate` schedules the first pulse two ticks after the watched-side update.

Farm and brewer passed at 153/153 and 62/62. The all-schematic run was interrupted after Bone started. Its Bone plan omitted the flagged dirt placement from the ice tread. A separate five-run Bone series retains the same build and acceptance checks.

## November 26 hopper replay checkpoint

The saved post-restock snapshot has 481 pending targets and 81 correct blocks already in the world. The original replay treated the unfinished lower hopper as a future click face and let the upper hopper at `105,-55,6005` lose its approach while it waited. The independent geometry check gives a separate result for each approach. Horizontal faces produce a different hopper facing. No reachable stand can use the rim of the lower hopper at `105,-56,6005`. The campfire at `105,-54,6005` has a usable underside, and every in-range ray to it is blocked in the completed geometry.

A synthetic campfire ring over a hopper floor reproduces the blocked floor click. A 47-target local reduction reproduces both vertical failures from the full snapshot. Both reductions and the mixed four- and eight-neighbour rings plan completely and pass independent replay. The pending-cell helper test also verifies placement, use, removal and real replacement in order. Deleting the removal from its test plan makes independent validation fail.

For the saved restock geometry, the planner reserves a click corridor for the lower hopper before the neighbouring crafter at `106,-57,6006` can occupy it. That opens the lower hopper's rim early enough to place the upper hopper against it. The unchanged 481-target replay passes with no manual targets and no leftover scaffold. The reservation applies to replans with existing build progress and this enclosed vertical geometry. Applying it during fresh construction left seven targets unfinished in both fresh Slime tests. Both tests pass after restricting the reservation to recovery.

The general projected-neighbour reachability check and a final-geometry pass for every target are still open. Applying the experimental geometry rule globally changed proven placement schedules. The accepted recovery change uses the usual commit and independent replay checks.

`gradlew build test` finished successfully on the scoped revision with 800 passing tests and one existing skip. The standalone Bone export planned all 388 placeable targets. The exact brewer export had 62 survival targets and its one confirmed seal, and planned all 63. The original unsealed export still refuses the leaking waterlogged trapdoor and the five components held by the final-power check.

The first live Grim run supplied the default 64 dirt and correctly stopped before construction. The stock check required 122. The documented 384-dirt fixture reached the same restock at 81 correct cells and placed the lower hopper before the crafter. After a crafter click replan, it placed the central hopper against the lower hopper on its first attempt at 23:20:23.

The funded run finished at 564/566 with zero scaffold, zero focus events or mouse captures across 41,784 observations, and four Grim Simulation flags at 23:36:18. The lever at `108,-36,6009` clicked successfully and generated its matching piston head. The lever at `108,-40,6009` exhausted its follow-up click retries with no reachable visible face. It remained off and its piston head at `107,-41,6007` stayed absent.

The watcher covered all 21 machines through the last placement and recorded 12 distinct early crafter firings. The first came at tick 35,841, two ticks after installing observer `104,-58,6007` closed the lower clock. Completion of construction was first observed at tick 37,313. This run is a live failure. Its report, log, trace and server flags are archived under `build/grim-hopper-replay-slime-funded-1.*`.

The four Simulation flags arrived after a three-block drop to `99,-61,6007` and placement of the adjacent dirt tread at `99,-60,6006`. The recorded step-up started after the flags. The log alone gives the sequence and leaves the specific physics mismatch open.

A separate live run finished the farm at 153/153 and the brewer at 62/62, excluding the creative-only light. Both used the unchanged harness and recorded zero Grim flags, zero focus events and zero mouse captures. See `build/grim-hopper-replay-farm-brewer-1.result.txt`.

Bone Bottem finished five consecutive runs at 425/425, with zero Grim flags, focus events or mouse captures in each. The first run wrote PASS and exited successfully. The series script stopped while archiving it because Paper rotated its log at midnight. The compressed archive and the new log together covered login through disconnect and contained zero flags for the run. The result, trace and recovered server log are under `build/grim-hopper-replay-bone-1.*`. The four runs that followed are under `build/grim-hopper-replay-bone-continuation-*`.

The development jar was deployed to the owner's Prism 1.21.1 instance. In the owner's run, the lower hopper at `-72,-57,-26` placed at 13:40:16. After the crafter click prompted a replan, the central hopper at `-72,-56,-26` placed against that lower hopper at 13:41:45 with zero retries. The game menu paused the build at 13:43:17 with 16 scaffold blocks still in the world. This confirms the hopper recovery in Prism. The run had yet to reach final activation. See the Prism instance's build log `build-2026-11-27_13-35-14.log`.

The integrated selftest stopped at the owner's request during a later tower scenario and left an INCOMPLETE result. Its Slime1 scenario reproduced 564/566 with the same unpowered lever and missing piston head. The run also recorded failures in the `/sb plan` scaffold summary and the `/sb materials` shulker report. The interrupted console log is `build/slime-hopper-integrated-selftest.out`.

## November 27 integrated selftest

The restarted, unfiltered `runSelftest -Pvisible=true -PslimeStock=384` completed in 2 hours 5 minutes with 1,316 passing checks and 17 failed checks. The farm passed at 153/153 and all four farm variants passed. The brewer passed at 62/62 survival targets and Bone Bottem passed at 425/425. The result is archived with the console log under `build/slime-hopper-integrated-selftest-resumed.*`.

Slime1 again reached 564/566. The lever at `108,-40,6009` stayed off and the sticky piston head at `107,-41,6007` stayed absent. The watcher recorded 12 early crafter firings. The two command checks repeated. `/sb plan` did not show the expected scaffold summary, and `/sb materials` listed 11 of the 12 expected material kinds.

Two watchdog cases left dropped dirt behind after recovering the build. The restock case with room for one stack paused before placing any blocks because it could not take 18 stone bricks. The case meant to recover a shulker left by an earlier run paused for six missing dirt, leaving the shulker in the world and in the ledger. Both restock cases finished at 0/27.

## November 27 archived Grim trace review

In the November 26 funded run, the plan created after the scaffold watchdog fired at 23:37:53 installed the north-facing observer at `104,-58,6007` as step 26 at tick 35839. The south-facing observer at `104,-58,6006` pulsed two ticks later through the concrete under the first crafter. Steps 27 and 28 added the observers at `105,-58,6006` and `105,-58,6005`, with the next crafter activations at ticks 35891 and 35947. Step 34 then installed the observer at `103,-56,6001` at tick 36187. The paired observer pulsed into the west dust branch and six crafters at tick 36189. The return pulse powered the other dust branch and three more crafters at tick 36191.

These initiating steps are observer placements in the watchdog replan. The recorded hopper-first sequence was earlier in the build. Both power models have hopper receiver and comparator relay rules. Their construction-completion checks exclude pending observers and power sources, so an outstanding clock member does not keep another clock off. The archive does not establish that this was the only redstone model gap.

The lower lever reached the follow-up action and never reached a click. The first three attempts and the sweep retry all timed out in `SOLVE` without a stand or a ray. The upper lever was switched successfully. The recorded missing lower piston head follows the lower lever remaining off.

The extracted packet and tick window is `build/slime-grim-nov26-flag-window.csv`. The builder placed the adjacent tread at tick 29961. At tick 29970 its right correction tap clipped against the wall, bringing its centre to `x=99.699999988` and clearing its horizontal X velocity. The next two taps moved forward and left. All four notifications arrived during ticks 29972–29974 with ground contact maintained, before the step-up. The server log has the four offsets but lacks Grim's per-tick predicted and actual vectors, so the client wall clip is evidence for the sequence, with the server-side divergence still unresolved.

## November 27 focused integrated regression results

The visible, no-focus run at `b3ec297` passed 265 checks with zero failures (`build/integrated-regression-focused-selftest.result.txt`). Both command reports passed, including the actual material file listing all 12 kinds held in the shulker. The watchdog cases built 29/29 and 3/3 with empty handoff reports. The tight-stock and ledger cases both built 27/27, with the original trip and ledger checks still enabled. Slime1 and the three permanent acceptance schematics are outside this run's filter.

The focused unit sweep on this checkpoint passed 34 tests across report, restock and scaffold recovery. The historical bisect midpoint `4fcb4e4` ran 777 unit tests and failed two pre-existing `RedstoneFuzzTest` comparisons. Source bisection put both report changes at `dddfa43`, the reserve-before-shulker ordering at `a53e94b` and the removal of final drop pickup at `0721513` itself. The historical game bisect must use its own result files and the current desktop protection hooks.
