# Cubism: design

## What the mod is

The overworld is one cube planet in empty space. Each of the six faces is a full Minecraft world. When you walk over an edge, you go onto the next face. The Nether is a smaller cube of the same type. The End is vanilla.

## Core model

Every system in the mod obeys these rules:

1. **Geometry.** The cube center is `(0, centerY, 0)`. The surface (sea level) is at Chebyshev distance `R` from the center. The Customize screen gives ten sizes: Pocket Edition (7 chunks), Dwarf Planet (12), Tiny (24), Small (32), Medium (48), Large (80), Huge (128), Colossal (512), Absurd (4096) and Basically Infinite (62500, about 1,000,000 blocks). On the two smallest sizes, the terrain keeps its vanilla height. Pre-generation is available up to Huge. The edges of the surface are rounded by `edge_rounding`, which is experimental.
2. **Storage.** Each face is stored upright in its own region along +X, as the pyramid wedge `max(|x|, |z|) <= y - centerY`. Thus each face is a vanilla world in which the local up is world up. `SeamLayout` changes storage positions to cube positions and back.
3. **Seams.** The diagonal between two wedges is a seam. Rendering, light, block updates and entity tracking cross a seam with a 90 degree turn. A block next to a seam reads the turned blocks across it. A block that cannot turn reads as air from the other face.
4. **Worldgen stays in the wedge.** The mod refuses writes outside the wedge of a face. A feature or a structure that the diagonal cuts is whole or not placed.
5. **Gravity.** `CuboidGravity` computes the Newtonian field of an ideal uniform-density solid cube. Movement uses its full magnitude along the supporting face's down, without any sideways/inward pull. In space, down belongs to the nearest cube face, with ties resolved Y, X, Z. Face-center surface gravity is normalized to vanilla strength for every planet size. An edge midpoint has about 84.5% of that strength, and a corner about 64.7%. The analytic field remains a separate, continuous eye/camera and free-flight orientation reference. Terrain rounding does not change the strength or that reference.
6. **Crossing.** When the center of an entity is 1 block past the diagonal, the entity moves into the region of the next face. Its position, velocity and look turn with the same rigid motion as the seam rendering, so the view does not jump.
7. **Camera.** The smooth analytic reference positions the eye about the collision center; gaze follows only its forward/backward incline, using a damped reference in cube-world coordinates. The screen levels sideways against the supporting cube face, with a separate, slower reference softening diagonal edge and corner transitions. Mouse input is immediate and turns in the leveled frame. The fixed terrain appears uphill toward an edge, crests at the ridge, then falls away downhill on the next face. A storage handoff transforms position, look and interpolation history together; the coordinate change itself adds no visual turn. **Edge Camera Tilt** off is a reduced-tilt accessibility override: on foot its pitch target stays upright until the last 2 blocks before a seam. Eye placement and movement gravity are independent of that preference.
8. **Server authority.** The server crosses all entities other than players. A player crosses on its own client, and the server follows with the next movement. The server crosses a player only 4 blocks past the diagonal.
9. **New entities.** A new entity starts in the wedge where it spawns and receives the same ground-normal gravity as nearby bodies.

## Features

### Overworld

- **Movement.** Living entities, items, XP orbs, arrows and falling blocks receive gravity normal to their supporting face. Grounded jumps push away from that face; ordinary movement keeps the view heading projected onto it during a jump too. Air steering uses ordinary input scaled by air density. Falls from rest stay vertically above the same point on a face, including near edges and corners. Intentional sideways momentum decays through ordinary friction/drag rather than being erased. A face crossing changes the direction of subsequent acceleration and carries existing velocity through the rigid storage transform. Elytra keeps its smooth flight reference while its gravity force uses ground down; flight yaw and pitch come from the same transformed look, independently of screen leveling. Minecraft's block friction slows movement and knockback to rest; ice retains a deliberate impulse but no longer starts a gravity-driven sideways slide. Minecarts project ground-normal gravity along rails with both physics variants, and cross the gap between rails at an edge. Legacy carts retain both vanilla's initial slope impulse and its height-change acceleration, scaled to the local gravity strength.
- **Powered flight.** Creative and spectator ascent/descent follow the local ground normal. Input, travel and braking share a separate control reference stored in cube axes, with a critically damped response of 0.35 per tick to soften face changes. It follows the smooth free-flight reference in space. This reference is independent of the camera's look-dependent roll limiter. Vanilla already suppresses gravity in powered flight; no additional counter-gravity is applied. Ordinary airborne steering explicitly excludes powered flight and elytra. Enabling/disabling flight preserves velocity, and changing storage coordinates supplies no impulse. The powered-flight avatar follows the control reference; eye placement retains its continuous analytic reference.
- **Ballistic motion.** A grounded jump uses vanilla's contact impulse normal to the supporting collision face. Tilting that impulse into an uphill obstacle blocked the player before its feet cleared the obstacle. Ground-tangent momentum carries into the jump rather than consuming its lift; the sprint boost follows the supporting ground and adds no downward push. The downward contact probe left after a grounded tick is replaced by the launch speed. On the takeoff tick, block friction acts in the supporting plane before gravity-relative air drag; combining them in the tilted frame converted jump lift into forward motion. In open air, velocity changes through gravity, drag and input rather than storage-axis small-speed cutoffs: snapping a component near a jump apex or during a falling seam crossing introduced a sideways kick. Grounded friction still brings the player fully to rest.
- **Player body.** The rendered avatar settles upright to its supporting face while standing, walking and making ordinary jumps, so its feet remain on the ground near edges and corners. It shares powered flight's retained ground reference: a seam handoff turns the skin smoothly about the collision center, then releases the temporary tilt on the new face. In space that reference follows free-flight up; gliding uses the analytic free-flight frame directly. The torso keeps a stable screen heading with vanilla's yaw lag applied about model up. Projecting a storage-horizontal torso lost its vertical component at a crossing and could flip its facing. Head direction uses the precise interpolated look, continuing its pitch over a viewing pole rather than flipping the torso. The camera retains its independently stabilized gaze and collision-safe eye placement.
- **Blocks.** Blocks act as in vanilla on each face. Water, lava, sand and gravel flow and fall in the local frame. Blocks that cannot turn 90 degrees (repeaters, dust, slabs, stairs and more) read as air from the other face.
- **Edge contacts.** Near an edge, you can stand on the side of a block from the next face. That block gives its step sound and particles. Slime, honey, ice, soul sand, magma, hay and some other blocks act on you from any side: slime bounces you, and ice is slippery. Other blocks act only from their top, so the side of a bed does not bounce you.
- **Edge redstone.** Redstone dust, repeaters, comparators and observers work across an edge. Dust on two faces joins under the edge block, as it does when it climbs a block. Hoppers move items into containers on the next face, through the turned side. A comparator reads a container or an item frame on the next face. Powered rails pass power over an edge, and sculk sensors hear vibrations from the next face. A piston does not push into a block of the next face that cannot turn, such as stairs.
- **Terrain.** Terrain continues across edges with no cliffs or gaps. Heights, biomes, caves, ores and decoration follow the vanilla rules.
- **Layers.** On the Customize screen, the pickaxe opens a cut through the cube. Drag the rings to set where the deepslate starts and how deep the bedrock core is, down to 512 blocks. A core deeper than 191 blocks makes new chunks generate slower. Deepslate, caves and ores follow these layers. Rivers, lakes and shallow seas keep their vanilla depth. Diamonds and redstone stay just above the core, and ores keep their vanilla density. The default layers are the vanilla layers. On sizes smaller than Tiny, the default layers are thinner, in proportion to the size.
- **Flat cube.** In the layer view, the Normal button changes to Flat. A flat cube has no hills, caves or features. Pick a block for the surface, for the top band down to the first ring, and for the lower band down to the core. Air makes a band hollow. Structures still generate. A face with its own set of biomes has only those biomes, with no oceans, rivers or beaches. The land setting has no effect. If Generate Structures is off, the structure list on the Customize screen is gray and has no effect.
- **Climate.** The climate can be even, or have cold poles at two opposite corners. You can also change the temperature, the humidity and the land. At the lowest land, the whole cube is sea. Click a face name on the preview to give that face its own set of biomes. Oceans, rivers, beaches and caves stay.
- **Presets.** The Presets button on the Customize screen saves the settings as a code that you can copy and share. A preset also holds the climate and the biomes of each face. The saved presets are in `config/cubism-presets.json`.
- **Light.** Sky light comes from the local up of each face. The bottom face is not dark at noon.
- **Navigation.** Commands, F3 and `/locate` use cube coordinates. Compasses and eyes of ender point across edges. The clock shows the local time of the face.
- **Structures.** Structures generate on all faces. Villages, ancient cities, trial chambers and mineshafts fold across an edge. Other structures move in from the edge, or they do not generate. Each world has 1 to 3 strongholds up to 2048 blocks across. Each stronghold has a portal room. On a small cube, a stronghold keeps only the parts that fit. Larger worlds get more, up to 128, as many for their area as the first vanilla ring has.
- **Core.** Caves go down to a hollow bedrock cube at the center. Its shell is 5 blocks thick. Budding bedrock on its edges and corners grows heavy cores, and a larger core has more of it on its edges. A lava sea fills only the middle of each bedrock face.
- **Space.** Above the build height, the world opens into space. Attraction points along the nearest face's down, with cube-field strength approaching inverse-square falloff and no atmospheric cutoff. A separate gameplay air-density proxy tapers over 120 blocks beyond the exosphere. Ordinary living-entity air resistance and air steering fade to zero in vacuum; jump and sneak supply no swimming force there. Powered flight remains available. When you fly in creative or spectator mode in space, or float past the exosphere, the camera is independent of gravity. Looking past straight up or down turns the view over, so you can look at the planet from any side. Returning to a face smoothly levels the screen while preserving your chosen look. Movement and eye placement retain their own gravity references.

### Nether

- The Nether is a cube with a 128-block cave on each face, between a bedrock floor and a bedrock roof.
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

- Gravity strength and the orientation reference model a uniform solid cube, not individual blocks, caves or the Nether's hollow shell. The applied ground-normal force is a gameplay choice, not the Newtonian vector field. Face-center strength is calibrated to Minecraft rather than a fixed material density across planet sizes. Collision boxes, block/fluid simulation and AI navigation use the upright storage face. Air steering, powered flight, the atmosphere envelope and vanilla-derived directional drag are gameplay approximations.
- A structure that folds across an edge loses the part in the corner past two edges. Strongholds, monuments and mansions do not cross an edge.
- The edge rounding stops at the surface. Underground, caves and lakes meet the diagonal in a straight line.
- The Nether edges have the smallest rounding at every setting. The Nether does not generate before the first player joins.
- Chunks are not culled across faces. On a small cube at a high view distance, the whole opposite face is sent.
- Entities and particles use the light of the face the camera is on.
- Of the shader packs, only Complementary Unbound r5.9.3 follows the shape of the cube.
- Maps are blank past the edge of a face.
- Sometimes a short strip of chunks near an edge does not show. Fly away and come back to load it again.

## Later

- The End as a cube dimension, and more content in space.
- Distant Horizons support.
- Other mechanics that use the turn between faces, for example tripwire across an edge.
