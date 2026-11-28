# Lipri

Lipri builds Litematica schematics in survival. Pick a placement, press **J**, and hit **Start**. Lipri figures out the build order, walks to each spot, and places blocks from your inventory.

## Install

Use Minecraft Java **1.21.1** with [Fabric Loader 0.19.2](https://fabricmc.net/use/installer/) and **Java 21**.

Put the [Lipri JAR](https://github.com/Zyrann/lipri/releases) in your `mods` folder alongside [Fabric API](https://modrinth.com/mod/fabric-api/version/0.116.12%2B1.21.1), [Litematica](https://modrinth.com/mod/litematica/version/o7i8oi1Z), and [MaLiLib](https://modrinth.com/mod/malilib/version/C99LEy6r). If you tested an older build called SmartBuilder, remove that JAR first.

## In game

Load and select a placement in Litematica. Open Lipri with **J** or `/sb gui`. **Materials** shows what you still need. **Dashboard** is where you start, pause, or stop. If a block needs to be placed by hand, look in **Problems**.

Check your server's rules before using Lipri in multiplayer.

## Contribute

Found a bug or have an idea? [Open an issue](https://github.com/Zyrann/lipri/issues/new/choose). Pull requests are welcome. [Contribution guide](CONTRIBUTING.md)

Build with a Java 21 JDK. Run `.\gradlew.bat build` in PowerShell or `./gradlew build` on Linux or macOS. The JAR goes in `build/libs/`.

[MIT License](LICENSE)
