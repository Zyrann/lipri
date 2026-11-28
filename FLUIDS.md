# Stage 8 fluids — complete (2026-10-20)

Sources, waterlogging, aquatic water preparation, natural flowing cells, bubble feeds, existing-source refill, owned infinite pools and confirmed outside seals are implemented. The final lever and torch are placed after fluids. Final release build PASS:662 tests,0 failures/errors,1 skipped (`build/stage8-accepted-final-build.out`). Release dependency/dev-exclusion checks PASS (`build/stage8-accepted-release-check.out`);12 Python tooling tests PASS. The final51,308-block plan took40.691s, all targets placed and independently validated. Both real export planFile commands passed. No Prism deployment has been performed.

| Acceptance | Single-player | Paper 1.21.1 + Grim 2.3.73 |
| --- | --- | --- |
| Farm |153/153|153/153|
| Brewer with confirmed seal |62/62|62/62|
| Bone Bottem |425/425|425/425|
| Trench / offhand refill / owned pool |54/54 each|54/54 each|
| Elevator / kelp / lava pit |16/16,16/16,6/6|16/16,16/16,6/6|
| Underwater manual refusal |PASS, no changes|PASS, no changes|

Evidence: `build/stage8-two-heading-sp-real.result.txt` (all three real builds), `build/stage8-corrected-sp-acceptance.result.txt` (short fluid cases passed; that earlier series failed its old Bone precise stop), and `build/grim-stage8-complete-20261020-1.result.txt` / `.server.log` (all cases PASS, zero Grim flags). Bone retained19/19 buckets, removed every placed scaffold, had0 retries/replans in its counters, and kept28 monitored machines quiet until construction was complete. Routine material-restock planning is separate from a failed-action replan; the server run made such a trip and its remaining plan independently validated.

The native SP observer pocket exercised the new two-heading precise correction at tick20377 and then placed step448. The first native Grim lava pour exercised `FLUID STAND correction1` at step463: the actual body moved clear before the bucket click, with its two-block lava margin unchanged. Both previously observed failures are covered by recorded-position regressions and actual game evidence.

Final mining evidence: `build/stage8-two-heading-sp-mining.json` (65 episodes,290 swings, no premature swings, maximum22.825ms mining frame) and `build/stage8-accepted-grim-mining.json` (125 episodes,973 swings, no premature swings, maximum25.475ms). Neither has a mining frame above100ms. The broader break/preparation/clear frame windows also have0 frames above100ms:3,402 SP frames (max22.825ms) and8,325 Grim frames (max80.966ms), recorded in `build/stage8-final-break-frame-windows.json`. Every recorded episode starts at0 and progresses forward; two SP episodes and the final Grim episode end before stage9 is rendered. At60FPS fast breaks need not display every discrete texture. These records do not promise zero hitches on every PC.

UI shots PASS (`build/stage8-final-ui-shots.result.txt`), including320x240 seal approval. The real farm menu/HUD probe PASS (`build/stage8-ui-farm-60fps.result.txt`):153/153, pause/resume,60FPS cap retained,0.597ms average HUD+toast drawing. The release excludes dev window/mouse mixins. Every dev run retains no-focus/no-mouse-capture,60FPS,1GB game heap and two advertised CPU cores. The accepted client and server were stopped and saved; no test run remains active.

## Planning and native interaction

Expected fluid cells carry a kind and block level through the exported input and every copy. Sources use ordinary filled-bucket item interaction against a real face, with native item-use sequence acknowledgement. Flowing cells receive no placement click. Verification requires an actual upstream feed of the correct kind. Bubble columns require still-water cells and the correct soul-sand/magma feed below.

The planner checks current enclosure before each source, treating removable scaffold as air. A temporary wall cannot permit a pour before the permanent wall replaces it: the replacement requires an open gap. The independent checker and live bucket guard enforce the same rule. The conservative flow envelope reserves dry routes; it does not claim to predict every native flow level or slope preference. Collision shapes used by fluid flow are separate from crosshair outlines. The independent validator replays enclosure and wet-route changes, rejects lava before unfinished water, and rejects final power before any unfinished fluid. These gates hold even if the usual phase preference was relaxed. If required water remains manual, its lava and final power remain held too. Aquatic targets with full-cell/still-water requirements have explicit PREPARE_WATER steps before their item placement; scaffold-assisted preparation uses the same commit invariant and independent replay.

Lava has a two-block movement margin in the planner and independent replay. Water targets must be completed before lava closes their dry access; an earlier manual water target still counts as missing. Unwanted water/lava overlap is refused by kind-specific fluid permissions. Deep underwater builds are classified for manual placement before building. Ultra-warm dimensions' bucket fluids are refused before consuming contents, because water evaporates and lava uses a different spread range. The underwater refusal passed a native probe without touching blocks; the dimension refusal has not had a native dimension probe and is outside this Overworld acceptance matrix.

## Water supply and buckets

`water-refill-radius` defaults to 16 and bounds initial source discovery. Crossing the build does not revoke that certified source; each later use checks that it still regenerates and has a dry round trip. The certificate carries its exact dry refill standing floor through exported inputs and every planner copy. Before committing an upper water placement, the planner builds outside access stairs when an ordinary return path is missing, reserves the refill floor, and checks access after the pour. Independent replay tests both directions with its own movement code. A one-way drop cannot certify refill access. A bounded search looks outside the schematic for an ordinary still-water source which actually regenerates, has a reachable dry standing position and a real source-only empty-bucket ray. After walking, the refill direction is solved again from the actual eye, rather than reusing the floor-centre aim; the final native ray must still hit the source before any click. Native inventory exchange must turn one empty bucket into one filled bucket while conserving total buckets. Every drain waits for actual regeneration; two adjacent sources alone are not taken as sufficient proof of server behaviour.

When `make-water-refill-pool` is enabled and no source is certified, a separate validated job creates a 2x2 pool outside the schematic from two real diagonal seed buckets and owned walls. It reuses original solid ground. All four cells must become actual regenerating sources. If `cleanup-water-refill-pool` is enabled, four reserved solid plugs replace the water before any owned wall is mined. An atomic file records only placed walls/plugs under a world-and-placement key. Unrelated replacements are refused, while natural dirt/grass changes are accepted. Native pause/resume passed with both seed buckets conserved and no pool or scaffold blocks left. New-session ownership recovery also passed, conserving both buckets and removing every owned pool/scaffold block.

MaterialStock remains the inventory truth. WaterSupplyPolicy changes the required carried-bucket budget after certification; uses and carried stock are distinct. Lava buckets are counted per source. Outside seal items are added to reports and to the real plan. Offhand stacks are selectable through normal inventory clicks using PlayerScreenHandler's offhand slot 45.

## Outside seals

`seal-fluid-leaks-outside-the-build` has OFF, ASK (default) and AUTO choices. Planning proposes permanent solid cells at the first outside boundary exit, then rechecks the sealed finished structure. Existing outside blocks are not replaced. An inside leak that remains after sealing is FLUID_ESCAPE.

ASK shows the coordinates and block types in the Dashboard's scrollable Outside seal list and the pending-build reason. Nothing is built until the owner clicks Confirm seal or types `/sb seal confirm`. Resume alone does not grant approval. AUTO adds the proposed cells directly to the initial plan. Permanent seals are kept; they are not temporary scaffold.

## Test in Prism

The development acceptance below passed. The Prism instance has not been changed automatically. Close Minecraft first, open PowerShell, and paste:

```powershell
Set-Location 'D:\Tools\lipriv2'
.\gradlew.bat deployToPrism --no-daemon '-Dorg.gradle.jvmargs=-Xmx512m -XX:ActiveProcessorCount=2' --max-workers=1
```

In Prism, select the1.21.1 instance, choose Edit > Mods, and disable the other builder addon (for example Smart Printer Addon); two builder addons may conflict. Keep Fabric API, Litematica, MaLiLib and SmartBuilder enabled. Launch the instance and use a disposable survival test world. Load and place Bone Bottem with Litematica, open SmartBuilder with J, and start from the Dashboard. Expected Bone result:425/425 exact, all six source blocks and generated flow present, final lever/torch placed, and every placed scaffold removed. Watch mining start only after the crosshair reaches its block; dropped scaffold items need not be collected. For NEW AUTO BREWER, leave the outside-seal setting at ASK, start, inspect the proposed cell list and click Confirm seal. Expected accepted brewer result is62/62 with the permanent seal kept. Never remove a real-world containing wall to reproduce the test.

## Earlier investigation evidence (historical)

The dated failures and then-pending checks below are retained for diagnosis; current acceptance is the matrix above.


This is unfinished work. Single-player stream, existing-source refill, owned-pool refill/cleanup, bubble elevator, kelp, enclosed lava pit and confirmed brewer seal have passed their individual probes. Bone Bottem now passes 425/425 exact with zero retries/replans, 19/19 buckets retained and no temporary or stray blocks (`build/stage8-fluid-cache-bone-native.result.txt`). Grim acceptance remains required.

**October 20: Part2 acceptance is active; it is not accepted or deployed.** Fresh SP real-build acceptance now passes farm153/153, brewer62/62 and Bone425/425 (`build/stage8-two-heading-sp-real.result.txt`); Bone retained19/19 buckets with0 retries/replans and0 temporary blocks. The recorded observer pocket exercised the bounded two-heading correction successfully. Final Grim and full-build checks are still required. The following paragraph records the earlier failure. Six short fluid cases passed on Grim with zero retries/replans. A later real-build run passed farm153/153 and brewer62/62, with zero Grim flags across the whole run, but Bone stopped safely at387/425 before its first lava pour. Planned stand110.31,-55,4005.31 left only0.01 of spare clearance from lava cell108,-55,4002; actual stop110.38,-55,4005.28 crossed that clearance. The live guard refused the bucket click. Four temporary blocks remained because the build stopped; the final lever/torch were correctly held back. Evidence: `build/grim-stage8-real-timing-1.result.txt`, `.out` and `.server.log`.

Final restored-source build (`build/stage8-restored-safe-build.out`) compiled and ran660 tests:658 passed,1 skipped,1 failed. The sole failure was the51,308-block performance guard: all blocks planned and independently validated, but69.185s exceeded60s. Its isolated rerun also failed at73.588s (`build/stage8-restored-performance-check.out`). The earlier full659-test build passed before the retained underfoot/UI/harness fixes; do not represent it as the final build result. All12 Python tooling tests pass. No timing threshold was relaxed.

Verified scaffold-descent and60-FPS probe fixes were committed separately as `a3460da`; this is not a Part2 completion commit. Final release-only checks PASS (`build/stage8-final-release-check.out`): no Meteor/Baritone references and no dev quiet-mode mixins in the release. The remaining fluid work is uncommitted. Current runs are recorded below.

Three attempted planner revisions (extra stopping slack; intermediate fluid poses; lava-only slack) failed the ordinary and certified-refill RealBone checks:385/388 placements, with lava source107,-55,4012 left manual after sealing blocks were rescued. Independent replay correctly rejected its stale FLUID_ESCAPE reason. Those experimental edits were reverted; their patch and reproduction are preserved under `build/stage8-failed-lava-witness-attempt.patch` and `build/stage8-fluid-stopping-repro.java`. Do not weaken the live two-block lava margin or call the stage done. The owner explicitly requested continued repair. The executor now searches bounded nearby positions on its current floor when enclosure is safe but the actual body violates clearance. Candidates preserve the two-block lava guard plus0.05 stopping reserve, require native collision/ray/placement checks and a walking route, and are rechecked immediately before the click. The recorded-body regression passes; native acceptance is pending.

Retained fixes from this continuation: underfoot mining centers the entire body footprint before removing support (focused Grim kelp16/16,0 retries/replans,0 flags); the farm UI probe honors60 FPS; test setup waits for real and schematic chunks; empty-placement item diagnostics do not crash. Normal Grim series uses quiet plain console output and leaves verbose predictions opt-in; every anti-cheat flag check remains enabled. Timing profiles: `build/grim-stage8-real-timing-1.jfr` and `build/stage8-grim-server-timing.jfr`. The mining trace in that run has49 complete0-to-9 sequences,391 swings,0 premature swings and1 frame above100ms (349.118ms); all stutter is not proven fixed.




Latest complete Bone probe: `build/stage8-fluid-cache-bone-native.out` and `.result.txt`, PASS. Non-source construction was observed complete before final power; all 28 watched machines remained quiet until then. Native planning took 11.1 seconds initially and 7.7/7.1 seconds with certified refill access, replacing the previous 144.4-second budget failure. The corrected farm UI probe passed 153/153 exact, menu pause/resume and 0.597 ms average HUD-plus-toast drawing at the owner's requested 60 FPS (`build/stage8-ui-farm-60fps.result.txt`); the old unlimited benchmark override is removed. UI screenshot acceptance passed (`build/stage8-final-ui-shots.result.txt`), including the smallest-window seal approval.

Mining trace of the full Bone run records 293 mining swings and zero premature swings. It still records two mining frames above 100 ms (maximum 395.828 ms) and three incomplete strict 0-to-9 crack sequences. This does not prove that all frame hitches or skipped crack stages have been eliminated. The earlier focused tower trace had eight complete low-to-high sequences and no mining frames above 100 ms.

| Single-player probe | Match | Retries / replans | Evidence |
| --- | --- | --- | --- |
| Two-source stream | 54/54 | 0 / 0 | `build/stage8-fluid-trench-fixed.result.txt` |
| One bucket with existing-source refill | 54/54 | 0 / 0 | `build/stage8-water-refill-fixed.result.txt` |
| Owned infinite pool and cleanup | 54/54 | 0 / 0 | `build/stage8-water-pool-third.result.txt` |
| Soul-sand bubble elevator | 16/16 | 0 / 0 | `build/stage8-water-elevator-fixed.result.txt` |
| Kelp column | 16/16 | 0 / 0 | `build/stage8-kelp-lava-first.result.txt` |
| Enclosed lava pit | 6/6 | 0 / 0 | `build/stage8-kelp-lava-first.result.txt` |
| Brewer, confirmed outside seal | 62/62 | 0 / 0 | `build/stage8-brewer-seal-first.result.txt` |

The regenerated Bone input carries 388 placement targets, 37 generated-flow cells and 56 typed fluid permissions. Farm, brewer and Bone headless suites passed with those permissions retained (`build/stage8-typed-fluid-real-check.out`). The next full Bone single-player probe failed at 346/425: a waterlogged trapdoor at 110,-56,4012 was filled while dirt at 110,-56,4013 supplied its wall. Removing that dirt before permanent replacement released water and invalidated cleanup. Evidence: `build/stage8-bone-fluids-fixed-selftest.out` and its archived result. The new scaffold-enclosure regression covers both the planner gate and independent replay. Final checks must cover the final source tree, all three real schematics and the Grim server with zero flags.

Latest combined SP evidence: `build/stage8-fluids-acceptance-native.result.txt` and `.out`. Stream54/54, offhand refill54/54, owned pool54/54, elevator16/16, kelp16/16, lava6/6 and confirmed brewer62/62 passed with zero retries/replans. Bone also reached425/425, zero retries/replans,19/19 buckets retained and zero temporary blocks, but the overall test failed its firing watcher. The watcher first checked completeness after the final torch had opened a powered trapdoor, mistaking that operation for unfinished construction. The corrected watcher observes first full non-source construction on quiet ticks too; fresh Bone acceptance is required and is running. Final-state comparison is unchanged. Grim and farm/UI acceptance are still pending.

Further native probes found and fixed three operational issues: kelp extension must aim at the current9/16-high tip rather than its future full-height body; a grown aquatic plant can already satisfy PREPARE_WATER; and a mined scaffold remains pending ownership until its own server acknowledgement arrives. A server stall previously let a timeout discard one restored block. Pending ownership now survives replanning and saving, and work waits on an overdue acknowledgement backlog with a bounded20-second pause. The corrected kelp16/16 and subsequent brewer62/62 native probes pass; the full combined acceptance has not yet passed.

JFR also identified repeated current-flow simulation during temporary pillar lookahead. A separate fluid-world revision now ignores TEMP-to-air-equivalent changes, while real walls and their rollback still invalidate cached results. Movement continues using the general revision. Twelve focused safety/planner checks pass; ordinary Bone planning/replay16.512s, certified-refill planning/replay10.306s. Fresh Bone native acceptance: build/stage8-fluid-cache-bone-native.out. Material-scan backoff now uses actual thread CPU time so PC scheduling stalls do not leave stale material rows for minutes. UI and Grim acceptance are still required.
