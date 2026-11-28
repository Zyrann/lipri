# Slime1 movement and responsiveness follow-up — in progress

Owner's October 20 report: unnecessary detours, stutters throughout the build,
turning away and back on short moves, small corrections after aiming, and scattered
placement of connected repeated blocks. Single-player reproduction:
`src/test/resources/real/slime1.litematic`, copied unchanged from the owner's
Prism schematics directory. The original is never modified.

## Observed before changes

Owner log archived locally as `build/slime1-owner-before.log` (20:00–20:09).
Frequent SmartBuilder ticks took 60–80 ms. Soul campfires repeatedly failed their
native placement prediction from planned stands.

Native baseline: `build/slime1-baseline.out`, `.result.txt`, `.trace.csv`, `.jfr`.
This is a FAILED run, not acceptance. It paused at 155/564 because the scaffold
reserve ignored three existing scaffold blocks which the plan could recover.
3,493 recorded ticks: p99 98.79 ms, maximum 128.41 ms, 156 over 50 ms.
JFR's largest SmartBuilder render-thread sample group was
`BlockRulesMapper.faceCoverage` (327 samples in the first live dump):
`VoxelShape.getBoundingBoxes()` rebuilt the same list at each of 768 sample points.
Repeated mapping also happened in the live click solver's interactive-block query.

Baseline headless plan: 540/562 placements, 22 manual decisions, 2,656 scaffold
steps, peak 62 scaffold, about 693 blocks between stands, 13.9 seconds planning.
The independent checker found two premature manual decisions in that old plan.

## Changes under verification

- Reuse one shape box list per coverage calculation, cache only context-free
  state mappings, and query interactive block classes without mapping their shape.
  Position-dependent outlines remain uncached.
- Short WALK-only placement trips can use backward and diagonal inputs while
  retaining the placement view. Jumps/drops and longer trips retain their travel
  view. Collision and edge guards remain active.
- Keep an already-valid ray after the main aim, with the same reach, state
  prediction, stability and face checks. Re-solve if that ray becomes invalid.
- When a legal current-eye click is available, skip the planned walk only if the
  post-placement movement graph still reaches the plan's certified stand.
- Prefer a connected same-state edge at the current layer when it is accessible
  from the current stand. Compare candidate travel on the real movement graph;
  bounded travel estimates are preferences only, never reachability certificates.
- Count early scaffold recoveries when calculating the additional carried reserve.
- Model campfire horizontal facing and both vanilla trapdoor placement branches.
  Trapdoors may use a vertical support with the matching half and opposite player
  facing. Independent replay implements that rule separately.

Broad connected ordering and reordering every stand by travel distance were
rejected: native/headless probes increased scaffold demand to 88–107 and added
manual decisions. No larger test inventory was supplied to hide this regression.
The retained policy preserves the layer and current-standing access.

Focused regression evidence: `build/slime1-stable-regression.out` passes the three
existing real farm fixtures, the new Slime fixture regression guard, connected
perimeter, held-ray, walking and reserve checks. The retained Slime plan has
554/562 placements, 1,676 scaffold steps, peak 63, about 569 blocks between stands,
and 7.9–8.2 seconds planning. Some manual decisions remain: this is **not proof of
a complete Slime build**. The first full build found two invalid random plans
(seeds 180 and 181). Cleanup's lenient passes could remove access to another
scaffold; its walk-to-top probe could then cycle between tops whose actual
descent would be rejected. All cleanup break paths and that probe now preserve
the other scaffolds' removability. Both seeds pass independent replay with no
temporary blocks left (`build/slime1-cleanup-both.out`).

The full build is being rerun. Native Slime and native existing-farm regressions
remain pending. No release or stage completion is claimed here.

## October 21 follow-up evidence (still in progress)

The 678-test full build (`build/slime1-full-build-2.out`) found one failure in
`MidBuildReplanTest`. The random suite now has zero rejected plans (300 cases).
The replan failure is fixed: cleanup preserves certificates that existed before
its step, without letting an already-inaccessible inherited scaffold veto every
recovery action. The mid-build test and both random regressions pass together
(`build/slime1-replan-cleanup-probe.out`). A final complete build is still needed.

Early helper searches exhausted their shared 300-attempt budget. The final
rescue pass now has up to three attempts per target, renewed only when cleanup
actually removes obstructions. This lets Slime's mutually-facing hopper pairs
recover; their helpers are removed. No extra test inventory was supplied.

Live run `build/slime1-response-1.out` is FAILED: 274 blocks placed, then a
second-half chest click failed and its replan demanded 105 scaffold with 61
carried. The first plan also had additional manual decisions with a refill home;
the simpler headless fixture is not proof that this native case completes.

Matched first 3,493 recorded ticks (`build/slime1-response-1-first3493.json`):

| Measurement (ms) | Baseline | Current live sample |
|---|---:|---:|
| SmartBuilder tick p99 (sorted index) | 98.33 | 3.26 |
| SmartBuilder ticks over 50 ms | 156 | 1 |
| Frame interval p99 | 110.162 | 20.212 |
| Frame intervals over 50 ms | 163 | 5 |

The current sample includes the initial 117.48 ms route setup. Neither matched
window contains a one-second frame. The run used the existing unfocused 320x240,
60 FPS configuration. Native trace also confirms backward CRUISE inputs on short
placement walks; the formerly failing campfires placed without retries.

The chest failure was a real model mismatch: sneaking against the crafter above
an existing chest half cannot merge another half. New pure chest metadata records
facing, intended partner and normal/trapped kind. Search and cached witnesses
honor the side-click branch, and independent replay checks it separately. The
exact low-eye failure and the usable one-block-higher stand are covered in
`ChestMergePlanningTest`; metadata also survives export/import.

A fluid judged safe later could retain its old FLUID_ESCAPE label when its click
still failed. Final diagnostics now classify that physical failure afresh. The
current headless Slime plan validates with six explicit manual decisions (one
waterlogged trapdoor, one dispenser, and four power sources waiting on fluid),
1,192 scaffold steps, peak 63. It is not a 100% Slime build.

`build/slime1-response-2.out` is the ongoing corrected-chest native run, selecting
Slime first and then the three permanent farms. Slime requires all target states
in the harness; generic historical fluid/manual exceptions cannot make it pass.
Nothing has been deployed to Prism or committed as an accepted release.

The second run reached 456/564 Slime states before a MOVE_STUCK pause (not a
timeout). It passed the earlier chest failure, but could not toggle a newly
placed trapdoor at 106,-54,6005. Its follow-up scan omitted standing cells four
away and retried an empty scan every tick on finish-only actions. The same run
later stopped on a wall lip: intended feet -37.0 at 105.31,6006.69, actual feet
-36.5 at 105.40,6006.72. The body overlapped the adjacent 1.5-high wall. New code
under test searches follow-up poses across ticks, and adds neighboring-obstacle
clearance within the planner's existing 0.03 eye slack with a 0.025 stop tolerance.

That run also recorded a 1,997.56 ms approach tick with 93.75 ms thread CPU. Its
JFR dump identifies main-thread reads of StepClearance.class (591 ms), Walker$2
(516 ms), and PathFollower$Trace (220 ms) in that interval. Stop-the-world GC's
largest pause in the dump was 119 ms, so GC alone does not explain the stall.
Runtime bytecode preparation is being added on a background thread; it does not
run static initializers, read config early, load mixins/dev classes, or touch the
live world. Native verification of that change is still required.

The original farm and brewer pass the second run's native full-state checks:
153/153 and 62/62. Bone Bottem is still running. These are intermediate results,
not acceptance of Slime or of the newer uncompiled changes.


### Follow-up investigation checkpoint (21 October)

At the next checkpoint the dispenser and the two previously unjustified chest/hopper refusals were resolved by retaining concrete dispenser access and allowing another pillar approach when the first approach removed another target's stand. `build/slime1-alternate-pillar-access.out` independently accepts the refill plan with 557/562 finished and five manual entries. The unresolved root is the upper elevator trapdoor; four power blocks wait for the fluid work. Reusing existing staircase treads reduces peak scaffold demand from 97 to 94.

Three dry-access changes (assisted installation, the same staging in the rescue pass, and holding water before it floods an uninstalled waterlogged target) did not finish the elevator. Stop further ordering guesses here. The last focused result, `build/slime1-water-before-install-gate.out`, has 556/562, six manual entries, independent replay accepted, peak scaffold 71: the wet ladder at 105,-37,6008 and wet open top trapdoor at 105,-38,6008 remain, with four power blocks held back. A plain 20-block pillar cannot reach the final useful eye pose. Investigate an actual side platform / low-clearance approach before making another ordering change. No live game or Prism deployment used these changes.

This is still incomplete and is not a release. Three attempts to prioritize the inaccessible dispenser at 105,-41,6004 (earlier facing-bound components, current-stand machines, and current-stand dispenser-only placement) regressed the whole plan. They were reverted rather than relaxing independent validation. The latter plans left 42–43 manual targets and failed stranded-player / temporary-block checks. Further ordering guesses are stopped; the unresolved issue requires tracing the lost access certificate.

Retained, individually checked work: native run 3 passed the formerly failing trapdoor follow-up but stopped on a scaffold-stock race (break acknowledgement arrived before the item entity). A bounded emergency-only item-arrival wait is implemented, not yet accepted in a full native run. Separate dry installation and waterlogging pass the enclosed-ladder and exact-dry-resume tests; a dry block never counts as the completed wet target. Bone's headless full-state plan passes after this change. Tall refill access now has a complete independent-replay regression: it descends the ascent pillar, constructs a turning staircase onto an existing landing, removes construction risers, pours water, and removes all temporary blocks. Earlier failures identified an anchor hidden under a partly descended pillar and helper routes mining earlier stair treads; both have focused coverage. Full slime1 with certified refill was last 559/562 with three manual entries and excess scaffold demand; it is not accepted. No Prism deployment or completion commit was made.


### Elevator movement diagnosis (21 October, later checkpoint)

The isolated four-cell elevator now completes with independent replay accepted, zero manual targets and peak scaffold 34 (`build/slime1-elevator-soul-sand-step.out`, `build/slime1-elevator-access.txt`). This is not whole-farm or native acceptance. Three failed isolated traces identified a real movement defect: a legal 0.3125 step from soul sand onto the closed bottom trapdoor tested the lower foot height against the solid block underneath that trapdoor. The interior floor was valid but absent from the reachable set. A native-shape regression failed before the correction; using the higher surface during a step, as Minecraft's Entity collision resolver does, passes it. The independent motion validator already used this higher-surface sweep and accepts the soul-sand case independently. The dry-install macro can now combine a side landing with a temporary clickable helper and remove the helper inside the same access-certified decision. Focused waterlogging, crouching, route/follower and descent checks pass. Full Slime and old real-plan regressions are running; no new native run or Prism deployment has started.


### Stock-budget investigation: rejected approaches

The exact refill plan reached 562/562 with independent replay accepted, but its peak was 69 scaffold blocks. Whole-column recycling failed to preserve upper access certificates; counting completed rather than failed removal attempts caused excessive rebuilding. Building return stairs early raised demand to 107 and was reverted. Recycling adjacent scaffold during ascent also changed helper geometry: one variant needed 80 blocks, and the persistent-ascent-only variant left one manual target. Those recycling prototypes, their temporary tests, and their proactive pickup change were removed. Do not repeat those strategies or inflate the fixture inventory. The independent validator was never relaxed. Keeping a dry walking return for carried water, even without a marked refill source, now has focused coverage and enabled complete no-source plans too. The remaining task is choosing a lower-stock certified approach before live testing; latest correctness/stock results are in the named build artifacts, not a stage acceptance.


### Complete headless checkpoint (21 October, 22:17)

`build/slime1-consistent-start-floor.out` passes both complete Slime tests: 562/562, zero manual entries, peak scaffold 64, independent validation accepted. The refill plan has 2,450 temporary operations, 976 estimated walking blocks and an estimated forty-minute duration. Neither fixture stock nor the independent validator was relaxed. The planner tries a bounded one-stack schedule first; if that cannot complete, it retries without that preference and reports the actual requirement rather than an invented inaccessible-block label. A separate tall-target regression checks that legitimate requirements above 64 remain buildable and honestly reported. The start's floor now belongs to the grid bounds consistently: recording the same floor as a refill home previously shifted every grid ID and changed choices in the same geometry. The input-bounds regression checks identical geometry and identical plans with that optional home. The full build/test suite is running. A new Slime native run, final original-three native regressions and Grim acceptance are still required; nothing was deployed to Prism.

### Cleanup regression checkpoint (28 October)

The four-tower regression reproduced with 13 rebuilt scaffold cells (limit 12), despite its walking distance being only 17.04 blocks. The earlier console-only line number had been interpreted as a walking failure; the full assertion identifies rebuilt scaffold as the current failure. Pricing fallback pillar travel on the movement graph increased rebuilding to 19; extending the connected frontier vertically made no difference. Both experiments were reverted.

Pillar benefit scoring used an optimistic witness as proof that a target was already usable, even when the witness clicked a future neighbor. Counting current-world clicks fixes the tower regression. Applying that change to every component regressed the original farm to 112 temporary operations and seed 180 failed independent replay; that broad version is rejected. The retained version preserves the existing optimistic dependency benefit for components, and adds current-world availability only for full-solid structural targets. `build/slime1-structural-real-opens.out` passes CleanupOrderTest, EfficiencyTest and the original farm's unchanged 80-operation acceptance. The full build is running in `build/slime1-full-build-4.out`; Slime, random-structure and native acceptance of this narrowed version are still pending. No deployment or completion claim.

### Access-certificate investigation (28 October, later)

The full build above was interrupted deliberately before the long fuzz run to investigate the existing sealed-box and random-structure failures recorded in the separate Interface Part 2 report (HEAD is now `3af212c`; its committed interface changes were preserved). Its partial output is not a full-suite pass. An experiment normalized refill floors to feet heights instead of including the starting floor: the sealed box, cleanup and original farm efficiency passed, but both Slime inputs fell back to 552/562 with ten manual targets and peak scaffold 98. Enabling crouched passages throughout construction did not change those Slime failures and was reverted. A diagnostic tie offset did not recover them and was removed. Trying the exact known pillar before the normal bounded base list also did not recover them and was reverted. Do not repeat these as unverified fixes.

The failing dispenser's concrete click was first captured at step 456: target 105,-41,6004, stand 107,-43,6007, neighbor 105,-42,6004. Later it had `witness=null, revivable=true`. The trace is `build/slime1-plain-access-trace.txt`; a passing diagnostic trace task does not imply a valid plan. A separate minimal scene then proved that distant pillar-base loss was omitted from commit checks: the ground barrier was accepted as `[]` although it cut off the only certified base for a target twelve blocks above. An indexed scaffold-user check fixes that regression and passes the existing cleanup and trapdoor checks. A second case tests an obstruction in the pillar column without a reachability recompute. Travel-cost caches also invalidate when crouched passages are enabled; the real two-plate elevator geometry checks that transition. The original starting-floor bounds have been restored for the next combined run. Whole-farm, full-suite and native verification of these newer changes remain pending; nothing has been deployed.

### STAGE REPORT — sealed-box blocker, 28 October

`build/slime1-restored-bounds-dependencies.out` confirms both Slime plans again finish 562/562, no manual targets, peak scaffold 64, independent replay accepted. Both distant-base/column dependency regressions, all three cleanup tests and the two trapdoor tests pass. The sealed-box acceptance remains 176/179: the chest at 3,1,3 and two of its four torches are given up before the enclosure finishes. Independent replay accepts those refusals in the already sealed final world, but that does not satisfy this scenario's required complete build.

Three candidate changes were tested against this specific failure: waking dormant targets with a thorough search after a new face; reusing any current real-face witness; and extending the fresh-build search to a stored witness's thorough alternatives. None completed the box. The latter two changed which pair of torches was missed and produced two legitimate phase overrides, while still missing the chest. All three experiments were reverted. Evidence: `build/slime1-dormant-face-wakeup.out`, `build/slime1-certified-click-reuse.out`, `build/slime1-fresh-certificate-search.out`. Stop further repair guesses here and capture the first invalid ordering decision.

The rescue search also exceeded its deadline inside its complete pillar-base scan (thread capture `build/slime1-pillar-dependency-real-thread.txt`). Deadline guards now bound that scan and reject starting an expired rescue; `RescueBudgetTest` passes. Full-suite acceptance, the 50k performance guard, the known random seeds, new native Slime, original-three native/Grim checks, commit and deployment remain undone. There is no accepted release to install yet; a passing diagnostic task is not completion.

### Committed-route recovery proof (28 October)

Read-only checkpoint reconstruction identified the actual sealed-box cause after the three failed guesses. Immediately before the first manual entry, the real chest can be placed with a two-block access pillar at 3,-1,7. An independent no-mining walking graph finds the same sneaking click, and the complete rescue succeeds in three steps. In the original planner at that point the trace records `known=0, committed=441986`: a rejected tentative wall cleared the scratch search cache, while the committed access certificate still names that same base and height. The bounded preferred-base scan does not revisit it. Searching a real click without a pillar cannot help once the player has left the upper doorway.

The retained fix leaves successful preferred routes alone, then materializes the committed certificate if those searches fail. It rechecks the real face, the free column, current reachability, all remaining targets and scaffold cleanup before committing. `build/slime1-committed-route-recovery.out` passes the full sealed-box acceptance, original farm efficiency, all cleanup-order checks and the jump-clearance regression. This replaces the failed scratch-cache-only/dispenser-only certificate experiment; the distinction is the committed certificate and general fallback after ordinary search.

A separate thin-trapdoor fixture proves that a jump's eye ray may stay clear while its body no longer fits. The old witness check accepts that blocked jump (`build/slime1-jump-witness-thin-before.out`); revalidating the original jump pose rejects it. A first fixture using a full ceiling at y=3 was high enough for the planned 1.1-high pose and was corrected before drawing this conclusion. The full combined build is now running in `build/slime1-full-build-5.out`, including random seeds 80, 180 and 181. No new native run or deployment has started.

### Nearby standing-spot detour (28 October)

The fifth full run completed all 300 fuzz cases: 299 independently accepted, seed 180 rejected with a remaining scaffold and unjustified manual entries. Its evidence is `build/slime1-full-build-5-fuzz-failures.txt`, `build/slime1-full-build-5-fuzz-summary.txt` and `build/slime1-full-build-5.out`; the run was stopped before repeating that same failure in the dedicated regression class.

`NearbyStandDetourTest` then reproduced the owner's short-target detour independently: the selected stand at 1,-1,0 requires twelve walking edges around the wall, although a legal approach of at most nine exists. The first fixture accidentally put the wall's end outside the planner's bounds; an explicitly already-built schematic cell now includes that end, with independent replay required before measuring the route. The corrected old-code failure is `build/slime1-nearby-stand-before-bounded.out`.

The retained fix detects a nearby standing goal whose actual travel exceeds its direct distance by more than three movement-cost units, then compares legal poses using the actual movement graph. Ordinary successful searches keep their existing ordering, and the alternative must be strictly cheaper. `build/slime1-nearby-stand-after.out` passes this regression, the existing travel-cache test, original farm efficiency, cleanup ordering and the complete sealed box. `build/slime1-nearby-and-recovery.out` also passes both complete Slime inputs and all three recorded random failures (80, 180, 181), with no leftover scaffold, plus the pillar-base/column, jump-clearance and expired-rescue regressions. The complete build with this final combination is running in `build/slime1-full-build-6.out`. Full-suite, native and Grim acceptance remain pending; no deployment or commit yet.


### Walking-only local approaches (28 October, continued)

Full build 6 completed 710 tests with two failures: the mid-build farm replans and random seed 220. The 50,000-block performance guard and both Slime plans passed, but this was not an accepted build. Evidence is preserved in `build/slime1-full-build-6.out`, `build/slime1-full-build-6-fuzz-failures.txt` and `build/slime1-full-build-6-mid-replan.xml`. Narrowing alternative poses to the ordinary pose set did not fix the mid-build failure (`build/slime1-ordinary-pose-detour.out`).

The local stand comparison used the shared graph with scaffold mining enabled, even when its reachable-set filter was nondestructive. It could choose a cheaper approach that lost the current platform. The comparison now disables mining for its actual travel costs, uses the nondestructive reachable set when scaffold exists, and requires a walk-only return to the previous stand. The same comparison applies to the cost-window selection path. Nondestructive reach is cached by grid revision, origin, main reach stamp and crouched-passage mode; rejected branches invalidate through the monotonic grid revision.

`build/slime1-walking-only-detour.out` passes the previously failing mid-build replan test, the wall-detour regression and existing efficiency tests. In the ongoing combined check, both Slime variants pass 562/562 with zero manual targets and independent replay accepted: 1,258 temporary operations, peak 59, about 1,105 walking blocks, estimated 25 min 40 s. Random cleanup seeds 80/180/181/220 and the subsequent full suite remain pending at this checkpoint. Native execution, Grim, commit and deployment are still required.


### Cleanup click ordering: checkpoint proof (28 October)

The walk-only comparison alone did not accept seeds 180 or 220 (`build/slime1-safe-detour-isolated.out`); expanding that comparison into every cost-window candidate was removed. Seed 220 fails in about six seconds, so this is not a time-budget explanation. Its first cleanup begins at step 478 from stand 1,9,8. The trace records each rejected removal and the scaffold access it would lose (`build/detour-seed-220.txt`). A diagnostic reconstruction of that exact prefix finds a safe click breaking 4,8,8 from the current stand 1,9,8 (`build/slime1-cleanup-first-pose-proof.txt`). Every other temporary block remains removable after that click. This is evidence for another pose, not permission to relax cleanup checks.

`Placer.findBreak` tried simple centre clicks from every stand before thorough clicks from any stand. A legal edge/sneaking click from the current stand therefore lost to a centre click elsewhere, which the cleanup guard correctly rejected because it abandoned another upper work area. The retained correction thoroughly checks the current reachable stand before searching other stands. Existing reach, ray stability, body and cleanup guards remain active. `BreakStandPreferenceTest` covers a small range-boundary scene; the larger recorded seeds still require independent replay. The interrupted test produced no final result; it was restarted as `build/slime1-current-break-pose-resumed.out`. Nothing has been deployed or called complete.


### Bounded cleanup reordering (28 October, continued)

`build/slime1-current-break-pose-resumed.out` passes seeds 80/180/181, all existing cleanup-efficiency checks, the wall detour and mid-build farm replanning. Seed 220 still fails: the current-stand fix removes two blocks but its next cleanup state has no direct alternative that preserves every scaffold certificate. Trying the acceptance guard inside every assisted pillar candidate did not recover it (`build/slime1-cleanup-220-route-proof.out`); that overload was removed. This supersedes the earlier hypothesis that searching another pillar base alone would suffice.

A separate controlled run disables the local stand preference throughout the one-stack and unrestricted retries. It independently accepts seed 220 with 275 placements, 16 justified manual blocks and complete scaffold cleanup (`build/slime1-cleanup-220-order-propagated-proof.out`, `build/detour-ordinary-220.txt`). The first experiment accidentally reset that mode in the unrestricted child; the mode now propagates. The planner therefore retries the ordinary stand order once only if the preferred order leaves owned scaffold. A clean plan keeps its short-route choices. Recovery is decided from the returned plan's complete scaffold ledger including inherited blocks; both attempts' time/check counts are reported. Failed recovery remains an explicit failure, never a success label. The independent validator is unchanged. The regression validates the returned plan rather than inspecting the rejected branch's private grid. Combined Slime/random/replan verification is running in `build/slime1-cleanup-reorder-combined.out`; full-suite and native acceptance remain pending.


### Combined checks passed; full build 7 (29 October)

`build/slime1-cleanup-reorder-combined.out` completed successfully in 4m22s. Both Slime variants, mid-build farm replanning, the breaking-position regression, all four recorded cleanup seeds (80/180/181/220) and the wall-detour test pass. No diagnostic source directory was included. The retained local comparison applies through `findNow`; the wider cost-window experiment remains removed. Current complete Slime plans use 2,450 temporary operations, peak 64, about 954 walking blocks and a forty-minute estimate. The earlier 1,258-operation / peak-59 numbers belong to the wider experiment and are not the final accepted configuration. Headless worker pools now use two processors too.

The full build is running as `build/slime1-full-build-7.out`, including all 300 random cases and the 50,000-block performance guard. No further implementation experiments are being added during acceptance. Next is the native Slime run, then required original-three/Grim checks. This is not Stage 8 completion, and nothing has been deployed or committed yet.


### Full build 7 and scoped cleanup preference (29 October)

Full build 7 completed 711 tests in 17m32s: two failed, one skipped. Random case 140 had one unjustified ENCLOSED refusal; the in-the-way clearing test removed 74 cells, equal to full clearing. The 50,000-block guard and recorded cleanup cases passed. Preserved artifacts: `build/slime1-full-build-7-fuzz-summary.txt`, `build/slime1-full-build-7-fuzz-failures.txt`, `build/slime1-full-build-7-clearing.xml`. The current-stand preference now lives in `Placer.findBreakHereFirst` and is used only during cleanup. Ordinary existence checks, terrain clearing and construction helpers keep their prior search. `Fallbacks.cleaning` is restored in finally. Case 140 joins the focused cleanup regressions. Full build 8 is running; Gradle runs the failed FuzzTest first. No live game run or deployment yet.


### STAGE REPORT — planner timeout blocker; native Slime next (29 October)

Full build 8 passed the formerly failing in-the-way clearing test. FuzzTest timed out at case 180 after its unchanged 150-second per-case limit, so it did not finish all 300 cases; `build/fuzz-summary.txt` is stale from build 7 and must not be cited for build 8. Both complete Slime plans still pass. The run was stopped at the identified Gradle test worker to avoid competing with the next native game. Evidence: `build/slime1-full-build-8.out`.

Stop further heuristic guesses at this repeated planner blocker. The extra cleanup reorder uses a fresh planner budget and may compound the pre-existing one-stack/unrestricted retry time; that timing hypothesis still needs profiling proof. No timeout, fixture, validator or test criterion has been relaxed. The task is incomplete; final full-suite, original-three and Grim acceptance remain mandatory. Proceed to the authorized native Slime test for real execution, stutter and rendered-breaking evidence, without another planner experiment first. No deployment or completion commit.


### Native response 4; reserve boundary fix; response 5 running (29 October)

Native response 4 failed after 549.5s / 474 steps: 464 placement actions, no retries, no replans, no server corrections. It paused with reserve 25 / carried 24 / one uncredited drop. The exact plan after step 474 has five ordinary placements followed by seven scaffold breaks, with zero scaffold placements before those recoveries. Artifacts: `build/slime1-response-4.result.txt`, `.trace.csv`, `.jfr`, `.out`, `.mining.json`. All ten recorded mining episodes began at stage 0, ended at 9 and progressed monotonically; no premature swings, 88 mining frames, maximum 22.389ms, zero over 100ms. Not every intermediate texture was rendered (`all_ten_stages=0`); this is not a claim of complete visual acceptance or a completed farm.

Runtime stock now reserves through the next planned scaffold break, including schematic consumption of the same item, then rechecks actual inventory. It never credits an uncollected drop. The initial whole-plan material check remains unchanged. `build/slime1-recovery-boundary-stock.out` passes the new recovery-boundary regressions plus scaffold ledger, restocking and stock tests. Response 5 is the next complete live Slime run with this change; no headless testing runs concurrently.

Asset preparation initially stalled downloading a newer language index (42 translation files plus pack.mcmeta). Prism's exact 1.21.1 index has every required object already in the dev cache. The newer dev index was backed up to `build/slime1-newer-asset-index.json`, and Prism's index was copied into the dev cache only. Launches now use `--offline -x downloadAssets`; this skips network asset refresh, not any in-game check. Prism originals remain unchanged. Preserve `build/slime1-response-4-asset-download.out` as the interrupted startup attempt, not a game result. Final full-suite/older farms/Grim acceptance, commit and deployment remain outstanding.

### Response 5 shortage, response 6 interruption and native result guard

Response 5 failed at 440/564 exact, with 62 owned scaffold blocks standing. It completed 597 steps / 654.8 seconds before pausing: reserve 2, carried 0, two uncollected drops. Neither drop was walk-reachable from the upper scaffold. No retries, replans or server corrections occurred. Its mining trace contains 47 monotonic episodes, 188 swings, no premature swings and no mining frame above 100 ms (maximum 63.146 ms). These are partial-run measurements, not acceptance.

The runtime reserve check now requests the existing safe descent/cleanup recovery before pausing when owned scaffold or stored stock can be recovered. Recovery is bounded to three attempts without real target progress; temporary work and replanning cannot renew it. The actual inventory still decides carried stock. The focused reserve, ledger and recovery regressions pass (`build/slime1-descent-stock-check.out`).

Response 6 closed at step 304 before writing a result. Its Gradle zero exit was not test success; the previous result file still belonged to response 5. Its trace and explicit incomplete status are archived as `build/slime1-response-6.trace.csv` and `.status.txt`; it did not reach the new recovery path. Commit `3c28665` makes both native Gradle tasks preserve the old result, write INCOMPLETE before launch and require a new PASS afterward. Missing, empty, FAIL and INCOMPLETE results are regression-tested by `verifyGameResultGuard`, included in check (`build/slime1-native-result-guard.out`).

Full build 9 finished in 17m07s: 716 tests, 713 passed, two failed, one skipped (`build/slime1-full-build-9.out`). Fuzz case 180 exceeded its unchanged 150-second timeout. The locality regression failed seed 140: MANUAL(ENCLOSED) at 10,0,8 is unjustified because the validator found a sneaking click from stand 12,0,5. Both complete Slime plans, four-tower cleanup, sealed box and the 51,308-block performance guard pass. Performance planning took 56,155 ms; independent validation took 4,543 ms and accepted the plan. Release dependency/dev-exclusion guards and the native result guard pass (`build/slime1-build-9-release-checks.out`).

The 120-second JFR records 494 ms total GC pause; the main method hotspots are walking-column clearance 15.14%, return-home reachability 14.69%, and line-of-sight geometry 13.57%. Thread snapshots identify case 180's active CPU work and nested unrestricted planning retry. A retry constructs another planner with a fresh deadline; the whole-case requirement still applies. No threshold, fixture or validator has been relaxed. Full report: `docs/BUILDING_PASS_2026-10-30.md`. No native acceptance or Prism deployment is claimed.
