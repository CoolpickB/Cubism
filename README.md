<img src="src/main/resources/assets/cubism/icon.png" width="128" alt="Cubism logo">

# Cubism

Cubism is a Minecraft mod that makes the overworld a finite cube planet in space.

Each of the six faces is a full Minecraft world. Gravity pulls straight toward the local ground, with uniform-cube strength that weakens near edges and corners. The camera gently follows forward/backward incline while leveling sideways against the ground, with smooth edge transitions and immediate mouse control: walking toward an edge looks uphill, the edge forms a ridge, and the next face slopes downhill. Above the build height, you can float into space and see the whole planet. Overworld and Nether supported, End not yet supported.

Creative and spectator flight rises and descends relative to the ground, with smooth control transitions between faces. Falls from rest go straight down toward that face; walking and jumping momentum carries through without an added sideways gravity pull. Gravity continues toward the nearest face in space while ordinary air resistance and air steering fade away.

[DESIGN.md](DESIGN.md) lists the features and the known limits.

## Requirements

- Minecraft 26.3
- Fabric Loader 0.20.1 or later
- Fabric API
- Java 25

To play, select the **Cubism** world type when you create a world. The mod must be on the server and on each client.

## Mod support

| Mod | Support | Notes |
|---|---|---|
| C2ME | 🟢 | |
| Continuity | 🟢 | Connected textures connect across the edges of the cube. |
| Distant Horizons | 🔴 | Not supported. Use Voxy. |
| Do a Barrel Roll | 🟢 | |
| Entity Culling | 🟡 | Entity Culling does not cull the entities of other faces. |
| Iris | 🟢 | Shader packs load. Only Complementary Unbound r5.9.3 follows the shape of the cube. |
| Lithium | 🟢 | Turns off a few options for collisions, hoppers and redstone. |
| More Culling | 🟡 | |
| Sodium | 🟢 | |
| Voxy | 🟢 | |
| Voxygen | 🟢 | |
| Xaero's Minimap and Xaero's World Map | 🟡 | The maps show the six faces side by side, not as a cube. Waypoint markers and teleports work across faces. |

If you find a problem with another mod, open an issue. See [CONTRIBUTING.md](CONTRIBUTING.md).

## Client options

The client options are in `config/cubism-client.properties`. The game writes this file at the first start.

| Key | Default | Effect |
|---|---|---|
| `debugCommands` | `false` | Adds the `/cubelight` and `/cubevoxy` commands. For debugging. |
| `edgeCameraTilt` | `true` | Stabilized forward/backward tilt follows the smooth cube-field orientation reference, with sideways screen leveling. When false, reduced pitch on foot delays the target turn until the last 2 blocks before a seam. Movement gravity and the grounded avatar follow the ground; eye placement uses the smooth reference. Also available in Accessibility options. |
| `showStorageLine` | `false` | F3 shows the storage position and the chunks that are missing near you. For debugging. |
| `traceLoads` | `false` | Each world load writes a timeline to `logs/cubism-load-<time>.log`. For debugging. |
| `traceLook` | `false` | The look and the face of the player go to `logs/cubism-look.log`. For debugging. |

To write the load timeline on a dedicated server, start the server with `-Dcubism.loadTrace=true`.

## Build

1. Install Java 25.
2. Clone this repository.
3. Run `./gradlew build`.

The mod jar is in `build/libs`.

`./gradlew test` runs the gravity and coordinate-continuity tests. `./gradlew runClientGameTest` opens Minecraft for automated camera and movement checks; see [DESIGN.md](DESIGN.md#gravity-verification).

To copy each build into the mods folder of a test instance, add this line to `~/.gradle/gradle.properties`:

```properties
cubism.deployDir=/path/to/instance/mods
```

## License

MIT. See [LICENSE](LICENSE).

## AI

This mod was heavily assisted by AI code. I extensively test every new feature by hand, and always respond to issues and feedback myself. All of the assets, currently just a few textures, were and will in the future always be human-made.
