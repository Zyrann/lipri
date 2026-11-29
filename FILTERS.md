# Lipri filters (Task C): leave blocks out, build another block instead

Two kinds of rule change what Lipri builds, and both are applied to the schematic BEFORE anything else looks at it, so the plan, the material
list, the debug render, the verification sweep and the final "everything is exact" check all see the same, filtered schematic:

- **IGNORE** a block type (or one single block): Lipri does not place it, does not break it, does not count it in the material list or in the
  progress, and does not draw it in the debug render. Whatever the real world has in that cell stays.
- **REPLACE** block A by block B: every A of the schematic is built as B. B keeps every property both blocks have (facing, half, axis, type, waterlogged...);
  what B has and A lacks keeps B's default; what A has and B lacks is dropped (the warning says which).

## Commands (client commands: type them in the game chat with a slash, `/lipri ...`; Tab completes the words and block ids)

| Command | What it does |
|---|---|
| `/lipri ignore add <block> [global]` | never build this block type (tab completes the block names) |
| `/lipri ignore here` | ignore the ONE schematic block you are looking at (its exact position in the placement) |
| `/lipri ignore remove <block>` | stop ignoring it (in this schematic's list and in the global list) |
| `/lipri ignore list` / `/lipri ignore clear [global]` | show / empty the ignore rules |
| `/lipri replace <from> <to>` | only SHOWS what the replacement would change and lists the warnings below; nothing is changed |
| `/lipri replace <from> <to> confirm [global]` | applies it: from now on every `<from>` is built as `<to>` |
| `/lipri replace remove <from>` / `list` / `clear [global]` | remove one rule, show them, empty them |

`/lipri plan`, `/lipri materials`, `/lipri export` and `/lipri start` print the active filters first, with how many blocks each rule touches, and the build log has
the same lines (`Filters active for "<schematic>"`).

## Where the rules are kept

- **For one schematic**: `Lipri\filters\<schematic name>.json` in the game folder (for the owner:
  `%APPDATA%\PrismLauncher\instances\1.21.1\minecraft\Lipri\filters\`). The name is the schematic's file name without the
  extension. The file is plain JSON and can be edited by hand; an empty rule set deletes the file.
- **For every schematic** ("global"): two settings of the Lipri module, `ignore-blocks` (a block list) and `replace-rules` (one `from -> to` per line,
  e.g. `minecraft:cobblestone -> minecraft:stone`). `/lipri ignore add <block> global` and `/lipri replace <from> <to> confirm global` write them; a rule written
  straight into the module setting is applied as it stands (no warnings).
- Both kinds are merged; where both replace the same block, the schematic's own rule wins. An ignored block is never replaced (ignoring wins), and
  replacements are not chained (`A -> B` and `B -> C` turn the schematic's A into a B and the schematic's B into a C).

## What can go wrong with a replacement, and the warnings (`filter/ReplaceSafety.java`)

`/lipri replace <from> <to>` lists, for the blocks the rule would change:

1. **Solid or not solid**: redstone power passes through a solid block and not through the others.
2. **Opaque or see-through**: light and line of sight change.
3. **A gravity block** (sand, gravel, concrete powder) on either side: it falls without support, the build order changes.
4. **A different collision shape**: what can be stood on or walked through.
5. **A redstone power source** on either side.
6. **A block an observer of the schematic watches** (the block in front of the observer): the observer fires when it changes, the farm would see something else.
7. **The properties that are dropped** because the new block has no matching one.

Nothing is refused; the rule only exists after `... confirm`, so the decision is the owner's.

## What the planner does with an ignored cell

Ignored blocks are simply not targets. The planner therefore never counts them as support, as a face to click on or as a floor: it sees only what the REAL world
has in that cell (a block that is really there can be used, as with any block the world already has). A block that must be attached to an ignored block
becomes a "needs manual" block with the reason, like every block that has nothing to attach to.

## The survival-illegal list (Stage 5): blocks survival cannot make are ignored by themselves

Some blocks in a schematic can never be built in survival: nobody can get them as an item, or they cannot be picked up at all, or the game creates
them itself. Building "everything" would stop at the first one ("missing: 1 x light"), so Lipri leaves them out **before anything is planned,
through the filter system above, with exactly the effect of `/lipri ignore add <block>`**: not placed, not broken, not in the material list, not in the
progress, not in the final check (so they are never "missing", "MANUAL" or "failed"), and the planner never uses their cells as support, floor or a
face to click (it sees only what the REAL world has in that cell; a block that is really there is not used either, and FULL clearing leaves the
cell alone).

- The setting is **"Ignore survival-illegal blocks"** (module setting `ignore-illegal-blocks`, filters group), **ON by default**.
- `/lipri ignore list`, `/lipri materials`, `/lipri plan`, `/lipri export`, `/lipri start` and the build log show them as one line, with the block names and counts:
  `ignored: illegal in survival (3): barrier x2, light x1 [built-in list; setting "ignore-illegal-blocks"]`. `/lipri ignore list` adds the reason of each one.
- It does not use up a rule of yours: a block you ignored yourself is counted as yours, not as illegal.
- The list is written from Minecraft 1.21.1 facts (code: `filter/IllegalBlocks.java`, test: `IllegalBlocksTest` also checks that every infested block
  of the game is on it and every entry exists). What survival CAN make by an action is **not** on it and has its own rule:
  fire and nether portals (lighting), farmland and dirt paths (a hoe / shovel: manual for now), water and lava (buckets: the fluids rules), cauldron
  levels (buckets), and the head of a REAL piston (a piston creates it; only a head with no matching extended piston behind it is illegal).

| Block | Why it is illegal in survival |
|---|---|
| `light` | creative-only: no survival item (only creative mode or a command gives it); its level comes from the creative item |
| `barrier` | creative-only: no survival item form |
| `structure_void` | creative-only: no survival item form |
| `structure_block`, `jigsaw` | operator blocks: no survival item form |
| `command_block`, `chain_command_block`, `repeating_command_block` | operator blocks: no survival item form |
| `bedrock` | unbreakable, and no survival item form |
| `end_portal_frame` | cannot be picked up (drops nothing, also with Silk Touch); the frame only exists in strongholds |
| `reinforced_deepslate` | unbreakable in survival and no item form: only ancient cities have it |
| `spawner` | cannot be picked up (drops only experience) |
| `trial_spawner`, `vault` | cannot be picked up; trial chambers have them |
| `budding_amethyst` | cannot be picked up (it breaks into nothing, even with Silk Touch); amethyst geodes have it |
| `petrified_oak_slab` | legacy block: no survival recipe, no drop (only a command gives it) |
| `infested_stone`, `infested_cobblestone`, `infested_stone_bricks`, `infested_mossy_stone_bricks`, `infested_cracked_stone_bricks`, `infested_chiseled_stone_bricks`, `infested_deepslate` | cannot be picked up: Silk Touch gives the plain block, not the infested one |
| `moving_piston` | technical block: it only exists while a piston moves something, no item |
| `piston_head` | created by a piston, not placed - illegal only as an ORPHAN (no extended piston behind it facing the same way); the head of a real piston is left to the piston |
| `end_portal` | needs a complete frame of end portal frames, which survival cannot make |
| `end_gateway` | technical block of the end islands: no item form, cannot be picked up |
| `bubble_column` | created by the game from soul sand or magma under water; no item |
| `frosted_ice` | temporary block only Frost Walker boots create while walking; it melts by itself |

## Tests

- Unit: `IllegalBlocksTest` (the list, the exceptions, the filter's line / counts / remembered cells, the piston head rule), `FilterRulesTest` (ids, the JSON file, merging, the `from -> to` text, the file name), `PropertyMapperTest` (stairs, logs, slabs, doors and trapdoors, a
  hopper that cannot face up), `FilterApplierTest` (ignore a type, ignore one cell, replace, ignoring wins, the box, the counts), `ReplaceSafetyTest` (every
  warning).
- In the game (`gradlew runSelftest -Ponly=farm+filters`): the owner's farm is loaded into Litematica as it is; the test types `/lipri replace minecraft:cobblestone
  minecraft:stone confirm` and `/lipri ignore add minecraft:bamboo`, builds, and checks against a map worked out by hand in the test (not by the mod's own filter
  code): the plan holds exactly the filtered farm (no cobblestone, no bamboo), the world matches it 100 %, the two bamboo cells are still air, there is no
  cobblestone anywhere in the build, the file `Lipri\filters\<schematic>.json` has both rules and the build log lists them.
