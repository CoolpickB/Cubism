# Cubism: design

## What the mod is

The overworld is one cube planet in empty space. Each of the six faces is a full Minecraft world. When you walk over an edge, you go onto the next face. The Nether is a smaller cube of the same type. The End is vanilla. A world can have more planets in its solar system, each a cube in its own level.

## Core model

Every system in the mod obeys these rules:

1. **Geometry.** The cube center is `(0, centerY, 0)`. The surface (sea level) is at Chebyshev distance `R` from the center. The Customize screen gives ten sizes: Pocket Edition (7 chunks), Dwarf Planet (12), Tiny (24), Small (32), Medium (48), Large (80), Huge (128), Colossal (512), Absurd (4096) and Basically Infinite (62500, about 1,000,000 blocks). On the two smallest sizes, the terrain keeps its vanilla height. Pre-generation is available up to Huge. The edges of the surface are rounded by `edge_rounding`, which is experimental.
2. **Storage.** Each face is stored upright in its own region along +X, as the pyramid wedge `max(|x|, |z|) <= y - centerY`. Thus each face is a vanilla world in which the local up is world up. `SeamLayout` changes storage positions to cube positions and back.
3. **Seams.** The diagonal between two wedges is a seam. Rendering, light, block updates and entity tracking cross a seam with a 90 degree turn. A block next to a seam reads the turned blocks across it. A block that cannot turn reads as air from the other face.
4. **Worldgen stays in the wedge.** The mod refuses writes outside the wedge of a face. A feature or a structure that the diagonal cuts is whole or not placed.
5. **Gravity.** On a face, gravity points straight down in the frame of the face. When a fall leaves its start face, gravity follows `CubeGravity.airGravity`. This field points to the center along nested cubes with rounded edges. Thus a jump off an edge arcs onto the next face. The turn over an edge has the same radius at every height, at least 12 blocks (`CubeGravity.turnRadius`).
6. **Crossing.** When the center of an entity is 1 block past the diagonal, the entity moves into the region of the next face. Its position, velocity and look turn with the same rigid motion as the seam rendering, so the view does not jump.
7. **Camera.** Over an edge, the camera turns with the gravity field. A step or a jump does not jolt the view. When **Edge Camera Tilt** is off (Accessibility options), the camera on the ground turns only over the last 2 blocks before the seam.
8. **Server authority.** The server crosses all entities other than players. A player crosses on its own client, and the server follows with the next movement. The server crosses a player only 4 blocks past the diagonal.
9. **New entities.** A new entity starts upright in the wedge where it spawns. An item that a player drops gets the gravity of that player.

## Features

### Overworld

- **Movement.** All vanilla movement works on all six faces. Items, XP orbs, arrows and falling blocks fall toward the face under them. Minecarts go from a rail before an edge onto the rail across it, with the old and the experimental minecart physics. A rail at an edge joins the rail across it, and keeps that join when you place more rails next to it.
- **Blocks.** Blocks act as in vanilla on each face. Water, lava, sand and gravel flow and fall in the local frame. Blocks that cannot turn 90 degrees (repeaters, dust, slabs, stairs and more) read as air from the other face.
- **Edge contacts.** Near an edge, you can stand on the side of a block from the next face. That block gives its step sound and particles. Slime, honey, ice, soul sand, magma, hay and some other blocks act on you from any side: slime bounces you, and ice is slippery. Other blocks act only from their top, so the side of a bed does not bounce you.
- **Edge redstone.** Redstone dust, repeaters, comparators and observers work across an edge. Dust on two faces joins under the edge block, as it does when it climbs a block. Hoppers move items into containers on the next face, through the turned side. A comparator reads a container or an item frame on the next face. Powered rails pass power over an edge, and sculk sensors hear vibrations from the next face. A piston does not push into a block of the next face that cannot turn, such as stairs.
- **Terrain.** Terrain continues across edges with no cliffs or gaps. Heights, biomes, caves, ores and decoration follow the vanilla rules.
- **Layers.** On the Customize screen, the pickaxe opens a cut through the cube. Drag the rings to set where the deepslate starts and how deep the bedrock core is, down to 512 blocks. A core deeper than 128 blocks makes new chunks generate slower. Deepslate, caves and ores follow these layers. Rivers, lakes and shallow seas keep their vanilla depth. Diamonds and redstone stay just above the core, and ores keep their vanilla density. The default layers are the vanilla layers. On sizes smaller than Tiny, the default layers are thinner, in proportion to the size.
- **Flat cube.** In the layer view, the Normal button changes to Flat. A flat cube has no hills, caves or features. Pick a block for the surface, for the top band down to the first ring, and for the lower band down to the core. Air makes a band hollow. Structures still generate. A face with its own set of biomes has only those biomes, with no oceans, rivers or beaches. The land setting has no effect. If Generate Structures is off, the structure list on the Customize screen is gray and has no effect.
- **Climate.** The climate can be even, or have cold poles at two opposite corners. You can also change the temperature, the humidity and the land. At the lowest land, the whole cube is sea. Click a face name on the preview to give that face its own set of biomes. Oceans, rivers, beaches and caves stay.
- **Presets.** The Presets button on the Customize screen saves the settings as a code that you can copy and share. A preset also holds the climate and the biomes of each face. The saved presets are in `config/cubism-presets.json`.
- **Light.** Sky light comes from the local up of each face. The bottom face is not dark at noon.
- **Navigation.** Commands, F3 and `/locate` use cube coordinates. Compasses and eyes of ender point across edges. The clock shows the local time of the face.
- **Structures.** Structures generate on all faces. Villages, ancient cities, trial chambers and mineshafts fold across an edge. Other structures move in from the edge, or they do not generate. Each world has 1 to 3 strongholds up to 2048 blocks across. Each stronghold has a portal room. On a small cube, a stronghold keeps only the parts that fit. Larger worlds get more, up to 128, as many for their area as the first vanilla ring has.
- **Core.** Caves go down to a hollow bedrock cube at the center. Its shell is 5 blocks thick. Budding bedrock on its edges and corners grows heavy cores, and a larger core has more of it on its edges. A lava sea fills only the middle of each bedrock face.
- **Space.** Above the build height, the world opens into space. Gravity decreases with distance and stops past the exosphere. In space, you float and see the whole planet. When you fly in creative or spectator mode in space, or float past the exosphere, the camera does not follow gravity. When you look past straight up or down, the view turns over, so you can look at the planet from any side.

### Solar system

- Customize opens the solar system first. It shows the sun and up to 8 planets in the order of their orbits. The slider sets how many planets the world has. New planets are added at the outer orbits.
- Select a planet to move it toward the sun or away from it, or to customize it. Each planet has its own size, layers, climate, biomes and seed.
- The home planet is the overworld. Players start on it, and its portals lead to the Nether. Set as Home makes another planet the home planet.
- The other planets are the levels `cubism:planet_1` and up. A data pack can also add a planet: a level whose generator has the `cubism:seam` noise settings and a `cubism` settings field. The optional `cubism_planet` field gives its orbit and seed.
- **Orbits.** The planets circle the sun in the plane of the sun's path, each orbit tilted by up to 7 degrees. Where two neighbor planets pass closest, their exospheres are 3000 blocks apart. A large planet needs a wide orbit, so it pushes the planets outside it far away: put the largest planets on the outer orbits. The planets move slowly along their orbits: the innermost planet goes around in 12 days, the outer ones take longer.
- **Sky.** Each planet shows the others where they are, lit by the sun. A far planet shows at least as a small disc. Like the moon, they are faint on the day sky and clear at night and in space.
- **Elytra in space.** A glide in space feels the pull of the planet, and its drag fades with the pull: past the exosphere you keep your speed. There a rocket pushes you along your look up to 80 blocks a second. Fire one while you look back to brake.
- **Flight.** Fly out of the exosphere toward a planet in the sky. When you are 256 blocks nearer to its exosphere than to the exosphere of your own planet, you move into its space, at the same place with the same speed and look. A planet is above the face that turns toward it at that time of day.

### Nether

- The Nether is a cube with a 128-block cave on each face, between a bedrock floor and a bedrock roof.
- The **Cube Nether** button on the Solar System screen turns this off. The world then has the vanilla Nether.
- A portal leads to the same face, at half the distance from the face center.
- Each face has vanilla Nether terrain and biomes. Caves continue across the edges.
- On sizes smaller than Dwarf Planet, the Nether keeps the size of the Dwarf Planet Nether.
- Each world has 1 to 3 fortresses and the same number of bastions, by size. Each fortress has a blaze spawner room. Worlds larger than 2048 blocks across also get the vanilla spread of them. Fortress corridors continue across an edge.

### Loot of a finite world

The overworld and the Nether are finite. Some structures are not sure to generate on a small cube, so 70 items can be missing from a world. The **Extra Item Sources** setting gives each of these items another source. The setting is on by default, and you can change it on the Customize screen.

- **Armor trims.** The armorer sells one trim at each of the levels 2 to 5.
- **Music discs.** A skeleton that kills a creeper can drop one of the newer discs.
- **Banner patterns.** The cartographer sells flow and guster.
- **Enchanted books.** The librarian sells Swift Sneak III and Wind Burst III.
- **Sea items.** The fisherman sells prismarine shards, prismarine crystals, sponge and the heart of the sea.
- **Wind items.** The weaponsmith sells wind charges. The breeze rod is a gift to the hero of the village.
- **Pottery sherds.** The mason gives a sherd to the hero of the village. The wandering trader sells one.
- **Wandering trader.** Each trader also sells an echo shard, and a sniffer egg or nautilus armor.

Trial keys, camels and the maps found in chests have no new source.

### Steadfast and Heavy Boots

The Steadfast effect keeps you on the face where you stand. Use it to mine near a diagonal or deep near the core without a change of face.

- **Change of face.** To go to another face, take off the boots or let the effect end.
- **No safety release.** If you walk off an edge with Steadfast, you fall past the side of the cube with no end.
- **Elytra.** The lock has no effect while you glide.
- **Forced face.** For map makers, the levels 1 to 6 of `/effect` force the down, up, north, south, west or east face.
- **Heavy Boots.** Make them at a smithing table from iron boots, a heavy upgrade template and a heavy core. While you wear them, you have Steadfast.
- **Heavy upgrade template.** An armorer of level 2 sells one. 7 diamonds, a template and a heavy core make 2 templates.
- **Potion of Steadfastness.** Brew it from an awkward potion and a shulker shell.

## Known limits

- A structure that folds across an edge loses the part in the corner past two edges. Strongholds, monuments and mansions do not cross an edge.
- The edge rounding stops at the surface. Underground, caves and lakes meet the diagonal in a straight line.
- The Nether edges have the smallest rounding at every setting. The Nether does not generate before the first player joins.
- Chunks are not culled across faces. On a small cube at a high view distance, the whole opposite face is sent.
- Entities and particles use the light of the face the camera is on.
- Of the shader packs, only Complementary Unbound r5.9.3 follows the shape of the cube.
- Maps are blank past the edge of a face.
- Sometimes a short strip of chunks near an edge does not show. Fly away and come back to load it again.
- Only the home planet is pre-generated.
- The terrain and the structures of a planet follow its own seed, but the features, such as trees and ores, follow the seed of the world.

## Later

- A tilt slider for each orbit on the Solar System screen.
- The End as a cube dimension, and more content in space.
- Distant Horizons support.
- Other mechanics that use the turn between faces, for example tripwire across an edge.
