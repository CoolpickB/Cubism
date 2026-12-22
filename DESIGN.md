# Cubism: design

## What the mod is

The overworld is one cube planet in empty space. Each of the six faces is a full Minecraft world. When you walk over an edge, you go onto the next face. The Nether is a smaller cube of the same type. The End is vanilla.

## Core model

Every system in the mod obeys these rules:

1. **Geometry.** The cube center is `(0, centerY, 0)`. The surface (sea level) is at Chebyshev distance `R` from the center. The Customize screen gives eleven sizes: Pocket Edition (7 chunks), Dwarf Planet (12), Tiny (24), Small (32), Medium (48), Large (80), Huge (128), Giant (256), Colossal (512), Absurd (4096) and Basically Infinite (62500, about 1,000,000 blocks). On the two smallest sizes, the terrain keeps its vanilla height. Pre-generation is available up to Huge. For a larger cube, Chunky can generate every face while you play. The edges of the surface are rounded by `edge_rounding`, which is experimental.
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
- **Layers.** On the Customize screen, the pickaxe opens a cut through the cube. Drag the rings to set where the deepslate starts and how deep the bedrock core is, down to 512 blocks. Right-click a ring to put it back at its default depth. A core deeper than 128 blocks makes new chunks generate slower. Deepslate, caves and ores follow these layers. Rivers, lakes and shallow seas keep their vanilla depth. Diamonds and redstone stay just above the core, and ores keep their vanilla density. The default layers are the vanilla layers. On sizes smaller than Tiny, the default core is 5 blocks across, and the deepslate starts halfway down to it.
- **Flat cube.** In the layer view, the Normal button changes to Flat. A flat cube has no hills, caves or features. Pick a block for the surface, for the top band down to the first ring, and for the lower band down to the core. Air makes a band hollow. Structures still generate. A face with its own set of biomes has only those biomes, with no oceans, rivers or beaches. The land setting has no effect. If Generate Structures is off, the structure list on the Customize screen is gray and has no effect.
- **Climate.** The climate can be even, or have cold poles at two opposite corners. You can also change the temperature, the humidity and the land. At the lowest land, the whole cube is sea. Click a face name on the preview to give that face its own set of biomes. Oceans, rivers, beaches and caves stay.
- **Presets.** The Presets button on the Customize screen saves the settings as a code that you can copy and share. A preset also holds the climate and the biomes of each face. The saved presets are in `config/cubism-presets.json`.
- **Light.** Sky light comes from the local up of each face. The bottom face is not dark at noon.
- **Navigation.** Commands, F3 and `/locate` use cube coordinates. Relative coordinates (`~`) follow the axes of the cube, the ones F3 shows, so `~ ~1 ~` is one block toward +Y on any face. `/fill`, `/clone`, `/fillbiome` and `/forceload` take boxes that cross edges. `/locate` finds the nearest structure over the surface, on any face. Compasses and eyes of ender point across edges. The clock shows the local time of the face.
- **World border.** The world border measures its square over the surface, the shortest way around the edges, so its lines cross edges and can reach around the cube. Each face draws the part of the border on it. Under the surface a block belongs to the face above it, so where a line meets an edge, the border also runs down the slope between the two faces at 45 degrees, to the core. Nothing can stand on that slope: it slides down. A flying player stops against it and goes down only when sneaking.
- **Structures.** Structures generate on all faces. Villages, ancient cities, trial chambers and mineshafts fold across an edge. Other structures move in from the edge, or they do not generate. Ancient cities and trial chambers rise, if they must, to stand 4 blocks over the lava sea of the core. Each world has 1 to 3 strongholds up to 2048 blocks across. Each stronghold has a portal room. On a small cube, a stronghold keeps only the parts that fit. Larger worlds get more, up to 128, as many for their area as the first vanilla ring has.
- **Core.** Caves go down to a hollow bedrock cube at the center. Its shell is 2 blocks of solid bedrock, with no loose bedrock over it. Budding bedrock grows heavy cores into air, still water, stone or netherrack. A core with a lava sea has it on all 8 corners, each with a heavy core already grown. A smaller core has it on 2 or 3 corners, and 1 or 2 of them have a grown heavy core. The edges have more of it on a wider core, and more for each block of edge on a very wide one: about 2 on the smallest core and about 17 on the default core of a Tiny cube. Each one moves up to 15 blocks along its edge into the open when it can, and otherwise waits in the rock. A lava sea fills only the middle of each bedrock face.
- **Space.** Above the build height, the world opens into space. Gravity decreases with distance and stops past the exosphere. In space, you float and see the whole planet. When you fly in creative or spectator mode in space, or float past the exosphere, the camera does not follow gravity. When you look past straight up or down, the view turns over, so you can look at the planet from any side.

### Nether

- The Nether is a cube with a 128-block cave on each face, between a bedrock floor and a bedrock roof.
- A portal leads to the same face, at half the distance from the face center.
- Each face has vanilla Nether terrain and biomes. Caves continue across the edges.
- The bedrock floor is smooth, with no loose bedrock over it, and has budding bedrock on its edges and corners by the same rule as the overworld core. It grows heavy cores into netherrack and other Nether stone too.
- On sizes smaller than Dwarf Planet, the Nether keeps the size of the Dwarf Planet Nether.
- Each world has 1 to 3 fortresses and the same number of bastions, by size. Each fortress has a blaze spawner room. Worlds larger than 2048 blocks across also get the vanilla spread of them. Fortress corridors continue across an edge. Pillars under a bridge that hangs past an edge bend onto the next face and stand on its ground.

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
- Without Sodium, or with a shader pack, every face and everything on it takes the light of the face the camera is on.
- Of the shader packs, only Complementary Unbound r5.10.1 follows the shape of the cube.
- Maps are blank past the edge of a face.
- Sometimes a short strip of chunks near an edge does not show. Fly away and come back to load it again.

## Later

- The End as a cube dimension, and more content in space.
- Other mechanics that use the turn between faces, for example tripwire across an edge.
