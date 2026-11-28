# SmartBuilder test server (Paper 1.21.1 + GrimAC)

A small server that runs on YOUR PC, only to check that SmartBuilder plays by the **vanilla rules**. GrimAC is an anti-cheat plugin that knows
what a normal player can do (how fast he can walk, how quickly he can turn, how far he can reach, ...). Here it is only a **checker**: it
never kicks or bans anybody, it just prints a line in the server window every time something looks impossible.

If Grim prints a line while SmartBuilder builds, then SmartBuilder did something a vanilla client cannot do. That is a bug to fix in
SmartBuilder, never something to switch off.

## 1. One-time setup

Open PowerShell in the project folder and run (replace `YourName` with your Minecraft name, the one you play with in Prism):

```powershell
cd D:\Tools\lipriv2
powershell -ExecutionPolicy Bypass -File .\testserver\setup.ps1 -Op YourName
```

It downloads Paper and GrimAC (about 60 MB, both checked against their published hashes), accepts the Minecraft EULA for the test server,
writes the server settings and makes `YourName` an operator (so you may use commands such as `/gamemode`, `/give`, `/tp`, `/fill`).
At the end it says `SETUP DONE`. The exact versions are written to `testserver\versions.txt`.

## 2. Start the server

```powershell
powershell -ExecutionPolicy Bypass -File .\testserver\start.ps1
```

Wait for the line `Done (...s)! For help, type "help"`. Keep this window open: **it is the server console**. Type `stop` in it to shut the server down.

## 3. Join it from Prism

1. Close nothing else: Minecraft with SmartBuilder is started from Prism as usual (instance `1.21.1`).
2. In Minecraft: **Multiplayer -> Direct Connection**, type `localhost`, **Join Server**.
3. You are in a flat, peaceful survival world. SmartBuilder always moves the careful way (there are no other profiles any more), here and everywhere.
4. Get yourself the blocks the schematic needs, for example (you are an operator):
   `/give YourName minecraft:stone 64`, `/give YourName minecraft:observer 8` ... and about 64 of `minecraft:dirt` (scaffold blocks) and an
   `iron_shovel`. Check with `/sb materials` what is needed.
5. Load the schematic in Litematica as usual and type `/sb start`. Then just watch.

## 4. How to read the server console

Ordinary lines look like `[12:00:01 INFO]: YourName joined the game`. Grim lines start with `Grim »` and look like this:

```
[13:12:58 INFO]: Grim » YourName failed Post (x2) player block placement v1.21
```

meaning: player, **check name**, how many times so far, extra details (this exact line is what the first version of SmartBuilder caused:
it sent the click AFTER the movement packet of the same tick; that is fixed, see LESSONS.md S4-13). What the check names mean:

| Check | What Grim says you did wrong | What it points to in SmartBuilder |
|---|---|---|
| `Simulation`, `Speed`, `Timer`, `GroundSpoof`, `NoFall` | your movement is not what the keys you pressed could have produced | the walker (sprint, jump, drop, sneak-at-edge) or a rubber-band after a bad step |
| `Reach`, `Hitboxes` | a click / hit was farther away than a player can reach | the reach margin or the click solver |
| `Place`, `Break`, `Interact` | a block was placed / broken from a place or in a way that is not possible (through a wall, without looking at it, too fast) | the executor (line of sight, look direction, click speed) |
| `Aim...` (`AimDuplicateLook`, `AimModulo360`, ...), `Baritone` | the turning of the view looks like a machine (identical turns, impossible speed) | the turn code (`Aim` / `walk/HeadMotion`: smooth minimum-jerk turns per rendered frame, the profile's turn speed and variation) |
| `BadPackets...`, `PacketOrder`, `Post` | the packets came in an order or a number a normal client does not send | how the actions send clicks and rotations |
| `NoSlow`, `Sprint`, `MultiActions` | sprinting / using items in a way the game forbids | the walker's sprint rules |

Any line at all is worth sending. Also tell what SmartBuilder was doing at that moment: the build log
(`...\minecraft\smartbuilder\logs\build-....log`) has a timestamp for every step.

Grim's own log is `testserver\server\logs\latest.log` (the same lines as in the window). A "rubber-band" (the game suddenly puts you back a
step) is also a sign that the server disagreed with the client.

## 5. What to test and what to send back

1. The tiny schematic (4 blocks).
2. The farm.
3. Send the **whole server console** (or `testserver\server\logs\latest.log`) and the build log of each run.
   If the console shows no `failed ...` line, that is the result we want: nothing Grim could find. (In the developer's runs - 7 small
   builds, the 15-high tower and the 153-block farm - the console had no `failed` line at all after the click-order fix.)

## 6. The developer's automatic runs (`gradlew runServertest`)

**Start the server first and give it three or four minutes to settle before `runServertest`** (LESSONS.md M-14: a cold server and a cold game started in the same second
made Grim flag `Timer` / `TimerLimit` / `Simulation` once and set the player back, which says nothing about the code).

`gradlew runServertest` starts a second game by itself, joins this server, clears an area, builds the farm and the NEW AUTO BREWER from Litematica's
own schematic data and prints how many Grim lines came out (the result is in `run-servertest\smartbuilder\servertest-result.txt`). Like `runSelftest`
it is QUIET by default because the developer works on the same PC: a tiny window (320 x 240) that is never focused and is sent to the back, the lowest
video options, no sound, normal CPU priority (a lower priority made Windows stall the game's own timers, see LESSONS.md R43). `-Pvisible=true` shows
the window normally (only when somebody wants to watch a run). These quiet-mode parts exist only in the developer's test runs; the jar you put into
Prism has none of them (the build checks that). Do not run heavy programs while it goes: they can make the server's `TimerLimit` / `Simulation` checks
fire for the wrong reason.


## Files

| File | What |
|---|---|
| `setup.ps1` | downloads and sets everything up (run again with `-Force` to download again) |
| `start.ps1` | starts the server (written by `setup.ps1`) |
| `grim-config\` | our GrimAC settings: report every single flag, never punish (GrimAC 2.3.73 defaults with two changes) |
| `versions.txt` | the exact Paper / GrimAC versions and hashes used (written by `setup.ps1`) |
| `server\` | the server itself (world, logs, plugins) - not in git |
