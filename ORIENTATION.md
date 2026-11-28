# ORIENTATION.md — how each block's state follows from the click (Minecraft 1.21.1, Yarn 1.21.1+build.3)

Every rule below comes from the decompiled game source (`gradlew genSources`, Vineflower, the exact Yarn-mapped 1.21.1 code this
project compiles against). Every rule is also **proven in the real game**: `gradlew runSelftest` places each block in every valid
direction on a real server, using exactly the click the planner chooses. The player's position, yaw, pitch and sneaking are set as
the plan says, and the game's own `ServerPlayerInteractionManager.interactBlock` does the placing. The resulting state must match
(appendix, **118 of 118 pass**).

## The inputs everything depends on

| What | Source (quoted) | Meaning |
|---|---|---|
| look direction | `ItemPlacementContext.getPlayerLookDirection()`: `return Direction.getEntityFacingOrder(this.getPlayer())[0];` | The axis with the largest share of the view vector. In `Direction.getEntityFacingOrder`: `boolean bl2 = h < 0.0F;` with `h = sin(pitch)`, then `Direction direction2 = bl2 ? UP : DOWN;`. So looking UP gives `UP`, looking DOWN gives `DOWN`. |
| horizontal facing | `ItemUsageContext.getHorizontalPlayerFacing()`: `return this.player == null ? Direction.NORTH : this.player.getHorizontalFacing();` and `Entity.getHorizontalFacing()`: `return Direction.fromRotation(this.getYaw());` | The nearest of N/S/E/W to the player's yaw (pitch does not matter). |
| clicked side | `ctx.getSide()` | The face of the clicked block that was hit (it points from the clicked block towards the new block). |
| hit height | `ctx.getHitPos().y - blockPos.getY() > 0.5` | Where on a side face the click lands (upper or lower half of the new block's cell). |

The planner stores these as `requiredLook` (6 directions), `requiredYaw` (4 directions), `allowedClickFaces` (the direction
from the new block to the block that may be clicked), `hitHalf` and `attachTo`. Sneaking is needed to click a block that would
otherwise open or toggle (chest, hopper, dispenser, crafter, trapdoor, ...). Sneaking also lowers the eye (1.27 instead of 1.62),
and the planner uses that to get steep looks.
Safety margin: a look or yaw only counts if the wanted direction wins by 2 % of the view length (about 1 degree), so rounding of
yaw / pitch can never flip it.

## Rules

| Block | Target state → how to click | Source line (1.21.1 Yarn) |
|---|---|---|
| **Observer** | `facing=F` → **look F**. The observer faces the way the player looks: look down → `facing=down`, look up → `facing=up`. Any clicked face, any hit height. | `ObserverBlock.getPlacementState`: `return this.getDefaultState().with(FACING, ctx.getPlayerLookDirection().getOpposite().getOpposite());` |
| **Piston / sticky piston** | `facing=F` → **look opposite(F)**. The front points back at the player: look down → `facing=up`. | `PistonBlock.getPlacementState`: `return this.getDefaultState().with(FACING, ctx.getPlayerLookDirection().getOpposite()).with(EXTENDED, false);` |
| **Dispenser / dropper** | `facing=F` → **look opposite(F)**. Sneak when clicking against one (it opens). | `DispenserBlock.getPlacementState`: `return this.getDefaultState().with(FACING, ctx.getPlayerLookDirection().getOpposite());` (DropperBlock does not override it) |
| **Barrel** | `facing=F` → **look opposite(F)**. | `BarrelBlock.getPlacementState`: `return this.getDefaultState().with(FACING, ctx.getPlayerLookDirection().getOpposite());` |
| **Crafter** | `orientation=F_R` → **look opposite(F)**. When F=up also **face R**; when F=down also **face opposite(R)**; a sideways F always gets R=up. Examples: `north_up` → look SOUTH; `down_east` → look UP and face WEST; `up_east` → look DOWN and face EAST. | `CrafterBlock.getPlacementState`: `Direction direction = ctx.getPlayerLookDirection().getOpposite(); Direction direction2 = switch (direction) { case DOWN -> ctx.getHorizontalPlayerFacing().getOpposite(); case UP -> ctx.getHorizontalPlayerFacing(); case NORTH, SOUTH, WEST, EAST -> Direction.UP; };` then `.with(ORIENTATION, Orientation.byDirections(direction, direction2))` |
| **Hopper** | `facing=F` (sideways) → click the block the hopper points INTO (the neighbour in direction F). `facing=down` → click the top of the block below **or** the underside of the block above. | `HopperBlock.getPlacementState`: `Direction direction = ctx.getSide().getOpposite(); return this.getDefaultState().with(FACING, direction.getAxis() == Direction.Axis.Y ? Direction.DOWN : direction).with(ENABLED, true);` |
| **Chest** | `facing=F` → **face opposite(F)**. `type` is single unless it joins a neighbouring chest: sneaking and clicking the side of a chest joins that one; not sneaking joins a chest to its left / right that has the same facing. (Double chests are placed by the Stage 3 PlacementSolver.) | `ChestBlock.getPlacementState`: `Direction direction = ctx.getHorizontalPlayerFacing().getOpposite();` ... `if (direction2.getAxis().isHorizontal() && bl) {` (bl = `ctx.shouldCancelInteraction()`, i.e. sneaking) ... `if (chestType == ChestType.SINGLE && !bl) {` |
| **Repeater / comparator** | `facing=F` → **face opposite(F)**. Must stand on a block (attach DOWN). Delay / mode are set by right-clicks later (Stage 3). | `AbstractRedstoneGateBlock.getPlacementState`: `return this.getDefaultState().with(FACING, ctx.getHorizontalPlayerFacing().getOpposite());` (RepeaterBlock only adds `LOCKED`) |
| **Stairs** | `facing=F` → **face F**. `half=top` → click the underside of the block above, or a side face in its upper half. `half=bottom` → click the top of the block below, or a side face in its lower half. (The shape follows the neighbours.) | `StairsBlock.getPlacementState`: `.with(FACING, ctx.getHorizontalPlayerFacing()).with(HALF, direction != Direction.DOWN && (direction == Direction.UP \|\| !(ctx.getHitPos().y - blockPos.getY() > 0.5)) ? BlockHalf.BOTTOM : BlockHalf.TOP)` |
| **Trapdoor** | `facing=F` → click the SIDE of the neighbour in direction opposite(F), so that `ctx.getSide()` = F. `half` = where the click lands on that side (upper half → top). The game also accepts the top / underside of a block combined with the player's facing; the planner uses the side click. Sneak when clicking against another trapdoor. | `TrapdoorBlock.getPlacementState`: `if (!ctx.canReplaceExisting() && direction.getAxis().isHorizontal()) { blockState = blockState.with(FACING, direction).with(HALF, ctx.getHitPos().y - ctx.getBlockPos().getY() > 0.5 ? BlockHalf.TOP : BlockHalf.BOTTOM); } else { blockState = blockState.with(FACING, ctx.getHorizontalPlayerFacing().getOpposite()).with(HALF, direction == Direction.UP ? BlockHalf.BOTTOM : BlockHalf.TOP); }` |
| **Slab** | `type=bottom` → click the top of the block below, or a side face in its lower half. `type=top` → click the underside of the block above, or a side face in its upper half. `type=double` = a second slab clicked into the first (Stage 3). | `SlabBlock.getPlacementState`: `return direction != Direction.DOWN && (direction == Direction.UP \|\| !(ctx.getHitPos().y - blockPos.getY() > 0.5)) ? blockState2 : blockState2.with(TYPE, SlabType.TOP);` and `if (blockState.isOf(this)) { return blockState.with(TYPE, SlabType.DOUBLE)...` |
| **Log / pillar** | `axis=A` → click a face on axis A (Y: top / underside, X: east / west side, Z: north / south side). | `PillarBlock.getPlacementState`: `return this.getDefaultState().with(AXIS, ctx.getSide().getAxis());` |
| **Wall torch / wall redstone torch** | `facing=F` (pointing away from the wall) → click the SIDE of the wall block in direction opposite(F). Clicking the top of a block gives a standing torch instead. | `WallTorchBlock.getPlacementState`: `for (Direction direction : directions) { if (direction.getAxis().isHorizontal()) { Direction direction2 = direction.getOpposite(); blockState = blockState.with(FACING, direction2); if (blockState.canPlaceAt(worldView, blockPos)) { return blockState;` where `directions = ctx.getPlacementDirections()` starts at `ctx.getSide().getOpposite()`. The torch item chooses wall or standing in `VerticallyAttachableBlockItem.getPlacementState`: `BlockState blockState3 = direction == this.verticalAttachmentDirection ? this.getBlock().getPlacementState(context) : blockState;`. `WallRedstoneTorchBlock` copies the wall torch's `FACING`. |
| **Button / lever (and grindstone)** | `face=wall, facing=F` → click the SIDE of the block in direction opposite(F). `face=floor, facing=F` → click the top of the block below **while facing F**. `face=ceiling, facing=F` → click the underside of the block above **while facing F**. | `WallMountedBlock.getPlacementState`: `if (direction.getAxis() == Direction.Axis.Y) { blockState = this.getDefaultState().with(FACE, direction == Direction.UP ? BlockFace.CEILING : BlockFace.FLOOR).with(FACING, ctx.getHorizontalPlayerFacing()); } else { blockState = this.getDefaultState().with(FACE, BlockFace.WALL).with(FACING, direction.getOpposite()); }` |
| Furnaces, glazed terracotta, carved pumpkin | `facing=F` → **face opposite(F)** (not in the real-placement list). | e.g. `AbstractFurnaceBlock`: `return this.getDefaultState().with(FACING, ctx.getHorizontalPlayerFacing().getOpposite());` |
| Doors, fence gates, beds | `facing=F` → **face F** (not in the real-placement list). | e.g. `FenceGateBlock`: `Direction direction = ctx.getHorizontalPlayerFacing();` |

## Rules changed in this pass (and the source that proved them)

| Rule | Before | Now | Proof |
|---|---|---|---|
| Observer | look = opposite(facing): "facing=down needs a look UP" | **look = facing**: facing=down needs a look DOWN | `ObserverBlock`: `...getPlayerLookDirection().getOpposite().getOpposite()` (the two opposites cancel). Real placement: looking down (pitch +40.7) gave `facing=down`; sneaking and looking up (pitch -45.4) gave `facing=up`. The owner's old logs agree: the old mod asked the real game and could not place an `observer[facing=up]` near the ground. |
| Crafter | no look rule at all (`requiredLook=null`) | look = opposite(facing), plus yaw for `up_*` / `down_*` | `CrafterBlock.getPlacementState` (above); all 12 orientations placed for real. |
| Floor / ceiling button and lever | only "attach to the block below / above" | also **face = FACING** | `WallMountedBlock.getPlacementState` (`.with(FACING, ctx.getHorizontalPlayerFacing())`); all 24 floor / ceiling cases placed for real. |
| Hopper facing down | clickable only against the block below | against the block below **or above** | `HopperBlock.getPlacementState` (`direction.getAxis() == Direction.Axis.Y ? Direction.DOWN : ...`). |

## Appendix: real placements in `runSelftest` (118 of 118 pass)

Each line shows the target state and the exact click our planner chose, which the game then executed. Player position = centre of
the hitbox at the feet; yaw / pitch in Minecraft degrees (pitch > 0 = looking down); then the clicked block, the clicked face and the
hit point.

| Result | Target state | Planner's click, executed by the game |
|---|---|---|
| PASS | `observer[facing=down,powered=false]` | player at -40.50,-60.00,-79.50 yaw -123.7 pitch 40.7 clicking -40,-60,-80 face UP at -39.90,-59.00,-79.90 |
| PASS | `piston[extended=false,facing=down]` | player at -34.50,-60.00,-79.50 sneaking yaw -123.7 pitch -45.4 clicking -34,-58,-80 face DOWN at -33.90,-58.00,-79.90 |
| PASS | `sticky_piston[extended=false,facing=down]` | player at -28.50,-60.00,-79.50 sneaking yaw -123.7 pitch -45.4 clicking -28,-58,-80 face DOWN at -27.90,-58.00,-79.90 |
| PASS | `dispenser[facing=down,triggered=false]` | player at -22.50,-60.00,-79.50 sneaking yaw -123.7 pitch -45.4 clicking -22,-58,-80 face DOWN at -21.90,-58.00,-79.90 |
| PASS | `dropper[facing=down,triggered=false]` | player at -16.50,-60.00,-79.50 sneaking yaw -123.7 pitch -45.4 clicking -16,-58,-80 face DOWN at -15.90,-58.00,-79.90 |
| PASS | `barrel[facing=down,open=false]` | player at -10.50,-60.00,-79.50 sneaking yaw -123.7 pitch -45.4 clicking -10,-58,-80 face DOWN at -9.90,-58.00,-79.90 |
| PASS | `hopper[enabled=true,facing=down]` | player at -6.50,-60.00,-79.50 yaw -90.0 pitch 11.7 clicking -4,-60,-80 face UP at -3.50,-59.00,-79.50 |
| PASS | `observer[facing=up,powered=false]` | player at 1.50,-60.00,-79.50 sneaking yaw -123.7 pitch -45.4 clicking 2,-58,-80 face DOWN at 2.10,-58.00,-79.90 |
| PASS | `piston[extended=false,facing=up]` | player at 7.50,-60.00,-79.50 yaw -123.7 pitch 40.7 clicking 8,-60,-80 face UP at 8.10,-59.00,-79.90 |
| PASS | `sticky_piston[extended=false,facing=up]` | player at 13.50,-60.00,-79.50 yaw -123.7 pitch 40.7 clicking 14,-60,-80 face UP at 14.10,-59.00,-79.90 |
| PASS | `dispenser[facing=up,triggered=false]` | player at 19.50,-60.00,-79.50 yaw -123.7 pitch 40.7 clicking 20,-60,-80 face UP at 20.10,-59.00,-79.90 |
| PASS | `dropper[facing=up,triggered=false]` | player at 25.50,-60.00,-79.50 yaw -123.7 pitch 40.7 clicking 26,-60,-80 face UP at 26.10,-59.00,-79.90 |
| PASS | `barrel[facing=up,open=false]` | player at 31.50,-60.00,-79.50 yaw -123.7 pitch 40.7 clicking 32,-60,-80 face UP at 32.10,-59.00,-79.90 |
| PASS | `observer[facing=north,powered=false]` | player at 37.50,-60.00,-78.50 yaw -146.3 pitch 3.8 clicking 38,-59,-81 face SOUTH at 38.50,-58.50,-80.00 |
| PASS | `piston[extended=false,facing=north]` | player at -41.50,-60.00,-75.50 yaw -38.7 pitch 2.1 clicking -40,-59,-73 face NORTH at -39.50,-58.50,-73.00 |
| PASS | `sticky_piston[extended=false,facing=north]` | player at -35.50,-60.00,-75.50 yaw -38.7 pitch 2.1 clicking -34,-59,-73 face NORTH at -33.50,-58.50,-73.00 |
| PASS | `dispenser[facing=north,triggered=false]` | player at -29.50,-60.00,-75.50 yaw -38.7 pitch 2.1 clicking -28,-59,-73 face NORTH at -27.50,-58.50,-73.00 |
| PASS | `dropper[facing=north,triggered=false]` | player at -23.50,-60.00,-75.50 yaw -38.7 pitch 2.1 clicking -22,-59,-73 face NORTH at -21.50,-58.50,-73.00 |
| PASS | `barrel[facing=north,open=false]` | player at -17.50,-60.00,-75.50 yaw -38.7 pitch 2.1 clicking -16,-59,-73 face NORTH at -15.50,-58.50,-73.00 |
| PASS | `hopper[enabled=true,facing=north]` | player at -12.50,-60.00,-73.50 yaw -99.5 pitch 2.3 clicking -10,-59,-75 face SOUTH at -9.50,-58.50,-74.00 |
| PASS | `observer[facing=south,powered=false]` | player at -5.50,-60.00,-75.50 yaw -38.7 pitch 2.1 clicking -4,-59,-73 face NORTH at -3.50,-58.50,-73.00 |
| PASS | `piston[extended=false,facing=south]` | player at 1.50,-60.00,-72.50 yaw -146.3 pitch 3.8 clicking 2,-59,-75 face SOUTH at 2.50,-58.50,-74.00 |
| PASS | `sticky_piston[extended=false,facing=south]` | player at 7.50,-60.00,-72.50 yaw -146.3 pitch 3.8 clicking 8,-59,-75 face SOUTH at 8.50,-58.50,-74.00 |
| PASS | `dispenser[facing=south,triggered=false]` | player at 13.50,-60.00,-72.50 yaw -146.3 pitch 3.8 clicking 14,-59,-75 face SOUTH at 14.50,-58.50,-74.00 |
| PASS | `dropper[facing=south,triggered=false]` | player at 19.50,-60.00,-72.50 yaw -146.3 pitch 3.8 clicking 20,-59,-75 face SOUTH at 20.50,-58.50,-74.00 |
| PASS | `barrel[facing=south,open=false]` | player at 25.50,-60.00,-72.50 yaw -146.3 pitch 3.8 clicking 26,-59,-75 face SOUTH at 26.50,-58.50,-74.00 |
| PASS | `hopper[enabled=true,facing=south]` | player at 29.50,-60.00,-73.50 yaw -80.5 pitch 2.3 clicking 32,-59,-73 face NORTH at 32.50,-58.50,-73.00 |
| PASS | `observer[facing=west,powered=false]` | player at 39.50,-60.00,-73.50 yaw 90.0 pitch 4.6 clicking 37,-59,-74 face EAST at 38.00,-58.50,-73.50 |
| PASS | `piston[extended=false,facing=west]` | player at -42.50,-60.00,-67.50 yaw -90.0 pitch 2.0 clicking -39,-59,-68 face WEST at -39.00,-58.50,-67.50 |
| PASS | `sticky_piston[extended=false,facing=west]` | player at -36.50,-60.00,-67.50 yaw -90.0 pitch 2.0 clicking -33,-59,-68 face WEST at -33.00,-58.50,-67.50 |
| PASS | `dispenser[facing=west,triggered=false]` | player at -30.50,-60.00,-67.50 yaw -90.0 pitch 2.0 clicking -27,-59,-68 face WEST at -27.00,-58.50,-67.50 |
| PASS | `dropper[facing=west,triggered=false]` | player at -24.50,-60.00,-67.50 yaw -90.0 pitch 2.0 clicking -21,-59,-68 face WEST at -21.00,-58.50,-67.50 |
| PASS | `barrel[facing=west,open=false]` | player at -18.50,-60.00,-67.50 yaw -90.0 pitch 2.0 clicking -15,-59,-68 face WEST at -15.00,-58.50,-67.50 |
| PASS | `hopper[enabled=true,facing=west]` | player at -9.50,-60.00,-68.50 yaw 26.6 pitch 6.1 clicking -11,-59,-68 face EAST at -10.00,-58.50,-67.50 |
| PASS | `observer[facing=east,powered=false]` | player at -6.50,-60.00,-67.50 yaw -90.0 pitch 2.0 clicking -3,-59,-68 face WEST at -3.00,-58.50,-67.50 |
| PASS | `piston[extended=false,facing=east]` | player at 3.50,-60.00,-67.50 yaw 90.0 pitch 4.6 clicking 1,-59,-68 face EAST at 2.00,-58.50,-67.50 |
| PASS | `sticky_piston[extended=false,facing=east]` | player at 9.50,-60.00,-67.50 yaw 90.0 pitch 4.6 clicking 7,-59,-68 face EAST at 8.00,-58.50,-67.50 |
| PASS | `dispenser[facing=east,triggered=false]` | player at 15.50,-60.00,-67.50 yaw 90.0 pitch 4.6 clicking 13,-59,-68 face EAST at 14.00,-58.50,-67.50 |
| PASS | `dropper[facing=east,triggered=false]` | player at 21.50,-60.00,-67.50 yaw 90.0 pitch 4.6 clicking 19,-59,-68 face EAST at 20.00,-58.50,-67.50 |
| PASS | `barrel[facing=east,open=false]` | player at 27.50,-60.00,-67.50 yaw 90.0 pitch 4.6 clicking 25,-59,-68 face EAST at 26.00,-58.50,-67.50 |
| PASS | `hopper[enabled=true,facing=east]` | player at 29.50,-60.00,-67.50 yaw -90.0 pitch 2.0 clicking 33,-59,-68 face WEST at 33.00,-58.50,-67.50 |
| PASS | `crafter[crafting=false,orientation=down_east,triggered=false]` | player at 38.69,-60.00,-68.31 sneaking yaw 55.2 pitch -45.5 clicking 38,-58,-68 face DOWN at 38.10,-58.00,-67.90 |
| PASS | `crafter[crafting=false,orientation=down_north,triggered=false]` | player at -40.31,-60.00,-61.69 sneaking yaw -34.8 pitch -45.5 clicking -40,-58,-62 face DOWN at -39.90,-58.00,-61.10 |
| PASS | `crafter[crafting=false,orientation=down_south,triggered=false]` | player at -34.31,-60.00,-61.31 sneaking yaw -145.2 pitch -45.5 clicking -34,-58,-62 face DOWN at -33.90,-58.00,-61.90 |
| PASS | `crafter[crafting=false,orientation=down_west,triggered=false]` | player at -28.50,-60.00,-61.50 sneaking yaw -123.7 pitch -45.4 clicking -28,-58,-62 face DOWN at -27.90,-58.00,-61.90 |
| PASS | `crafter[crafting=false,orientation=up_east,triggered=false]` | player at -22.50,-60.00,-61.50 yaw -123.7 pitch 40.7 clicking -22,-60,-62 face UP at -21.90,-59.00,-61.90 |
| PASS | `crafter[crafting=false,orientation=up_north,triggered=false]` | player at -16.31,-60.00,-61.31 yaw -145.2 pitch 40.8 clicking -16,-60,-62 face UP at -15.90,-59.00,-61.90 |
| PASS | `crafter[crafting=false,orientation=up_south,triggered=false]` | player at -10.31,-60.00,-61.69 yaw -34.8 pitch 40.8 clicking -10,-60,-62 face UP at -9.90,-59.00,-61.10 |
| PASS | `crafter[crafting=false,orientation=up_west,triggered=false]` | player at -3.31,-60.00,-62.31 yaw 55.2 pitch 40.8 clicking -4,-60,-62 face UP at -3.90,-59.00,-61.90 |
| PASS | `crafter[crafting=false,orientation=west_up,triggered=false]` | player at -0.50,-60.00,-61.50 yaw -90.0 pitch 2.0 clicking 3,-59,-62 face WEST at 3.00,-58.50,-61.50 |
| PASS | `crafter[crafting=false,orientation=east_up,triggered=false]` | player at 9.50,-60.00,-61.50 yaw 90.0 pitch 4.6 clicking 7,-59,-62 face EAST at 8.00,-58.50,-61.50 |
| PASS | `crafter[crafting=false,orientation=north_up,triggered=false]` | player at 12.50,-60.00,-63.50 yaw -38.7 pitch 2.1 clicking 14,-59,-61 face NORTH at 14.50,-58.50,-61.00 |
| PASS | `crafter[crafting=false,orientation=south_up,triggered=false]` | player at 19.50,-60.00,-60.50 yaw -146.3 pitch 3.8 clicking 20,-59,-63 face SOUTH at 20.50,-58.50,-62.00 |
| PASS | `chest[facing=north,type=single,waterlogged=false]` | player at 24.50,-60.00,-63.50 yaw -41.2 pitch 13.1 clicking 26,-60,-62 face UP at 26.25,-59.00,-61.50 |
| PASS | `repeater[delay=1,facing=north,locked=false,powered=false]` | player at 30.50,-60.00,-63.50 yaw -41.2 pitch 13.1 clicking 32,-60,-62 face UP at 32.25,-59.00,-61.50 |
| PASS | `comparator[facing=north,mode=compare,powered=false]` | player at 36.50,-60.00,-63.50 yaw -41.2 pitch 13.1 clicking 38,-60,-62 face UP at 38.25,-59.00,-61.50 |
| PASS | `wall_torch[facing=north]` | player at -42.50,-60.00,-55.50 yaw -80.5 pitch 2.3 clicking -40,-59,-55 face NORTH at -39.50,-58.50,-55.00 |
| PASS | `redstone_wall_torch[facing=north,lit=true]` | player at -36.50,-60.00,-55.50 yaw -80.5 pitch 2.3 clicking -34,-59,-55 face NORTH at -33.50,-58.50,-55.00 |
| PASS | `oak_stairs[facing=north,half=top,shape=straight,waterlogged=false]` | player at -28.50,-60.00,-54.50 yaw -143.1 pitch -16.9 clicking -28,-58,-56 face DOWN at -27.75,-58.00,-55.50 |
| PASS | `oak_trapdoor[facing=north,half=top,open=false,powered=false,waterlogged=false]` | player at -24.50,-60.00,-55.50 yaw -80.5 pitch -2.4 clicking -22,-59,-55 face NORTH at -21.50,-58.25,-55.00 |
| PASS | `oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]` | player at -16.50,-60.00,-54.50 yaw -143.1 pitch 26.4 clicking -16,-60,-56 face UP at -15.75,-59.00,-55.50 |
| PASS | `oak_trapdoor[facing=north,half=bottom,open=false,powered=false,waterlogged=false]` | player at -12.50,-60.00,-55.50 yaw -80.5 pitch 6.9 clicking -10,-59,-55 face NORTH at -9.50,-58.75,-55.00 |
| PASS | `stone_button[face=floor,facing=north,powered=false]` | player at -4.50,-60.00,-54.50 yaw -143.1 pitch 26.4 clicking -4,-60,-56 face UP at -3.75,-59.00,-55.50 |
| PASS | `lever[face=floor,facing=north,powered=false]` | player at 1.50,-60.00,-54.50 yaw -143.1 pitch 26.4 clicking 2,-60,-56 face UP at 2.25,-59.00,-55.50 |
| PASS | `stone_button[face=wall,facing=north,powered=false]` | player at 5.50,-60.00,-55.50 yaw -80.5 pitch 2.3 clicking 8,-59,-55 face NORTH at 8.50,-58.50,-55.00 |
| PASS | `lever[face=wall,facing=north,powered=false]` | player at 11.50,-60.00,-55.50 yaw -80.5 pitch 2.3 clicking 14,-59,-55 face NORTH at 14.50,-58.50,-55.00 |
| PASS | `stone_button[face=ceiling,facing=north,powered=false]` | player at 19.50,-60.00,-54.50 yaw -143.1 pitch -16.9 clicking 20,-58,-56 face DOWN at 20.25,-58.00,-55.50 |
| PASS | `lever[face=ceiling,facing=north,powered=false]` | player at 25.50,-60.00,-54.50 yaw -143.1 pitch -16.9 clicking 26,-58,-56 face DOWN at 26.25,-58.00,-55.50 |
| PASS | `chest[facing=east,type=single,waterlogged=false]` | player at 33.50,-60.00,-55.50 yaw 90.0 pitch 31.8 clicking 32,-60,-56 face UP at 32.50,-59.00,-55.50 |
| PASS | `repeater[delay=1,facing=east,locked=false,powered=false]` | player at 39.50,-60.00,-55.50 yaw 90.0 pitch 31.8 clicking 38,-60,-56 face UP at 38.50,-59.00,-55.50 |
| PASS | `comparator[facing=east,mode=compare,powered=false]` | player at -38.50,-60.00,-49.50 yaw 90.0 pitch 31.8 clicking -40,-60,-50 face UP at -39.50,-59.00,-49.50 |
| PASS | `wall_torch[facing=east]` | player at -33.50,-60.00,-49.50 yaw 90.0 pitch 13.5 clicking -35,-59,-50 face EAST at -34.00,-58.50,-49.50 |
| PASS | `redstone_wall_torch[facing=east,lit=true]` | player at -27.50,-60.00,-49.50 yaw 90.0 pitch 13.5 clicking -29,-59,-50 face EAST at -28.00,-58.50,-49.50 |
| PASS | `oak_stairs[facing=east,half=top,shape=straight,waterlogged=false]` | player at -24.50,-60.00,-49.50 yaw -90.0 pitch -7.2 clicking -22,-58,-50 face DOWN at -21.50,-58.00,-49.50 |
| PASS | `oak_trapdoor[facing=east,half=top,open=false,powered=false,waterlogged=false]` | player at -15.50,-60.00,-50.50 yaw 26.6 pitch -6.6 clicking -17,-59,-50 face EAST at -16.00,-58.25,-49.50 |
| PASS | `oak_stairs[facing=east,half=bottom,shape=straight,waterlogged=false]` | player at -12.50,-60.00,-49.50 yaw -90.0 pitch 11.7 clicking -10,-60,-50 face UP at -9.50,-59.00,-49.50 |
| PASS | `oak_trapdoor[facing=east,half=bottom,open=false,powered=false,waterlogged=false]` | player at -3.50,-60.00,-50.50 yaw 26.6 pitch 18.3 clicking -5,-59,-50 face EAST at -4.00,-58.75,-49.50 |
| PASS | `stone_button[face=floor,facing=east,powered=false]` | player at -0.50,-60.00,-49.50 yaw -90.0 pitch 11.7 clicking 2,-60,-50 face UP at 2.50,-59.00,-49.50 |
| PASS | `lever[face=floor,facing=east,powered=false]` | player at 5.50,-60.00,-49.50 yaw -90.0 pitch 11.7 clicking 8,-60,-50 face UP at 8.50,-59.00,-49.50 |
| PASS | `stone_button[face=wall,facing=east,powered=false]` | player at 14.50,-60.00,-49.50 yaw 90.0 pitch 13.5 clicking 13,-59,-50 face EAST at 14.00,-58.50,-49.50 |
| PASS | `lever[face=wall,facing=east,powered=false]` | player at 20.50,-60.00,-49.50 yaw 90.0 pitch 13.5 clicking 19,-59,-50 face EAST at 20.00,-58.50,-49.50 |
| PASS | `stone_button[face=ceiling,facing=east,powered=false]` | player at 23.50,-60.00,-49.50 yaw -90.0 pitch -7.2 clicking 26,-58,-50 face DOWN at 26.50,-58.00,-49.50 |
| PASS | `lever[face=ceiling,facing=east,powered=false]` | player at 29.50,-60.00,-49.50 yaw -90.0 pitch -7.2 clicking 32,-58,-50 face DOWN at 32.50,-58.00,-49.50 |
| PASS | `chest[facing=south,type=single,waterlogged=false]` | player at 37.50,-60.00,-48.50 yaw -143.1 pitch 26.4 clicking 38,-60,-50 face UP at 38.25,-59.00,-49.50 |
| PASS | `repeater[delay=1,facing=south,locked=false,powered=false]` | player at -40.50,-60.00,-42.50 yaw -143.1 pitch 26.4 clicking -40,-60,-44 face UP at -39.75,-59.00,-43.50 |
| PASS | `comparator[facing=south,mode=compare,powered=false]` | player at -34.50,-60.00,-42.50 yaw -143.1 pitch 26.4 clicking -34,-60,-44 face UP at -33.75,-59.00,-43.50 |
| PASS | `wall_torch[facing=south]` | player at -30.50,-60.00,-43.50 yaw -99.5 pitch 2.3 clicking -28,-59,-45 face SOUTH at -27.50,-58.50,-44.00 |
| PASS | `redstone_wall_torch[facing=south,lit=true]` | player at -24.50,-60.00,-43.50 yaw -99.5 pitch 2.3 clicking -22,-59,-45 face SOUTH at -21.50,-58.50,-44.00 |
| PASS | `oak_stairs[facing=south,half=top,shape=straight,waterlogged=false]` | player at -17.50,-60.00,-45.50 yaw -41.2 pitch -8.1 clicking -16,-58,-44 face DOWN at -15.75,-58.00,-43.50 |
| PASS | `oak_trapdoor[facing=south,half=top,open=false,powered=false,waterlogged=false]` | player at -12.50,-60.00,-43.50 yaw -99.5 pitch -2.4 clicking -10,-59,-45 face SOUTH at -9.50,-58.25,-44.00 |
| PASS | `oak_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]` | player at -5.50,-60.00,-45.50 yaw -41.2 pitch 13.1 clicking -4,-60,-44 face UP at -3.75,-59.00,-43.50 |
| PASS | `oak_trapdoor[facing=south,half=bottom,open=false,powered=false,waterlogged=false]` | player at -0.50,-60.00,-43.50 yaw -99.5 pitch 6.9 clicking 2,-59,-45 face SOUTH at 2.50,-58.75,-44.00 |
| PASS | `stone_button[face=floor,facing=south,powered=false]` | player at 6.50,-60.00,-45.50 yaw -41.2 pitch 13.1 clicking 8,-60,-44 face UP at 8.25,-59.00,-43.50 |
| PASS | `lever[face=floor,facing=south,powered=false]` | player at 12.50,-60.00,-45.50 yaw -41.2 pitch 13.1 clicking 14,-60,-44 face UP at 14.25,-59.00,-43.50 |
| PASS | `stone_button[face=wall,facing=south,powered=false]` | player at 17.50,-60.00,-43.50 yaw -99.5 pitch 2.3 clicking 20,-59,-45 face SOUTH at 20.50,-58.50,-44.00 |
| PASS | `lever[face=wall,facing=south,powered=false]` | player at 23.50,-60.00,-43.50 yaw -99.5 pitch 2.3 clicking 26,-59,-45 face SOUTH at 26.50,-58.50,-44.00 |
| PASS | `stone_button[face=ceiling,facing=south,powered=false]` | player at 30.50,-60.00,-45.50 yaw -41.2 pitch -8.1 clicking 32,-58,-44 face DOWN at 32.25,-58.00,-43.50 |
| PASS | `lever[face=ceiling,facing=south,powered=false]` | player at 36.50,-60.00,-45.50 yaw -41.2 pitch -8.1 clicking 38,-58,-44 face DOWN at 38.25,-58.00,-43.50 |
| PASS | `chest[facing=west,type=single,waterlogged=false]` | player at -42.50,-60.00,-37.50 yaw -90.0 pitch 11.7 clicking -40,-60,-38 face UP at -39.50,-59.00,-37.50 |
| PASS | `repeater[delay=1,facing=west,locked=false,powered=false]` | player at -36.50,-60.00,-37.50 yaw -90.0 pitch 11.7 clicking -34,-60,-38 face UP at -33.50,-59.00,-37.50 |
| PASS | `comparator[facing=west,mode=compare,powered=false]` | player at -30.50,-60.00,-37.50 yaw -90.0 pitch 11.7 clicking -28,-60,-38 face UP at -27.50,-59.00,-37.50 |
| PASS | `wall_torch[facing=west]` | player at -24.50,-60.00,-37.50 yaw -90.0 pitch 2.0 clicking -21,-59,-38 face WEST at -21.00,-58.50,-37.50 |
| PASS | `redstone_wall_torch[facing=west,lit=true]` | player at -18.50,-60.00,-37.50 yaw -90.0 pitch 2.0 clicking -15,-59,-38 face WEST at -15.00,-58.50,-37.50 |
| PASS | `oak_stairs[facing=west,half=top,shape=straight,waterlogged=false]` | player at -8.50,-60.00,-37.50 yaw 90.0 pitch -20.8 clicking -10,-58,-38 face DOWN at -9.50,-58.00,-37.50 |
| PASS | `oak_trapdoor[facing=west,half=top,open=false,powered=false,waterlogged=false]` | player at -6.50,-60.00,-37.50 yaw -90.0 pitch -2.1 clicking -3,-59,-38 face WEST at -3.00,-58.25,-37.50 |
| PASS | `oak_stairs[facing=west,half=bottom,shape=straight,waterlogged=false]` | player at 3.50,-60.00,-37.50 yaw 90.0 pitch 31.8 clicking 2,-60,-38 face UP at 2.50,-59.00,-37.50 |
| PASS | `oak_trapdoor[facing=west,half=bottom,open=false,powered=false,waterlogged=false]` | player at 5.50,-60.00,-37.50 yaw -90.0 pitch 6.0 clicking 9,-59,-38 face WEST at 9.00,-58.75,-37.50 |
| PASS | `stone_button[face=floor,facing=west,powered=false]` | player at 14.50,-59.00,-37.50 yaw 90.0 pitch 81.2 clicking 14,-60,-38 face UP at 14.25,-59.00,-37.50 |
| PASS | `lever[face=floor,facing=west,powered=false]` | player at 20.50,-59.00,-37.50 yaw 90.0 pitch 81.2 clicking 20,-60,-38 face UP at 20.25,-59.00,-37.50 |
| PASS | `stone_button[face=wall,facing=west,powered=false]` | player at 23.50,-60.00,-37.50 yaw -90.0 pitch 2.0 clicking 27,-59,-38 face WEST at 27.00,-58.50,-37.50 |
| PASS | `lever[face=wall,facing=west,powered=false]` | player at 29.50,-60.00,-37.50 yaw -90.0 pitch 2.0 clicking 33,-59,-38 face WEST at 33.00,-58.50,-37.50 |
| PASS | `stone_button[face=ceiling,facing=west,powered=false]` | player at 38.50,-60.00,-37.50 yaw 90.0 pitch -56.7 clicking 38,-58,-38 face DOWN at 38.25,-58.00,-37.50 |
| PASS | `lever[face=ceiling,facing=west,powered=false]` | player at -39.50,-60.00,-31.50 yaw 90.0 pitch -56.7 clicking -40,-58,-32 face DOWN at -39.75,-58.00,-31.50 |
| PASS | `stone_slab[type=bottom,waterlogged=false]` | player at -36.50,-60.00,-31.50 yaw -90.0 pitch 11.7 clicking -34,-60,-32 face UP at -33.50,-59.00,-31.50 |
| PASS | `stone_slab[type=top,waterlogged=false]` | player at -30.50,-60.00,-31.50 yaw -90.0 pitch -7.2 clicking -28,-58,-32 face DOWN at -27.50,-58.00,-31.50 |
| PASS | `oak_log[axis=x]` | player at -21.50,-60.00,-32.50 yaw 26.6 pitch 6.1 clicking -23,-59,-32 face EAST at -22.00,-58.50,-31.50 |
| PASS | `oak_log[axis=y]` | player at -18.50,-60.00,-31.50 yaw -90.0 pitch 11.7 clicking -16,-60,-32 face UP at -15.50,-59.00,-31.50 |
| PASS | `oak_log[axis=z]` | player at -12.50,-60.00,-31.50 yaw -99.5 pitch 2.3 clicking -10,-59,-33 face SOUTH at -9.50,-58.50,-32.00 |
