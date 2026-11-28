# Lipri

Lipri is a client-side Fabric mod for Minecraft Java Edition 1.21.1. It reads your selected Litematica placement, plans the build, then walks to reachable positions and places blocks using survival inventory.

## Install

Use a Fabric profile with Minecraft **1.21.1** and **Java 21**. The development profile uses [Fabric Loader 0.19.2](https://fabricmc.net/use/installer/). Install these mods in the same profile:

- [Fabric API 0.116.12+1.21.1](https://modrinth.com/mod/fabric-api/version/0.116.12%2B1.21.1)
- [Litematica 0.19.61](https://modrinth.com/mod/litematica/version/o7i8oi1Z)
- [MaLiLib 0.21.10](https://modrinth.com/mod/malilib/version/C99LEy6r)

1. Download the Lipri JAR from [GitHub Releases](https://github.com/Zyrann/lipri/releases).
2. Close Minecraft. In Prism Launcher, open the instance's **Edit > Mods** page and add the downloaded JAR. For other launchers, put it in the profile's `mods` folder.
3. If you used a previous development build named SmartBuilder, remove its old JAR from the profile before launching. Lipri uses the existing mod ID and reads the same settings.

## Build a schematic

1. Load a schematic in Litematica and select its placement.
2. Press **J** to open Lipri, or type `/sb gui` in chat. In **Materials**, review what the build needs and what you already have.
3. From **Dashboard**, start the build. Use **Pause**, **Resume**, and **Stop** to control it. Review **Problems** for blocks that need manual work.

| Command | Action |
|---|---|
| `/sb start`, `/sb pause`, `/sb resume`, `/sb stop` | Control a build |
| `/sb plan`, `/sb materials`, `/sb status`, `/sb left` | Inspect the plan, stock, progress, or remaining work |
| `/sb source add` | Mark the container you are looking at as a material source |
| `/sb ignore`, `/sb replace` | Define block filters and replacements |

Lipri may leave manual steps for unreachable or unsupported blocks and unsafe fluid or redstone updates. Container contents and sign text require manual work. Check a multiplayer server's rules before using build automation.

## Build from source

Install a **Java 21 JDK** and run the Gradle wrapper from the checkout.

**Windows PowerShell**

```powershell
.\gradlew.bat build
```

**Linux and macOS**

```sh
./gradlew build
```

The release JAR is created in `build/libs/`. The build includes headless tests and checks the packaged mod for development-only code and unwanted dependencies. For changes to in-game behavior, see [CONTRIBUTING.md](CONTRIBUTING.md).

## Contribute

[Report an issue](https://github.com/Zyrann/lipri/issues/new/choose) or open a pull request. See [the contribution guide](CONTRIBUTING.md) for setup and testing.

## License

Lipri is dedicated to the public domain under [CC0 1.0 Universal](LICENSE). Its dependencies retain their respective licenses.
