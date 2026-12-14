# Cubism API

This page is for mods that build on Cubism. The API is in the package `dev.cubism.api`.

Read [DESIGN.md](../DESIGN.md) first. The API works in storage positions, not cube positions. Each face of a cube is stored upright in its own region along +X. `SeamLayout` changes storage positions to cube positions and back.

## Which cube holds a position

Cubism has one cube for each level: the cube of the level's generator. A mod can put more than one cube in a level with a `CubeResolver`. A resolver tells Cubism which cube holds a storage column of a level.

```java
@FunctionalInterface
public interface CubeResolver {
	@Nullable SeamLayout cubeAt(Level level, double x, double z);
}
```

- Return the `SeamLayout` of the cube that holds the column (`x`, `z`).
- Return null when your mod does not know the column. Cubism then asks the next resolver. When no resolver answers, it uses the cube of the level.

### Register a resolver

Register the resolver once, when your mod initializes, before any level loads. Cubism asks the resolvers in the order that they were registered.

```java
public final class PlanetsMod implements ModInitializer {
	@Override
	public void onInitialize() {
		CubeResolvers.register((level, x, z) -> Planets.of(level).cubeAt(x, z));
	}
}
```

A resolver cannot be removed. If its cubes belong to one world, let it return null when no world is loaded.

### Rules for a resolver

Cubism asks on the server, client, render and worldgen threads, often for each entity in each tick. Thus a resolver must:

- Be thread safe.
- Be fast. Look up a precomputed table. Do not search.
- Not load chunks or read blocks.
- Give the same answer on the server and the client. A client that gets another cube than the server moves the player to another place than the server.

### Look up a cube

Code that works at a position looks up its cube with `SeamLayout.at`. Code that works for a whole level uses `SeamLayout.of`.

| Method | Returns |
|---|---|
| `SeamLayout.at(Level, double x, double z)` | The cube that holds the storage column. It asks the resolvers first, then uses the cube of the level. |
| `SeamLayout.at(Level, BlockPos)` | The cube that holds the block. |
| `SeamLayout.at(Entity)` | The cube that holds the entity, at its current position. |
| `SeamLayout.of(Level)` | The cube of the level. The resolvers are not asked. |

Each method returns null for a level and position with no cube, for example the End.

## Limits

The API is the first step of [issue #99](https://github.com/CoolpickB/Cubism/issues/99). These parts of Cubism are still one for each level:

- **Storage origin.** The center of each cube is at x = 0, z = 0. Its faces are stored from X 0 along +X, and its space region is at X -10,000,000. Two cubes in one level thus use the same storage, so a resolver cannot place a second cube yet.
- **Lookups without one position.** Worldgen, the sky, time and render setup, chunk tracking and networking use the cube of the level.
- **Settings.** The size, layers, climate, biomes and flat cube come from the generator settings of the level.
- **Systems that exist once in a world.** These are the time, the planet seen from space, the count of strongholds, the Nether made from the overworld cube, and the space region.
