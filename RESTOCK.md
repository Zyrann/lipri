# RESTOCK.md - Stage 7: fetching materials from containers and shulker boxes

The owner starts with only tools (and maybe a few blocks). The builder takes what the build needs out of chests, barrels, ender chests and shulker boxes
by itself, the way a player does: walk there, open it with a right-click, shift-click the stacks, close it, walk back, plan again.

Everything here was checked in the real game (`gradlew runSelftest`) and on the GrimAC test server (`gradlew runServertest`); the results are at the end.

## What counts as a source

| Source | How it is chosen | Notes |
|---|---|---|
| Marked containers | `/lipri source add` while looking at a chest / trapped chest / barrel / ender chest / shulker box | Saved per world in `Lipri/sources/<world>.json`. Any distance the walker can reach (the chunks in between must be loaded: render distance). |
| Nearby containers | module setting **use-nearby-containers** (default OFF), radius **nearby-container-radius** (default 16) | Any chest, barrel, ender chest or shulker box within the radius of the player, found through the loaded chunks' block entities. A trapped chest is never used this way. |
| Shulker boxes in the inventory | module setting **use-shulkers-in-inventory** (default ON) | Put down, opened, emptied of what is needed, broken, picked up again (see below). Their contents are known without opening (the item carries them). |
| Ender chest | an ender chest that is already placed (marked, or nearby) | Used like a chest. The builder never breaks one. |

**Never a source, whatever the owner marks:**

* a container that is part of the schematic (every block of the placement counts, also the ones `/lipri ignore` leaves out): `/lipri source add` refuses it, and a
  container that turns out to be one is skipped;
* a container in a cell the owner ignored (same rule: the unfiltered placement decides);
* a **trapped chest** unless it was marked by hand (opening one powers redstone, so it is only opened when the owner chose it);
* a container nobody marked that stands **inside the box of the build** (the smallest box around the schematic) in a cell where the schematic has air: the build may clear it, so it is the build's business, not a source (mark it by hand to say "take from this one");
* anything not in the list above (hoppers, dispensers, furnaces...).

Nothing is ever put INTO a container, and nothing is ever dropped or thrown.

## Commands

```
/lipri source add        mark the container you look at
/lipri source remove     forget the one you look at
/lipri source list       every marked container, what it held when last looked into, what else is used, shulker boxes still standing from an earlier run
/lipri source clear      forget them all
/lipri materials         needed / in the inventory / in containers (which, and what they held) / missing - "MISSING EVERYWHERE" is said before anything is built
```

The client is never told what is inside a chest (LESSONS.md S5-18), so what the lists show is what the builder **saw the last time it opened** the container.
A container it has never opened is listed as "never looked into": it is opened when the build starts (before anything is called missing), and then the list is exact.

## When the builder goes

A trip is planned, not forced by running out.

1. **At the start** (after the first plan): whatever the plan lacks in the inventory and the containers hold - or may hold, if they were never opened - is fetched first. Containers that
   were never opened are opened (a "survey"), at most twice per start. If after that something is still missing in every container, the build does not start and says
   what is missing, with what each container holds.
2. **During the build**, at every step boundary: the next `restock-lookahead` steps (default 40; extended to the end of a whole run of power sources / observers it reaches into) are looked at.
   If something they place is not in the inventory, a trip is made at the **next good moment**: on the ground (never on a scaffold pillar), no follow-up click pending, not in the middle of a run of
   redstone power sources / observers.
3. **An item runs out unexpectedly** (an action reports it missing): if a container holds it, the builder comes down from its pillar (the existing descent) and fetches it; otherwise it
   stops and names the item and the count, as before.

**What a trip takes:** what the rest of the plan needs, scaffold blocks included, as many whole stacks as fit. Matching container slots are clicked in ascending slot order,
independently of item-map iteration. Carried shulkers use numeric inventory-slot order; equally distant world containers use coordinates and their stable id to break ties.
Capacity is allocated to upcoming materials first. If the inventory cannot hold everything still needed, later materials stay in storage until their turn; spare slots
are not filled with later buckets that would block the next trip. When everything fits, the trip still fetches the whole remaining list.
Stacks that already exist take what they can; the
rest needs free slots, `restock-reserve-slots` stay free - default 1 - for the drops of the scaffold and for a shulker box that comes back). If there is no room for what the
containers hold, the build **stops and says the inventory is full of things the build does not need**; it goes on when the owner has made room and typed `/lipri resume`.

**After a trip** the player walks back to the build and the build is planned again from where he really stands (the same approach as at the start).

## How a container is opened (nothing a player would not do)

* A spot to stand within 3 blocks of the container, reachable by the walker, with a clear click - the same line-of-sight, reach and aim rules as every other click.
* A normal right-click (never sneaking), made at the start of the executor's tick, after the look was sent (the packet order of LESSONS.md R22).
* The container screen is the builder's own: the safety rule "a screen opened -> pause" does not apply to it (`ExecContext.ownScreen`), and the stuck watchdog does not count a trip as lost time.
* Inventory clicks only while the screen is open and the player stands still: a reaction time after the screen shows (8 ticks), then one shift-click at a time, 3 - 8 ticks apart, whole stacks only; then the
  screen is closed with the close packet. If the player is moved or the screen closes early, the stop is given up and the next container is tried.

## Shulker boxes in the inventory

1. A spot **outside the build** (its box plus a margin of 2, and the cells to clear), flat, with the cell above free and one more above that (the lid opens into it), no fluid next to it, within 12 blocks sideways and 9 blocks below the player (`RestockSpots.SEARCH`, `DEPTH`: Bone Bottem's walkway puts him 5 blocks up on the structure with the only flat ground at the bottom), reachable, with a clear click on the top of the block under it.
2. The box is written to the **ledger** (`Lipri/sources/<world>-shulkers.json`) BEFORE it is placed; it is crossed out only when it is back in the inventory.
3. It is opened like a chest and emptied of what the plan needs (one slot of the inventory is always kept free for it).
4. It is broken with the best tool in the inventory and picked up again (the drop is walked to if it rolled away). Back in the inventory = the count of that kind of box is what it was before.
5. If it cannot be found after 11 seconds the **build stops** and says the exact place. The ledger still lists it; `/lipri source list` shows it, and the next `/lipri start` walks there first and picks it up.

Whatever happens in the middle (a failed click, a closed screen), once a shulker box stands in the world every path leads to breaking and picking it up.

### One count for everything (interface fix pass, 2026-10-03, LESSONS.md UI-15)

What the build "has" is ONE number per item, `materials/MaterialStock` (the builder reads it as `Restocker.Held`): the inventory stacks PLUS the contents of every shulker box in the inventory (read from the item's container data component). The Dashboard, the Materials tab (with its "Shulker" column), the HUD, `/lipri materials` and the builder's missing-material check all call it, so a build whose materials sit only in shulker boxes shows 0 missing everywhere (`ShulkerCountTest`, and `ShulkerUiSelfTest` in the game).

## Settings (module "smart-builder", group Build)

| Setting | Default | |
|---|---|---|
| use-nearby-containers | off | also use any chest / barrel / ender chest / shulker box near the player |
| nearby-container-radius | 16 | blocks, every direction |
| use-shulkers-in-inventory | on | |
| restock-lookahead | 40 | steps |
| restock-reserve-slots | 1 | free inventory slots a trip leaves |

## Code map

* `restock/RestockMath` - pure Java, unit-tested: needs per step in order of first use, what runs out soon, which whole stacks to take so they fit, the route over the containers.
* `restock/Source`, `SourceBook` - the marked containers (saved per world), what was seen inside, the candidates (marked + nearby, never the schematic's own).
* `restock/ShulkerLedger` - the shulker boxes that stand in the world because of the builder.
* `execute/Restocker` - the session's side: what the plan places per step, when to go, the problems that stop the build.
* `execute/RestockAction` - the trip itself (walk, open, take, close, shulker place / open / break / pick up).
* `execute/RestockSpots` - where to stand, where to put a shulker box.
* `command/SourceCommands` - `/lipri source ...`.
* Tests: `RestockMathTest`, `SourceFileTest` (pure), `dev/RestockScenarios` (in game).

## Not done / known limits

* There is no `/lipri source scan`: the builder only knows containers you marked, containers within `nearby-container-radius` of the player (when that setting is on) and shulker boxes in the inventory.
* A marked container in a chunk that is not loaded (beyond your render distance) is still a source (the file says what it is); the walk there works as far as the chunks in between are loaded - the build says so and stops when it cannot get there.
* What a container holds is only known after the builder opened it once (the client is never told, LESSONS.md S5-18). Before that it is listed as "never looked into" and is opened when the build starts.
* Nothing is ever put INTO a container, and the builder never breaks an ender chest or a chest of yours - only the shulker box it put down itself.
* A shulker box that stands in the world because of a crash is picked up by the next `/lipri start` (the ledger file `Lipri/sources/<world>-shulkers.json` remembers it).

## Testing it in your real game (Prism)

1. Close Minecraft completely.
2. In PowerShell: `cd D:\Tools\lipriv2` and then `.\gradlew.bat deployToPrism` (builds the addon and copies it into the Prism mods folder; it only replaces `lirpri*.jar`).
3. Start the 1.21.1 instance in Prism. **Disable the other builder addon (`smart-printer-addon-1.0.0.jar`) for this test**: two builders loaded at once can fight over the same Litematica placement.
4. Put the materials of a small schematic in a chest. Stand where you can see the chest and type `/lipri source add` (it says "Marked the chest at ..."). `/lipri source list` shows it ("never looked into yet").
5. Empty your inventory except for tools (an iron shovel and pickaxe are enough). Load the schematic with Litematica as usual and type `/lipri materials`: the table shows needed / in inventory / in containers / missing.
6. Type `/lipri start`. The builder walks to the chest, opens it, takes what the plan needs, comes back and builds. The log `Lipri\logs\build-<time>.log` has a "RESTOCK TRIP" line per trip with the container and the counts.
7. Shulker box variant: put the materials in a shulker box, keep the box in your inventory (no chest marked) and type `/lipri start`: the builder puts the box down on a free flat spot next to the build, opens it, takes what it needs, breaks it and picks it up again. Check that the box is in your inventory at the end.
8. "Any container nearby" variant: open the Lipri screen (J), tab SETTINGS, section Restocking, and switch on `use-nearby-containers` (radius 16 by default); no `/lipri source add` is needed then.
9. If something goes wrong, paste `Lipri\logs\build-<time>.log` (the `RESTOCK` lines) and the output of `/lipri source list`.

## Test results

Everything below was run on the final code on 2026-10-02 (`gradlew build`: 448 unit tests, 0 failed, among them `RestockMathTest` and `SourceFileTest`).

| Scenario (in game, flat survival world, only tools to start with unless stated) | Single-player `runSelftest` | Grim server `runServertest` |
|---|---|---|
| a marked chest 10 blocks east of the build | build 100 % exact, 1 trip | same, 0 flags |
| a marked DOUBLE chest 40 blocks east | 100 % exact, 1 trip (the chest is 48 blocks away) | same |
| a barrel nobody marked (`use-nearby-containers` on) | 100 % exact | same |
| two shulker boxes in the inventory | each put down, emptied, picked up again; 2 carried at the end, 0 in the world, 0 in the ledger | same |
| a marked chest + a nearby barrel + a shulker box (mixed) | 100 % exact | same |
| an ender chest that is already placed | used, never broken | same |
| a trapped chest the owner marked | used | same |
| a trapped chest nobody marked | NOT used, build says what is missing | same |
| the schematic's own chest | NOT raided (the build must not run) | same |
| inventory full of other things | build stops and says so; goes on after `/lipri resume` once room was made | same |
| room for one stack at a time | several trips, 100 % exact | same |
| a shulker box an earlier run left standing | picked up first, then the build | same |
| **the owner's farm, only tools, blocks in 2 marked chests + 1 shulker box** | **153 / 153 exact**, no shulker lost | **153 / 153 exact, 0 Grim flags** |
| `/lipri source add / remove / list / clear` typed for real | all pass, the schematic's own chest is refused (the check proves the look really lands on that chest) | - |

The two permanent acceptance builds were run as well: the owner's farm 153 / 153 exact, the NEW AUTO BREWER 61 / 62 exact plus the named FLUID_ESCAPE limit (waterlogged trapdoor placed dry), in both runs.

Findings while testing (every row was a failing run, all written down in LESSONS.md section 19): the far marked chest was invisible because a client block in an unloaded chunk reads as air (R78); a shulker box "picked up again" was counted as back at once (R76); an inventory with room for one stack at a time must not stop the build; a run that is closed from outside leaves marked containers in the test world, which a later scenario then saw (the harness now clears them at the start of every scenario).

## Stage8 buckets (2026-10-20)

Water/lava buckets participate in the same MaterialStock used by the screen, HUD and executor. Existing regenerating water or an owned2x2 pool may reduce carried water needs to one reusable bucket; lava is counted exactly and can be restocked. Refill certification retains the exact dry standing floor across planner copies and checks a dry round trip after each upper pour. Native source-only rays are re-solved from the actual eye after walking. Both real-game acceptance modes retain all19 supplied Bone buckets. Owned pool walls/plugs are recorded atomically and removed only after its water is plugged. See FLUIDS.md for controls, test evidence and outside-seal confirmation.
