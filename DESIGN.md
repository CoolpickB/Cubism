# Cubism: design

## What the mod is

The overworld is one cube planet in empty space. Each of the six faces is a full Minecraft world. When you walk over an edge, you go onto the next face. The Nether is a smaller cube of the same type. The End is vanilla.

## Core model

Every system in the mod obeys these rules:

1. **Geometry.** The cube center is `(0, centerY, 0)`. The surface (sea level) is at Chebyshev distance `R` from the center. The Customize screen gives five sizes: Tiny (24 chunks), Small (32), Medium (48), Large (80) and Huge (128). The edges of the surface are rounded by `edge_rounding`, which is experimental.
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
- **Light.** Sky light comes from the local up of each face. The bottom face is not dark at noon.
- **Navigation.** Commands, F3 and `/locate` use cube coordinates. Compasses and eyes of ender point across edges. The clock shows the local time of the face.
- **Structures.** Structures generate on all faces. Villages, ancient cities, trial chambers and mineshafts fold across an edge. Other structures move in from the edge, or they do not generate. Each world has 1 to 3 strongholds, by size.
- **Core.** Caves go down to the bedrock cube at the center. Budding bedrock on its edges and corners grows heavy cores. A lava sea fills only the middle of each bedrock face.
- **Space.** Above the build height, the world opens into space. Attraction points along the nearest face's down, with cube-field strength approaching inverse-square falloff and no atmospheric cutoff. A separate gameplay air-density proxy tapers over 120 blocks beyond the exosphere. Ordinary living-entity air resistance uses the corresponding fractional power of each damping coefficient and becomes zero in vacuum. Ordinary player air steering fades with that density too; jump and sneak supply no swimming force in vacuum. Powered flight remains available. Body/camera orientation follows even a weak analytic field, retaining its previous up only at a genuine zero.

### Nether

- The Nether is a cube with a 128-block cave on each face, between a bedrock floor and a bedrock roof.
- A portal leads to the same face, at half the distance from the face center.
- Each face has vanilla Nether terrain and biomes. Caves continue across the edges.
- Each world has 1 to 3 fortresses and the same number of bastions, by size. Fortress corridors continue across an edge.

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

## Gravity verification

Strength and the continuous orientation reference follow the uniform-cube calculation in [Chappell et al., *The gravitational field of a cube*, “Gravitational field”](https://arxiv.org/abs/1206.3857). The applied force deliberately redirects that magnitude toward the supporting ground. Tests require zero sideways acceleration and straight falls from rest, while retaining the reference's smooth visual transitions.

### Gaze stabilization

`GravityView` retains a quaternion and angular velocity in cube axes. A critically damped spring follows only the up of the view target; gravity cannot prescribe yaw. At 20 ticks per second a sudden gravity change settles 95% in about half a second. `CubeFlight` carries only the stabilized change in incline along the viewing heading. A second spring follows the supporting face normal for screen leveling, with a nominal 1.3-second settling time and a 2.5-degree-per-tick projected-roll limit. Oblique handoffs can take longer: smoothing only the normal could still amplify into a fast screen rotation. The forward direction is interpolated directly, so removed sideways tilt cannot return between ticks. Mouse yaw follows this leveled reference and pitch follows screen right, with independent input axes and both interpolation endpoints updated immediately. Incline compensation is applied to automatic motion, rather than horizontal mouse input. Near-vertical views retain a stable screen heading, and pitch uses both horizontal and vertical direction components to retain precision. Teleports and new players reset both references; rendering only reads them, so frame rate cannot change the response.

Eye translation follows the actual body path and retains natural parallax. It is not forced onto a straight line around the cube or delayed behind the player. Rendering and interaction rays share the same collision-safe eye calculation, including crouch and cart interpolation. Buckets, boats and lily pads use the tick's crosshair eye; a bounded eye offset accompanies the matching vanilla item-use sequence so the server also sees crouch interpolation and eased release from an obstruction. The server checks collision and retains its own position, raycast and reach; absent or mismatched samples use the body-eye fallback. This is a restrained camera model inspired by gaze stabilization, not a biological simulation of the vestibular system. Elytra still preserves the pilot's chosen look, and Do a Barrel Roll retains control of its own orientation.

The rendered rotation is corrected from vanilla's actual quaternion to the precise interpolated look. Correcting an idealized vanilla look left float half-angle trigonometric error in the camera, particularly around a half turn, while targeting used the precise direction.

Item-targeting regressions compare the actual shared bucket/boat/lily-pad ray with the rendered camera for all three fluid modes. Real bucket uses during crouching and obstruction release must place water in the camera-selected block on the server, with fixtures that make the old eye select a different block on two storage faces. `item-targeting.csv` records those placements.

Avatar regressions inspect the skin matrix actually submitted by the renderer, including model scale, head and leg animation. Standing feet must stay at ground level at face centers, edges and corners on all six faces, in rear and front third-person views. Head direction must match the precise targeting direction at three render fractions; head lag must not change torso facing. Walking, crouching, jumping, powered flight and seam handoffs also exercise the renderer. Ridge, grounded-corner and powered-flight crossings compare model up and torso heading in common cube axes at five render fractions, including upward looks and mouse turns, and the grounded corner must settle upright again. `avatar-model.csv` records alignment and head-direction errors; `avatar-seam-*.csv` records continuity.

`./gradlew test` checks the analytic reference against independent volume integration, its boundary limits and symmetry, edge/corner strengths, straight-down forces on all six faces of both cube dimensions, all face-coordinate transforms, the space handoff, continuous strength through the atmosphere-to-vacuum transition, jump/contact behavior, and gaze damping, convergence and idle stability.

`./gradlew runClientGameTest` opens a development client and creates a disposable cube world. It checks jumps, client/server eye agreement, flight-frame gravity, a collision-enabled walk over a ridge, and camera continuity through crossings in both directions and around a corner. Ground-contact regressions cover stopping after uphill/downhill walking, jump landings, impulses and a ridge crossing, plus staying still on ice, sliding after an intentional impulse and stopping when traction returns. A grounded corner fixture tests standing, walking, landing and handoffs on all three adjoining faces with gravity and collision enabled. It also checks jolt stabilization, settling without drift, immediate mouse input, and the actual camera and interaction rays at five fractions of a tick. Renderer variants use `-Pcubism.testRenderer=sodium`, `iris` or `voxy`. Screenshots are written into `build/run/clientGameTest/screenshots`; `camera-ridge.csv` records position, gaze, body up and view up during the walk.

Airborne regressions trace complete stationary jumps, running jumps and drops from rest at a face center, edge and corner, plus momentum-carrying falls across edge and corner seams. Every collision-free tick is compared with independently integrated cube-field strength directed along ground down, plus drag in common cube-world coordinates, including takeoff and the apex. The tick's force uses the face in which travel ran, before the subsequent storage handoff. The force oracle does not reuse the production field or its coordinate-conversion helpers. Stationary jumps and drops must acquire no sideways displacement. The camera eye is checked against the interpolated physical trajectory at five fractions of each airborne tick. `airborne-motion.csv` records body position, velocity, gravity, input, camera eye, gaze, view up, storage face, contact state and integration errors through touchdown.

Powered-flight regressions use real rise/descend input at centers, edges and corners on all six faces in creative and spectator modes, cycling all three camera views and turning the mouse during flight. They check ground-relative acceleration, braking, flight-to-fall and fall-to-flight momentum, independently predicted falling forces, and zero sideways drift during vertical falls on every face. Edge/corner crossings are replayed with different mouse input to require identical physical trajectories; repeated frame conversions must conserve momentum. Vacuum drops above different sides of the planet retain gravity and acquire neither drag nor a swimming/steering force from ordinary movement keys. `flight-motion.csv` records the trajectories and integration errors.

Elytra regressions check that entering and leaving the physics frame preserves the pilot's actual look and momentum for oblique headings and rising/falling pitches at centers, edges and corners on every face. Real `Player.travel` calls must match an independent vector calculation of vanilla lift, dive conversion, steering and drag with ground-normal gravity. `elytra-steering.csv` records direction and velocity errors.

Legacy minecart regressions run the injected rail movement uphill and downhill on all four ascending rail shapes, at centers, edges and corners on all six faces, plus a vanilla-dimension control. They require both the initial slide and the additional height-change term after drag. `minecart-slopes.csv` records expected and actual speeds.

Obstacle regressions exercise one-block jumps uphill, downhill and across the slope, walking and sprinting, at a face center, edge and corner in first- and third-person views. Slabs and stairs must remain walkable; tall walls and low ceilings must still block the player. The test invokes the avatar renderer's `setupRotations` and checks synthetic collision-center and eye-height markers against the upright supporting frame at three fractions of a tick. The submitted skin is checked separately by the avatar regressions, and the rendered camera eye by the camera and airborne regressions. `obstacle-motion.csv` records the complete approaches, jumps and collision results.

Pitch-only regressions measure the actual camera's horizontal screen axis against the supporting block plane on all six faces, in first-person and both third-person views. Full mouse turns, near-vertical looks, strafing, jumps and landings must stay level, with immediate input and consistent targeting. Mouse regressions require horizontal input to preserve pitch and vertical input to preserve heading, including small movements, diagonal reversals, equivalent input split across frames, zero input and reversing away from pitch limits. `pitch-only-view.csv` records the results; the obstacle cases also check sideways leveling throughout their approaches and jumps.
