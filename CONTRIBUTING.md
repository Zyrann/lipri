# Contributing to Lipri

For a bug report, include the Lipri version, Minecraft and Fabric Loader versions, what you expected, and steps to reproduce the problem. For a build failure, add the coordinates or a small schematic that reproduces it and the relevant lines from `smartbuilder/logs/` in your game directory. Remove private server addresses and account information before attaching logs.

Use a Java 21 JDK. Run `./gradlew build` on Linux or macOS or `.\gradlew.bat build` in Windows PowerShell. The build runs planner, movement-model, UI, and packaging checks. Read [LESSONS.md](LESSONS.md) before changing planning, placement, movement, or recovery and [UI.md](UI.md) before changing the interface.

Run `./gradlew runSelftest` (Windows PowerShell `.\gradlew.bat runSelftest`) to launch the dedicated dev client in a flat test world. Its results go to `run-selftest/smartbuilder/selftest-result.txt`. See [the local server test setup](testserver/README.md) for the multiplayer test harness.

## Send a pull request

1. Fork [Zyrann/lipri](https://github.com/Zyrann/lipri) and make your change on a branch in your fork.
2. Run the tests and note what you verified. Include in-game results if your change affects gameplay.
3. Open a pull request against `main`. Explain the change and link any issue it addresses.

Submit work you have the rights to share under the project's [CC0 dedication](LICENSE).
