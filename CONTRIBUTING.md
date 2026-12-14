# Contributing to Cubism

Read [DESIGN.md](DESIGN.md) first. It gives the core model of the cube that every system obeys.

## What we accept

We accept pull requests for these changes:

- Fixes for bugs.
- Support for other mods and shader packs.
- Corrections to the documentation.

We do not accept these changes:

- New features or large changes to gameplay. If you want a feature, open an issue first. Start the work only after the maintainer agrees to it in that issue.
- New dependencies. This includes libraries, test frameworks, Gradle plugins and Maven repositories. The only exception is a mod that you add support for (see "Add support for a mod").
- Changes that the purpose of the pull request does not need, for example new formatting or new names in other files.

Each pull request must contain one change. We close a pull request that does not obey these rules.

AI coding agents must also obey [AGENTS.md](AGENTS.md).

## Report a bug

Open an issue with the **Bug report** template. Attach `logs/latest.log` and a screenshot. Many problems occur only near an edge, so give the F3 position.

## How the cube is stored

Each face is stored upright, in its own region along +X. A face is the pyramid wedge `max(|x|, |z|) <= y - centerY` of its region. As a result, each face is a vanilla world in which the local up is world up. `SeamLayout` changes storage positions to cube positions and back.

Most mod conflicts come from this layout. A mod that reads or draws by storage position gets six wedges in a row, not a cube. The diagonal between two wedges is a seam. Rendering, light, block updates and entities cross a seam with a 90 degree turn.

## Where the code is

Each package holds one feature. The mixins of a feature are in a subpackage of `mixin` with the same name, for example `mixin.structure`.

| Package | Contents |
|---|---|
| `dev.cubism.cube` | The shape of the cube (`SeamLayout`), its gravity (`CubeGravity`), the paths over edges and the sizes |
| `dev.cubism.api` | Hooks for mods that build on Cubism: a `CubeResolver` says which cube holds a position, so a level can hold more than one cube. Code that works at a position looks up its cube with `SeamLayout.at`, not `SeamLayout.of` |
| `dev.cubism.seam` | Blocks, light, updates and entities across a seam |
| `dev.cubism.worldgen` | Terrain, biomes, pregeneration and the Customize settings |
| `dev.cubism.worldgen.structure` | Structures and features that meet an edge |
| `dev.cubism.gravity` | Steadfast and the gravity of entities |
| `dev.cubism.core` | The bedrock cube at the center and its heavy cores |
| `dev.cubism.time` | The local time of each face |
| `dev.cubism.loot` | Other sources for the loot of structures that can be missing |
| `dev.cubism.client` | The camera and the movement of the player over an edge |
| `dev.cubism.client.render` | Seam rendering, sky, clouds, weather and the planet view |
| `dev.cubism.client.gui` | The Customize screen |
| `dev.cubism.client.compat` | Support for other mods, one package for each mod id |
| `dev.cubism.debug`, `dev.cubism.client.debug` | Debug commands and load traces |

## Add support for a mod

Each integration has its own package and its own mixin config:

| Part | Location |
|---|---|
| Mixins | `common/src/client/java/dev/cubism/client/compat/<mod id>/mixin/` |
| Helper classes | `common/src/client/java/dev/cubism/client/compat/<mod id>/` |
| Mixin config | `common/src/client/resources/cubism.compat.<mod id>.mixins.json` |

`CompatMixinPlugin` applies a config only when the mod with that id is loaded. It takes the id from the package name, so the package name must be the Fabric mod id. A package name cannot hold a hyphen, so write an underscore in its place.

To add an integration:

1. Make the two packages for the mod id.
2. Copy `cubism.compat.voxy.mixins.json` to a new file for the mod. Change `package` and the list of mixins.
3. Add the new config to `mixins` in `fabric/src/main/resources/fabric.mod.json`, with `"environment": "client"`. Also add a `[[mixins]]` entry for it to `neoforge/src/main/resources/META-INF/neoforge.mods.toml`.
4. Add the mod to `compatMods` in the root `build.gradle`, with `client: true`. Put its version in `gradle.properties`.

Obey these rules:

- Do not refer to a class in a `mixin` package from outside that package. Mixin does not permit it. Put shared code in the helper package. Accessor interfaces are the exception.
- Load a class that refers to the classes of another mod only when that mod is loaded.
- Use `"required": false` and `"defaultRequire": 1` in the config. If a new version of the mod changes a target, Mixin logs an error for that mixin and the game still starts. The rest of Cubism works, and only that part of the integration is missing.
- If a version of the mod is known not to work, add it to `breaks` in `fabric.mod.json`. Fabric then names the mod and the version on launch instead of starting the game with a broken integration. On NeoForge, add a dependency with `type = "incompatible"` and that version range to `neoforge.mods.toml`.

## Add support for a shader pack

`IrisFaceUniforms` gives every shader pack the turned matrices of each folded face. Without more work, a pack draws the faces correctly but lights them with a tilted sun.

`CubeShaderPatch` edits the source of Complementary Unbound r5.10.1 as Iris reads it. It adds the sun, sky and clouds of the cube. Each edit replaces an exact piece of text. If a pack does not contain that text, the edit does nothing.

To support another pack:

1. Find the files of the pack that compute the sun angle, the up direction, fog and clouds.
2. Add edits for those files in `CubeShaderPatch.patch`. Use the uniforms and helper functions that the Complementary edits use.
3. Make sure that the Complementary edits do not match the new pack by accident.

Give the pack name and version in the pull request. Add screenshots of an edge at day and at night.

## Test

Do a test in game before you open a pull request. Look at an edge, walk over it, and look at the faces across it. Most bugs show at the seams, not in the middle of a face.

Commit messages are plain sentences that tell what changed and why.

If your change makes a statement in README.md, DESIGN.md or this file wrong, correct the statement in the same commit. For example, update the table of other mods when you add support for a mod.
