# <img src="src/main/resources/assets/lipri/icon.png" width="32" height="32" alt=""> Lipri

Lipri builds Litematica schematics in survival. Select a placement and it works out where to stand, which faces it can reach, and what order to place the blocks in. Then it walks the route and builds with the materials you give it.

Build order matters. Finish the outside of a room too early and there's nowhere left to stand to place the blocks inside. Lipri plans against a copy of the build area first so it can check those spots before it starts placing. If the plan runs out of safe options, Lipri reports the blocks that need your help.

## Install

You need **Minecraft Java 1.21.1**, **Java 21**, and [Fabric Loader 0.19.2](https://fabricmc.net/use/installer/). Install these three mods in the same profile:

- [Fabric API 0.116.12+1.21.1](https://modrinth.com/mod/fabric-api/version/0.116.12%2B1.21.1)
- [Litematica 0.19.61](https://modrinth.com/mod/litematica/version/o7i8oi1Z)
- [MaLiLib 0.21.10](https://modrinth.com/mod/malilib/version/C99LEy6r)

Download the [Lipri JAR from Releases](https://github.com/Zyrann/lipri/releases). In Prism Launcher, open **Edit > Mods** for your instance and add the JAR there. With another launcher, put it in that profile's `mods` folder. Disable any earlier build of this mod first. The Fabric mod ID is `lirpri`.

Logs, plans, filters, and saved build progress are stored in `Lipri/` inside the game directory. Settings are stored in `config/lirpri.json`.

On first use, Lipri copies earlier game data into `Lipri/` if that folder is absent. It also imports earlier settings when `config/lirpri.json` is absent. The original files stay in place. Set `-Dlirpri.previousId=PREVIOUS_ID` in the instance Java arguments to choose a different source.

## Start a build

1. In Litematica, load your schematic, place it in the world, and select that placement.
2. Bring materials and stand near the build. Press **J** to open Lipri. The key can be changed in Minecraft's Controls.
3. Open **Materials** to see what the build needs and what you already have. You can pin the missing items to your HUD while you gather them.
4. Press **Start** on the **Dashboard**. Use **Pause** and **Resume** if you need to step in.

For a larger build, stock a chest nearby, look at it, and run `/lipri source add`. Lipri can fetch materials from marked containers and shulker boxes. Use `/lipri plan` to see the plan before you commit to building.

## When the build needs your help

The **Problems** tab shows missing materials, placements Lipri couldn't reach, and cases that need a decision. For example, a fluid build can ask you to confirm an extra wall to keep water or lava contained. **Show me** points out a block in the world when the problem has coordinates.

Container contents and sign text are manual. Check the finished build before powering a farm or putting it into use. On multiplayer, check the server's rules for automation before running Lipri.

### Commands

| Command | What it does |
| --- | --- |
| `/lipri gui` | Opens the Lipri screen |
| `/lipri start`, `/lipri pause`, `/lipri resume`, `/lipri stop` | Controls the build |
| `/lipri plan`, `/lipri materials` | Shows the plan or material list |
| `/lipri status`, `/lipri left` | Shows progress or what remains |
| `/lipri source add` | Marks the container you're looking at for restocking |
| `/lipri ignore`, `/lipri replace` | Skips a block type or swaps it for another |

## Gallery

[Dashboard](docs/screenshots/screen_dashboard_1920x1080_gui3.png) / [Materials](docs/screenshots/screen_materials_1920x1080_gui3.png) / [HUD and toasts](docs/screenshots/toasts_below_hud_1920x1080_gui3.png)

## Build from source

Use a **Java 21 JDK** and run the wrapper from the repository folder.

**Windows PowerShell**

```powershell
.\gradlew.bat build
```

**Linux and macOS**

```sh
./gradlew build
```

Gradle compiles the mod, runs the tests, and writes the release JAR to `build/libs/`.

## Contributing

Pull requests are welcome. If something goes wrong during a build, a small schematic that reproduces it and the relevant lines from `Lipri/logs/` are useful. For bigger changes, open an issue to talk through the approach first. [Open an issue](https://github.com/Zyrann/lipri/issues/new/choose) · [Contribution guide](CONTRIBUTING.md)

[MIT License](LICENSE)
