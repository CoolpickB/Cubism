<p align="center"><img src="common/src/main/resources/assets/cubism/icon.png" width="160" alt="Cubism logo"></p>

<h1 align="center">Cubism<br>
<a href="https://www.curseforge.com/minecraft/mc-mods/cubism"><img src="https://img.shields.io/badge/CurseForge-Cubism-F16436?logo=curseforge&logoColor=white&style=flat" alt="Cubism on CurseForge"></a>
<a href="https://discord.gg/mu4cBXxt4f"><img src="https://img.shields.io/badge/Discord-Join-5865F2?logo=discord&logoColor=white&style=flat" alt="Cubism Discord server"></a>
</h1>

Cubism is a Minecraft mod that makes the overworld a finite cube planet in space.

Each of the six faces is a full Minecraft world. When you walk over an edge, gravity turns and you stand on the next face. Above the build height, you can float into space and see the whole planet. Overworld and Nether supported, End not yet supported.

Check out our [wiki](https://github.com/CoolpickB/Cubism/wiki)!

## Requirements

- Minecraft 26.3, 26.4 or 26.4.1, with the Cubism jar for that version (the 26.4 jar runs on both 26.4 and 26.4.1)
- Fabric Loader 0.20.1 or later with Fabric API, or NeoForge (26.3.0.119 or later on 26.3, 26.4.0.19-beta or later on 26.4, 26.4.1.5-beta or later on 26.4.1)
- Java 25

To play, select the **Cubism** world type when you create a world. The mod must be on the server and on each client.

## Mod support

Cubism works with Sodium, Iris, Voxy, Lithium, Chunky and more. The [Mod Support](https://github.com/CoolpickB/Cubism/wiki/Mod-Support) page of the wiki lists each mod and its limits.

If you find a problem with another mod, open an issue. See [CONTRIBUTING.md](CONTRIBUTING.md).

## Client options

The client options are in `config/cubism-client.properties`. The game writes this file at the first start.

| Key | Default | Effect |
|---|---|---|
| `debugCommands` | `false` | Adds the `/cubelight` and `/cubevoxy` commands. For debugging. |
| `edgeCameraTilt` | `true` | The camera turns with gravity over an edge. When false, the camera turns only over the last 2 blocks before the seam. You can also set this in the Accessibility options. |
| `showStorageLine` | `false` | F3 shows the storage position and the chunks that are missing near you. For debugging. |
| `traceLoads` | `false` | Each world load writes a timeline to `logs/cubism-load-<time>.log`. For debugging. |
| `traceLook` | `false` | The look and the face of the player go to `logs/cubism-look.log`. For debugging. |

To write the load timeline on a dedicated server, start the server with `-Dcubism.loadTrace=true`.

## Build

1. Install Java 25.
2. Clone this repository.
3. Run `./gradlew build`.

The Fabric jar is in `fabric/build/libs` and the NeoForge jar is in `neoforge/build/libs`.

To copy each build into the mods folder of a test instance, add these lines to `~/.gradle/gradle.properties`. You can leave out the line for a loader you don't test.

```properties
cubism.deployDir.fabric=/path/to/fabric/instance/mods
cubism.deployDir.neoforge=/path/to/neoforge/instance/mods
```

## License

MIT. See [LICENSE](LICENSE).

## AI

This mod was heavily assisted by AI code. I extensively test every new feature by hand, and always respond to issues and feedback myself. All of the assets, currently just a few textures, were and will in the future always be human-made.
