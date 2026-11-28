# STAGE REPORT — building pass incomplete, Part 0 still open

The complete requested pass is still in progress. UI work remains paused. Existing uncommitted implementation work was preserved. Nothing was deployed to Prism.

## November 11 status

Visible run 19 failed at 529 of 566 Slime1 cells under the build's state
comparison (496 literally identical). It retained all four buckets and
recorded zero server position corrections. The watchdog first stopped a long
scaffold segment. A subsequent access route stalled at a crouched overhang.
The walker's generic stuck handler issued a forward jump, the player fell
more than three blocks, and the test stopped with six scaffold blocks still
in the world. The descent bookkeeping fix was made after this game compiled.

The separate stair-edge probe also failed. The planner reported fluid escape
at the water target and the fixture's basin-preservation check failed. The
probe had full terrain clearing enabled, which removed the prebuilt floor
under the water target. Run 22 preserved the basin with clearing off, then
reproduced the precise-stop stall. The crouched reroute stayed on the tread
and stopped after three attempts. The new two-tap correction keeps its route
inside the original tread's support band and keeps the 0.025-block tolerance.
It has a regression using the recorded stop position. Run 19 and 22 output
and results are archived under `build/`.

Focused batch 23 passed 33 of 34 tests, including the recorded overhang
stop and both full real Slime planner fixtures. The new recorded
post-cleanup replan validated all 41 remaining targets and failed the
120-second progress-gap check at 201.9 seconds. It built three separate
20-tread refill staircases. Visible run 24 passed the stair-edge scenario
with one exact water source, all 29 basin blocks preserved, seven crouched
risers, zero replans, zero corrections and zero scaffold left. The forced
descent scenario reached 76 of 153. The validator refused its replan when
the planner proposed an underfoot break on a floating tread with no safe
landing. The recorded input is `farm_forced_descent.json`. The planner now
requires the next full floor immediately below an underfoot macro break
and searches for a side click otherwise. Focused batch 25 accepted all 77
remaining targets in independent replay. The alternate-refill-click search
left the Slime gap at 201.9 seconds and was removed. Directly building
level links in refill routes also left the gap unchanged and added ten
temporary operations, so that experiment was removed.

Visible run 26 passed the filtered farm at 151/151 (146 literally
identical), 192.6 seconds, 3,678 build ticks and 38 scaffold removed. The
restart from the top of the half-built farm passed at 153/153 (143
literally identical), 232.6 seconds, with 36 scaffold removed after the
restart. Both ended with zero scaffold left and zero position corrections.
The forced-descent rerun also passed at 153/153 (146 literally identical),
zero scaffold left, zero position corrections, and no false fall report.
The entire visible batch passed. Its output and fresh result are archived
under `build/building-pass-farm-variants-26`.

Focused batch 28 tested side mining of a covered riser from the previous
tread. It passed the geometry and independent replay checks and lowered
the post-cleanup Slime replan from 662 to 496 temporary actions. The
longest gap dropped from 201.9 to 127.5 seconds, still above the 120-second
limit. The earlier 33-target replan passed at 74.6 seconds. Visible run 29
passed the basin probe with seven actual crouched riser breaks, exact water,
zero retries and zero replans. Its time fell from 105.8 to 97.0 seconds.
The same visible batch passed the two-chest and carried-shulker restock
farm at 153/153 (141 literally identical) in 278.1 seconds, with zero
scaffold left and zero position corrections. The basin mining trace
reported 109 swings, no premature swing, and no crack progression failure.

Focused batch 30 passed all seven checks. Connecting the stairs directly
to an existing upper stand avoided the provisional scouting pillar. The
two recorded Slime replan gaps are now 85.4 seconds for 33 targets and
83.8 seconds for 41 targets. Independent replay accepts both. The latter
uses 514 temporary operations, compared with 662 before the side break and
direct connection changes. Full visible Slime run 31 began with an accepted
562-target plan, 832 scaffold placements, 293 stand changes and about 896
blocks of planned walking. The prior visible plan used 848 placements,
309 stand changes and 1,029 blocks of planned walking. Run 31 stopped
mid-build without a fresh result. Its last activity was an ordinary walk,
and the cause of the process exit is unknown. Full Gradle build 32 is in
progress.

## November 10 checkpoint

Full build 15 completed 761 tests with one failure and one existing skip.
All original headless regressions passed, including all 300 fuzz cases and
the real farm efficiency gate. The only failure was the newly recorded Slime
access regression. The 51,308-block performance fixture planned all targets
in 59,042 ms and independently replayed in 4,447 ms. Reported timings are
from different runs on the shared desktop.

The recorded Slime replan now passes a focused test with all 33 remaining
targets and every estimated gap between verified placements below the
120-second watchdog limit. The first gap fell from 185 temporary actions to
79. Later gaps fell when the planner connected short landing extensions and
supported upper placements from existing faces. This still needs a full
native Slime run.

The first two small visible probes identified execution gaps in the planned
crouched placement. Run 16 moved the planned position back inside the tread
before solving the click. Run 17 preserved the pose and stopped at the lip
because the walker's support check sampled the body centre. The explicit
crouched approach and return now test overlap with the original full floor.
Run 18 placed all 30 basin states, including the water, and recorded six
actual overhang clicks, zero replans, zero corrections and zero owned
scaffold left. Its sole failed assertion counted the prebuilt basin as
already finished target work. The corrected fixture places only the water
and independently checks that all 29 basin blocks remain unchanged. Run 19
includes that fixture and the full Slime litematic in a visible test window.

The original Bone dispenser trace is still available. In
`run-selftest/smartbuilder/logs/trace-2026-10-27_20-11-57.csv`, row 90818
records yaw -2167.654 and pitch 11.474 in an outgoing look packet. Row 90823
records the corresponding west-face interaction 49.946 ms later. The
outgoing look was southward, as required for a north-facing dispenser. That
capture contains no server-side placement context, so the original east
result remains unexplained. The separate repair regression verifies real
mining, pickup and reuse without a spare dispenser.

## November 2 checkpoint

Latest checkpoint: `build/building-pass-full-build-13.out` ran 757 tests:
four failures, one existing skip. Three failures are seed 80 reported by the
fuzz, locality-cleanup and diagnostic tests; the fourth is farm efficiency
(82 temporary steps, unchanged limit 80). All other checks and release guards
pass. The 51,308-block performance guard passes at 53,234 ms plus 3,441 ms
independent replay. The full random suite remains 195 complete, 104 justified
partial, one invalid; no additional invalid cases were introduced.

Shared helpers now pass the new exact column-reuse regression (two temporary
steps at ground level and six for the elevated three-block column; zero rebuilt
scaffold, complete independent replay). Slime's 895 scaffold placements are
32.6% below the original 1,328 baseline (the 1,225 result was intermediate).
That baseline was incomplete/invalid, and walking increased, so overall
efficiency acceptance remains open.

The ray perturbation regression now allocates zero instead of 160,000 bytes
per 1,000 checks; cached scaffold power screening allocates zero instead of
192,000. Commit: `55117d3`. The power sets use primitive membership only;
propagation rules and queue order are unchanged.

The four-schematic SP run 12 ended without a final report. Its last log is
15:57:32 and no game process remained when checked later; the cause of that
interruption is not established. Its result is INCOMPLETE. A direct stream check
found 32,698,191 bytes of partial movement/frame trace despite Windows' stale
zero-length directory listing; the JFR stream is genuinely empty. That partial
trace can support diagnostics, not completed-build acceptance. Before interruption,
Slime reached 521 matched cells and reproduced a cleanup-cost bug: runtime
discarded an independently validated 122-step cleanup of 48 supports for
having zero placements, then planned 934 scaffold steps with those supports
still standing. Commit `6eb560c` exempts zero-target cleanup from that cost
heuristic, retaining mandatory validation and the original construction
threshold. The regression fails before and passes after, alongside recorded
cleanup, watchdog and release checks (`build/cleanup-plan-cost-after.out`).

A further certified-group rescue experiment was tested and reverted: it fixed
the original seed-80 cell but produced six other unjustified manual cells.
Evidence: `build/seed80-certified-group-failed.txt`; no validator or deadline
was relaxed. Source was restored before the new native run.

Slime run 13 completed FAIL at 529/566 StateMatch (496 literal). Every
owned scaffold was removed, all four buckets were retained, there were zero
server corrections and 38,198 desktop-safety observations passed. All 119
orientation checks passed. The zero-target cleanup-cost assertion passes:
48 owned supports at 521 cells were removed before upper construction reached
529. Further access construction still triggers the unchanged 120-second
no-target watchdog. A recorded 35-target input requires 185 temporary actions
before its first permanent placement and leaves one upper hopper unreachable;
`RecordedRefillAccessTest` now preserves this failure without relaxing it.

The aim trace passes: 1,051 interactions, zero final corrections. The strict
mining checker rejects the final episode (0 through 8). The trace ends in the
middle of that break, before the STOP packet and completion, because the last
buffered rows were never explicitly flushed on a terminal build. This is
incomplete animation evidence, not proof that texture 9 rendered. Terminal
build paths now flush a BUILD_END event; native verification is pending.

Run 13 profiling: 300 GC pauses, 3,116.568 ms total, 149.397 ms maximum.
The primitive redstone membership hotspot is absent from the top allocation
samples. Frame median 16.69 ms, p99 19.64 ms, 1% low 45.21 FPS, maximum
268.1 ms. GPU scope mean 0.802 ms, maximum 18.773 ms over 93,908 samples;
whole-game resident peak 1,562.6 MiB, process priority always Normal.
Builder tick CPU totals 3,626.1 ms across 37,232 samples; the Windows counter
is quantized, so its zero p99 is not evidence of zero CPU cost. These are
incomplete-build measurements; visible farm acceptance remains outstanding.

The pillar batching experiment worsened Slime to 1,514 temporary operations
and failed both Slime tests; it was reverted. A crouched refill return search
also failed the recorded access regression and was reverted. No acceptance
threshold, watchdog interval or validator rule was weakened. The phase-order fallback experiment produced an invalid replan and was
reverted. The recorded target at 104,-35,6004 is a west-facing hopper.

Visible SP run 14 passed the farm (153/153) and brewer (62/62 placeable,
one documented creative-only light). Both removed every owned scaffold and
recorded zero server corrections. The brewer retained its bucket. All 7,853
focus and cursor observations passed, and the 62 rendered mining episodes
passed the strict checker. Each trace ends with BUILD_END. Commit `c315a92`
flushes terminal trace evidence. Farm frame median was 16.69 ms, p99 was
19.29 ms, and 1% low was 46.46 FPS, with four frames above 40 ms.

A temporary return step at 12,0,9 lets seed 80 place 13,2,5 while retaining the
route back to its original anchor. The first broad run caught a separate seed
180 regression where that rescue path could use temporary support for a
falling block. The normal permanent-support prerequisites now apply before
attempting the rescue. Both recorded seeds pass in isolation. The full suite
with the guard is running.

Retaining access while extending a short helper column reduces farm scaffold
operations from 82 to 76, with 153/153 and independent replay. The unrestricted
variant regressed full Slime to 2,702 operations and was rejected. The short
variant passes both full Slime planner fixtures at 895 scaffold placements on
the canonical fixture. The recorded mid-build replan still leaves a hopper
unreachable and spends an estimated 175 seconds on 185 temporary actions before
its next target. Crouched edge placement for staircase risers is experimental
and awaits independent replay and native testing.

Slime run 11 finished FAIL at 509/566 (482 literally identical states). It
removed every owned temporary block, retained all four supplied buckets, and
recorded zero server position corrections. All 34,332 desktop observations
passed. The independent mining trace accepts all 381 episodes, with no
premature swing or progression failure; the longest mining frame was 21.601 ms.
The new aim trace records 907 block interactions, zero final corrections and
zero attempts over the one-correction limit. Its native statistics say zero
retries, but failed actions log two groups of three failed attempts; the
successful-action-only counter must not be used to claim zero failed attempts.
These successes do not make the
incomplete schematic an accepted build. Evidence: `build/building-pass-slime-11`
result, trace, aim and mining files; plan inputs use the `slime11-` prefix.

Run 10 was interrupted after repeated scaffold work at the same completion
count, and remains INCOMPLETE. Scaffold actions had reset the no-target-progress
replan counter; only verified schematic/repair progress now resets it. The
watchdog duration and retry limit are unchanged. Its focused regression passes;
the full Slime acceptance remains open.

Reversing the manual rescue order was tested and rejected on November 2. Seed
80's original missed cell changed, but the independent validator found two
other unjustified manual cells (9,1,2 and 3,1,3). The experiment was reverted;
the failed trace is preserved as `build/seed80-reverse-rescue-failed.txt`.

Slime run 11 also contains failed non-sneaking clicks against redstone dust.
Pinned Yarn `RedstoneWireBlock.onUse` toggles dust shape and can consume those
clicks before block placement. The regression's native before/after
proof now reproduces SUCCESS with an empty target before the fix, then places
the concrete and preserves dust after the fix. All 119 orientation checks and
the exact-stock repair pass (`build/redstone-wire-native-interaction-after`).
The fix is committed as `91a3370`. Do not count this as a complete Slime build.

The grouped direct-manual retry experiment also failed seed 80 at 13,2,5 and
was reverted (`build/seed80-group-rescue-failed.txt`). The original independent
validator and all deadlines remain unchanged.

A fresh cold planner recording passes the unchanged 60-second guard:
51,308 blocks, zero manual, 54,701 ms planning and 3,662 ms independent replay.
JFR reports 94 GC pauses totalling 909.959 ms, maximum 28.403 ms. Repeated
candidate-stand sort arrays are among the largest sampled allocations. The
allocation regression records 1,912,000 bytes per 1,000 searches before scratch
reuse and 344,000 afterward (82% less). The second cold guard passes at 54,581 ms
with identical step/placement/candidate counts; this is not a significant proven
time improvement. Commit: `6b06dd7`. The fixture check passes all four schematics'
placement/validation checks, the sealed box and tower cleanup, but fails seed 80
and the modern-rule farm's 82 temporary steps against its unchanged limit of 80.
Evidence: `build/building-pass-planner-cold-1` and
`build/stand-search-allocation-before.out`.

Run 11 frame measurements: 16.67 ms median, 19.70 ms p99, 121 ms maximum,
46.53 FPS 1% low, 19 frames over 40 ms. GPU queries now capture both native
availability checks: 99,362 samples, 0.4434 ms mean, p95 below 1.2 ms, p99 below
2.0 ms, 15.879 ms maximum. Scope is native render through framebuffer blit,
before swap/FPS limiting. The 1,724 process samples show peak resident
1,522.4 MiB, peak private 1,696.2 MiB, mean 0.38 and peak 2.86 CPU cores, always
Normal priority. Process numbers include the whole game. Builder-only tick CPU
is already recorded separately in the trace and is being added to the analysis.

The required standalone `planFile` command initially failed because the new
primitive fluid implementation's Fastutil jar was absent from that task's
classpath. Commit `da573d3` adds Minecraft's exact resolved Fastutil jar, without
launching the Minecraft runtime or adding a mod dependency. Both commands now
run: Bone plans all 388 placeable blocks with independent validation; the raw
brewer export reports its unconfirmed water seal and dependent power refusals
(six manual blocks), whereas the confirmed-seal headless acceptance passes.

The earlier four-schematic visible SP run was started under
`build/building-pass-four-sp-12`, with JFR, GPU and process sampling enabled.
Compiled-class hashes are saved. At its first Slime sweep, 440/566 matched,
versus 425 in run 11; the earlier failed concrete cell has since placed. This
was progress, not final acceptance; that run is now classified INCOMPLETE above.
No CPU-heavy checks run alongside native games.

## October 31 continuation — latest evidence

November 1 continuation: Slime run 9 failed at 529/566, with 45 owned scaffold
blocks left, zero retries, six replans and zero server position corrections.
The independent validator rejected its final cleanup plan before execution:
110,-57,6007 would remain. The run passed the previous upper descent and dry
trapdoor failures. All 31,563 desktop safety observations passed. Evidence uses
`build/building-pass-slime-9`; each replan input is preserved with the `slime9-`
prefix. The final cleanup snapshot is now a permanent recorded regression.
Its root cause is a single preferred mining stand: the roof stand at
109,-56,6009 loses its escape when 110,-57,6007 is mined. After ordinary cleanup
stalls, trying other existing reachable stands removes all 45 recorded supports
without relaxing any guard. The recorded check plus six earlier cleanup/access
checks pass (`build/slime-lower-cleanup-alternate-check.out`); native proof is
still outstanding.

Run 9 median frame time was 16.69 ms, p99 19.58 ms, maximum 263.1 ms, and 1% low
45.42 FPS, with 23 frames above 40 ms. Its process sampler recorded 1,587
one-second samples: peak resident 1,547.5 MiB, private 1,723.4 MiB; mean 0.41
CPU cores, peak 3.17 cores, always Normal priority. These are whole-process
measurements, not CPU attributable solely to SmartBuilder. The mining checker
rejects one of 375 episodes (105,-54,6010 ended at texture 3); no premature swing
or mining frame above 100 ms was observed. The trace proves the incomplete
episode was explicitly aborted by the 120-second watchdog during underfoot
mining, then successfully mined after recovery. The strict checker still fails
that sequence; its criteria have not been relaxed. Do not reset the stall timer
on scaffold activity: LESSONS.md R7 forbids repeating that livelock pattern.

The case 80 thorough-retry and broader concrete-access experiments both failed
to repair its final manual and were reverted. The final recorded click exists
in the forward movement graph but has lost the planner's route back to its
anchor. Keep that stronger escape rule and the unchanged independent validator;
the failure needs an earlier ordering or recoverable access solution.

The full build is running again in `build/building-pass-full-build-10.out`.
Its 300-case fuzz test has finished: 195 complete plans, 104 independently
justified partial plans and one rejected plan. Case 80 leaves 13,2,5 manual for
NO_LOS although the final validator finds an edge click from 12,0,8. The locality
suite independently reports the same failure. A focused recorded-seed regression
has been added; no timeout or validator rule is changed.
The focused recorded-seed check passes without relaxed timeouts or validator
rules (`build/final-world-recovery-check.out`): seed 180 plans in 77,692 ms
plus 3,527 ms independent validation; seed 140 in 130,462 ms plus 2,126 ms.
Seed 180 previously repeated its complete plan without the preferred scaffold
limit even when the bounded schedule independently validated. Keep that checked
schedule instead of starting the redundant unrestricted retry. The experimental
final-world continuation was removed after it regressed Slime exactness; it is
not part of this fix. The full 300-case suite must still finish.

Slime run 7 failed at 485/566 after cleanup mined a correct dry trapdoor that
still needed water. The recorded regression protects installed dry components
from terrain clearing, while keeping their fluid work pending. Run 8 passed
that native regression and reached 519/566, then failed on a live descent route
during scaffold cleanup. The corrected departure-column sweep has a recorded
independent-motion regression; native completion remains unproven. Run 8 stopped
with 50 owned scaffold blocks still present, four replans and zero placement
retries; it is a failure, not a completed cleanup.

Run 8's unchanged mining-frame checker accepts all 184 episodes: stage 0 through
9 in monotonic order, zero premature swings and no mining frame above 100 ms
(maximum 24.6 ms). Fast tools legitimately skip intermediate stages. Desktop
checks passed 20,070 observations. Median frame time was 16.68 ms, p99 19.93 ms,
maximum 794.5 ms; 1% low was 18.3 FPS (reciprocal of the mean worst 1% frame time).
Seven small aim curves per 764 block interactions equal 0.92 per 100; this
denominator includes all block interactions. GC pauses totaled 2,662.993 ms,
maximum 107.788 ms. These measurements do not meet the smooth-performance goal.
Raw evidence uses the `build/building-pass-slime-8` basename.

The sections below retain earlier checkpoints and failures for comparison.

## Continued work: fresh Bone single-player PASS

`build/building-pass-bone-3.result.txt` begins **SELFTEST RESULT: PASS**.
Bone finished 425/425 under the project's full-state matching contract
(423 byte-identical including transient/content values), with no documented
fluid/manual exceptions, zero scaffold blocks or stray dirt left, all 19 supplied
buckets retained, zero retries, zero replans and zero server corrections.
The run took 1,410.1 seconds including planning: 574 placement actions, 186
scaffold breaks, 122 pillar jumps and 773 total steps. Cleanup took 162.7 seconds;
there were zero dedicated scaffold pickup trips. Remaining dropped items are
explicitly reported and were not collected unnecessarily.

The independent packet audit accepted all 187 real mining starts against the
visible crosshair. Desktop assertions passed 29,430 observations with no focus
or cursor capture. All 118 native orientation cases passed. The original failing
dispenser was placed north at yaw -2167.4, near the original -2167.7 pose; the
original intermittent east-facing outcome remains unexplained, so no orientation
root-cause claim is made. Further runs include server-side placement diagnostics.

The separate exact-stock native regression starts with zero spare dispensers,
mines the wrong-facing one and finishes 2/2 exact with zero retries/replans/
corrections (`build/repair-exact-stock-final.result.txt`). Both permanent and
temporary acknowledged removals now update the expected observed state, avoiding
false outside-edit replans. This full Bone run had zero such false-edit events.

Bone run 2's lava stop was a safe-plan/loose-stop mismatch: planned
109.50,-55,4009.50 versus actual 109.62,-55,4010.34. The live two-block buffer
correctly refused; recovery searched only the unsafe current floor. Adjacent-floor
search now preserves the buffer, visibility, support and walking checks. The
recorded-position regression passes. Bone run 3 chose a different safe source
order and completed, so it is not proof that this correction branch executed.

Fluid simulation allocation fell from 24,659 to 8,272 bytes for the unchanged
113-cell envelope, with all four real schematic planner fixtures and fluid
rollback/seal regressions passing (`build/fluid-primitive-storage-check.out`).
The fresh native JFR and trace are archived as `build/building-pass-bone-3.jfr`
and `.trace.csv`; their full performance comparison is pending. This run inherited
quiet 320x240 graphics, so it is not normal-window frame-rate acceptance.
Future visible runs reset size overrides and read only graphics choices from
Prism, with a 60 FPS cap, sound off and the same focus/cursor protections.

Slime's two real piston heads were incorrectly excluded by the native harness
(564 of 566 cells checked). It now shares the production real-head predicate and
checks all 566. Both fixture-selection regressions pass; native Slime remains
outstanding. The latest pending planner work tries direct recovered clicks before
expensive helper rescues and delays dry-install scaffold until available
structural placements are exhausted. These changes are being checked against
the unchanged validators and timeouts; the historical failures below are not
claimed fixed.

## Changes in this continuation

Later checkpoint: `build/building-pass-before-slime-check.out` passed all four
real planner fixtures, water/scaffold budget and stock regressions, cancellation,
fixture selection, mining audit, visible-option reset, release exclusions and
native-result guards. `build/mining-final-frame-check.out` passed all five crack
tests plus the unchanged break timing tests. The visible full Slime run is active
(`build/building-pass-slime-7.out`, JFR of the same basename); no result is claimed.

The dry-install deferral reduces Slime scaffold placements from 1,225 to 895
(26.9%), while keeping 562/562 planner targets, zero manual and peak 64. Standing
changes rise 293 to 310, walking about 967 to 1,040; planning was 10.5 versus
11.5 seconds in the first comparison. Bone's corresponding planner scaffold
placements fall 190 to 75, with zero manual; walking rises 976 to 1,018. Thus
the full efficiency target is not accepted. Seed 140's independent replay now
passes (1,634 placed, 94 justified impossible, zero leftover scaffold); case 180
still times out at 150 seconds, and its eventual 211-second plan fails 23
validator checks. Preserve `build/planner-followup-recorded-cases.xml` and
`build/seed180-followup-failed-timeout-plan.txt`. No timeout was increased.

Bone run 3 JFR: 230 GC pauses totaling 3,004 ms, median 7.729 ms, p95 42.199 ms,
p99 83.191 ms, maximum 98.025 ms. The preceding run had about 23 seconds total
pause and a 7.99-second maximum. Weighted allocation and CPU details are in
`build/building-pass-bone-3-profile-summary.txt`; these are allocation samples,
not exact byte totals. Trace median frame time is 16.68 ms, maximum 2,315.5 ms;
161 frames exceeded 40 ms. Smooth-performance acceptance remains open.
The 186-break frame checker found no premature swing, but five incomplete final
texture sequences and two mining frames above 100 ms (maximum 204.96 ms).
The finish-frame correction is now under native test; the earlier native PASS
does not override this separate failed visual check.

- Added bounded scaffold-stock descent recovery. The reserve check can use the existing walking descent or validated cleanup-only recovery instead of asking for more dirt while owned scaffold remains in the world. Three attempts without real target progress are the limit; scaffold operations and replans do not reset it. Uncollected drops still count as zero carried stock. New recovery tests, existing reserve tests and scaffold-ledger tests pass. This change remains uncommitted and lacks native end-to-end proof.
- Committed `3c28665`, **Fail native test tasks on incomplete or failed game results**. Each native task preserves its previous report, writes INCOMPLETE before launch and requires a final PASS afterward. Regression checks reject missing, empty, FAIL and INCOMPLETE reports for both tasks. This prevents an interrupted game with process exit zero from passing Gradle. It is a tooling correction, not a part-completion commit.
- Recorded both findings in LESSONS.md. No assertion, timeout, fixture or validator was weakened.

## Verification on the combined working tree

| Check | Result | Evidence |
| --- | --- | --- |
| Full `gradlew build` | **FAIL: 716 tests, 713 passed, 2 failed, 1 skipped; 17m07s** | `build/slime1-full-build-9.out` |
| Four-tower cleanup regression | PASS, original limits unchanged | Full build 9 |
| Sealed box with interior blocks | PASS | Full build 9 |
| Locality cleanup regression | **FAIL, seed 140** | `build/slime1-full-build-9-locality.xml` |
| 300-case fuzz | **FAIL, case 180 timed out at 150 seconds; did not complete all cases** | `build/slime1-full-build-9-fuzz.xml` |
| Farm, brewer and Bone headless fixtures | PASS | Full build 9 |
| Both Slime headless fixtures, including refill home | PASS, 562/562 targets, zero manual entries, independent replay accepted | Full build 9; `build/slime1-current-plan.txt`, `build/slime1-refill-current-plan.txt` |
| 51,308-block performance guard | PASS: planning 56,155 ms; validation 4,543 ms, accepted | Full build 9 |
| Recovery/reserve/ledger focused tests | PASS | `build/slime1-descent-stock-check.out` |
| Native result guard regression | PASS | `build/slime1-native-result-guard.out` |
| Release dependency/dev-exclusion guards | PASS | `build/slime1-build-9-release-checks.out` |
| Fresh completed native acceptance | **NOT established** | Response 6 interrupted; see below |
| Fresh Grim acceptance and repeated Bone/Slime runs | NOT run in this continuation | Still required |

The locality validator found a legal placement for the target left MANUAL(ENCLOSED) at `10,0,8`: stand `12,0,5`, player X/Z `12.31,5.31`, sneaking, clicking `10,-1,8`. The planner's refusal is wrong; the validator is correctly failing it.

Case 180 again exceeded the existing 150-second whole-case limit. Thread dumps show active computation, not a sleeping or blocked worker, including a nested unrestricted retry. Each new Planner currently creates a fresh deadline. That can compound whole-call runtime; bounding deadlines alone would not prove a complete valid plan. Preserve the failed input and profile before another algorithm change. Earlier failed heuristic attempts are recorded in SLIME1.md; do not repeat them or extend the test limit.

## Native evidence and risks

Slime response 5, from before the descent change, failed at **440/564 exact** after 597 steps / 654.8 seconds. It had 62 owned scaffold blocks still standing, zero carried dirt, and two uncollected drops that were not reachable from the upper scaffold. It had zero retries, replans or server position corrections. This is a shortage/recovery failure, not success with a documented exception.

Its mining trace records 47 monotonic episodes, 188 swings, no premature swings, and no mining frame over 100 ms (maximum 63.146 ms). Not every intermediate crack texture was rendered. These partial-run figures do not prove complete-build smoothness or 60 FPS acceptance.

Response 6 used the visible window with the existing no-focus/no-mouse-capture flags. It closed at step 304 before reaching the new recovery path and before the result writer ran. Gradle printed success, but the old result file still belonged to response 5. Archive: `build/slime1-response-6.out`, `.jfr`, `.trace.csv`, `.status.txt`. **There is no response 6 PASS result.** No dev-game process remains running.

The requested new runtime focus/cursor assertion is still outstanding; existing prevention mixins are not that assertion. Current-tree native Bone dispenser facing, wrong-state break/drop/reuse, complete cleanup and Grim behavior also remain unproven.

## Profiling and efficiency measurements

The full-build planner JFR is a 120-second sample: `build/slime1-full-build-9-planner.jfr`; top methods are in `build/slime1-full-build-9-hot-methods.txt`. Movement-column clearance accounts for 15.14% of execution samples, return-home reachability 14.69%, line-of-sight geometry 13.57%. Total GC pause is 494 ms across the sample. This profiles headless planning, not live rendering or GPU cost.

| Slime diagnostic metric | Recorded baseline | Current complete headless plan |
| --- | ---: | ---: |
| Placement targets built | 540/562, invalid manual refusals | 562/562, validator accepted |
| Temporary operations | 2,656 | 1,790 |
| Scaffold placements | 1,328 | 895 |
| Peak scaffold | 62 | 64 |
| Stand changes | Not recorded here | 310 |
| Approximate walking distance | 693 blocks | 1,040 blocks |
| Planning time | 13.9 s | 9.364 s in full build 13; timing varies |

Scaffold placements fell **32.6% from the original baseline**. The 1,225 count
used in earlier updates was an intermediate checkpoint, making the later
1,225-to-895 improvement 26.9%; it is not the original before/after comparison.
Walking increased. The baseline was incomplete and invalid, so these remain
diagnostic numbers, not a controlled acceptance comparison. Current complete
live ticks, turn counts, yaw travel and a four-schematic before/after table
remain unavailable; partial native frame/CPU/RAM/GPU measurements are above.

## Status by requested part

| Part | Status |
| --- | --- |
| 0 — root failures | **Open:** seed 80 remains invalid; reverse-order and grouped direct-rescue experiments failed and were reverted. Seed 180 timeout regression passes. Bone completes and exact-stock repair passes, but the original east-facing cause is unproven. |
| 1 — smarter planner | Not accepted. Slime uses 32.6% fewer scaffold placements than its original incomplete baseline, but walking increased and complete comparable measurements are missing. |
| 2 — walking | Existing short-move/route work retained; complete native/Grim and turn/path measurements missing. |
| 3 — aiming and mining | Slime 11 passes all 381 rendered mining episodes and the one-final-correction trace guard (907 interactions, zero final corrections). Complete aiming/Grim acceptance remains open. |
| 4 — performance | Native CPU/allocation/GC/frame traces captured; stutters and full GPU/CPU/RAM comparisons remain open. Runtime focus/cursor assertions are implemented and pass the latest runs. |
| 5 — automatic Slime | Permanent fourth fixture is documented and headless complete; latest native run 11 fails at 509/566. All 566 cells are checked, including the real piston heads. Dust-click root fix passes its native regression; full rerun is required. |
| 6 — scaffold | Bone 3 removes every owned block with no dedicated pickup trip. Slime 11 also removes all owned blocks and retains 4/4 buckets, but the schematic remains incomplete; complete build and Grim acceptance are still required. |
| 7 — full verification | Not satisfied: full build fails; fresh complete SP/Grim matrix and three Bone/Slime Grim repetitions missing. |

## Owner's Prism test steps, after the failing build is repaired

The current build fails its tests, so `deployToPrism` is blocked. Do not skip tests to install this checkpoint.

1. Close Minecraft completely. Open PowerShell and paste:

   ```powershell
   Set-Location 'D:\Tools\lipriv2'
   .\gradlew.bat deployToPrism --no-daemon '-Dorg.gradle.jvmargs=-Xmx512m -XX:ActiveProcessorCount=2' --max-workers=1
   ```

2. In Prism, select the **1.21.1** instance, choose **Edit > Mods**, and disable the other builder addon, such as Smart Printer Addon. Two builder addons can conflict. Keep Fabric API, Litematica, MaLiLib and SmartBuilder enabled.
3. Launch that instance and use a disposable survival test world. Load and place `slime1.litematic` with Litematica. Supply materials and tools, press **J**, then choose **Start** on the Dashboard.
4. Repeat with **Bone Bottem** in a separate empty area. Acceptance requires the full-state verification to finish, no material shortage while recoverable stock exists, every scaffold block removed, buckets retained, and no server corrections. Keep the log from `<instance>\minecraft\smartbuilder\logs\` if it stops.

The original Prism jars and schematic files were not changed. Java 21 was rechecked and is installed. The referenced RTK.md was not present in the workspace.
