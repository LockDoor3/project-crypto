# Contributing

Start with the [README](README.md), [command reference](docs/COMMANDS.md), and [architecture guide](docs/ARCHITECTURE.md). Use the issue templates for a bug report or proposal. Use the [security policy](SECURITY.md) for a sensitive report.

## Development setup

Use JDK 21 and the checked-in Gradle 8.8 wrapper. ModDevGradle targets Minecraft 1.21.1 and NeoForge 21.1.148. Gradle resolves ProjectE PE1.1.0 through CurseMaven.

| Goal | Gradle task |
| --- | --- |
| Package the mod | `./gradlew assemble` |
| Run the repository’s verification tasks | `./gradlew check` |
| Start a development client | `./gradlew runClient` |
| Start a dedicated development server | `./gradlew runServer` |

On Windows, use `.\gradlew.bat` with the same task names. The client uses `run/` and the server uses `run-server/`. Keep development saves separate from live worlds.

## Changes and reviews

- Keep authoritative balance and position changes on the server. Preserve amount precision, journal compatibility and ownership checks when modifying trade or storage code.
- Keep render classes on the client. Check both fonts, both appearance modes, and narrow GUI layouts when changing the interface.
- Update all 15 language files when adding translatable keys. Keep icons local and include the source and terms for any new artwork.
- Describe how you verified the change. Include actual results for checks you ran. For storage changes, report whether you exercised restart, retry and interrupted writes.
- Keep credentials, debug logs, private paths, worlds and build output out of pull requests. New dependencies and vendored resources need a stated purpose and compatible terms.
