package dev.cubism.test;

import dev.cubism.CubismMod;
import dev.cubism.client.ClientConfig;
import dev.cubism.client.CubeFlight;
import dev.cubism.client.render.SeamRenderer;
import dev.cubism.cube.SeamLayout;
import dev.cubism.gravity.GravityMotion;
import dev.cubism.gravity.GravityLock;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.worldgen.CubeSettings;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Locale;

/** Tests the injected camera and physics in a real client, including the server following a client-side crossing. */
public final class GravityClientTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		context.runOnClient(client -> {
			ClientConfig.setEdgeCameraTilt(true);
			client.options.renderDistance().set(4);
		});
		try (TestSingleplayerContext world = context.worldBuilder().adjustSettings(settings -> {
			settings.setWorldType(settings.getNormalPresetList().stream()
				.filter(type -> type.preset() != null && type.preset().is(CubismMod.CUBE_PRESET)).findFirst().orElseThrow());
			settings.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
			settings.setSeed("12345");
			CubeSettings.Holder generator = (CubeSettings.Holder) settings.getSettings().selectedDimensions().overworld();
			generator.cubism$setSettings(CubeSettings.DEFAULT.withEdgeRounding(2).withPregen(CubeSettings.Pregen.OFF));
		}).create()) {
			world.getConnection().waitForChunksDownload();
			context.waitFor(client -> client.level != null && SeamLayout.of(client.level) != null);
			MinecartSlopeClientTest.run(world);
			ElytraClientTest.run(context, world);
			AvatarModelClientTest.run(context, world);
			ItemTargetingClientTest.run(context, world);
			GroundedCornerTest.run(context, world);
			FlightMotionTest.run(context, world);
			PitchOnlyClientTest.run(context, world);
			ObstacleClientTest.run(context, world);
			AirborneMotionTest.run(context, world);
			testGroundAndJump(context, world);
			testWalkingRidge(context, world);
			testCrossing(context, world);
			testCorner(context, world);
		}
	}

	private static void testGroundAndJump(ClientGameTestContext context, TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			var player = server.getPlayerList().getPlayers().getFirst();
			var level = player.level();
			SeamLayout layout = SeamLayout.of(level);
			int x = layout.radius / 2;
			int y = 110;
			for (BlockPos pos : BlockPos.betweenClosed(x - 12, y - 1, -8, x + 12, y + 5, 8)) {
				level.setBlock(pos, pos.getY() == y - 1 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
			}
			Vec3 down = layout.gravity.directionAt(x + 0.5, y + player.getBbHeight() / 2.0, 0.5);
			float pitch = (float) Math.toDegrees(Math.atan2(-down.x, -down.y));
			player.setGameMode(GameType.CREATIVE);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
			player.connection.teleport(x + 0.5, y, 0.5, -90.0F, pitch);
		});
		world.getConnection().waitForClientboundPackets();
		context.waitTicks(30);
		for (boolean forward : new boolean[] {true, false}) {
			Vec3 start = context.computeOnClient(client -> client.player.position());
			context.getInput().holdKey(options -> forward ? options.keyUp : options.keyDown);
			try {
				context.waitTicks(12);
			} finally {
				context.getInput().releaseKey(options -> forward ? options.keyUp : options.keyDown);
			}
			check(context.computeOnClient(client -> client.player.position().distanceTo(start)) > 0.5,
				"The stop test never walked across the platform");
			checkComesToRest(context, "After releasing " + (forward ? "uphill" : "downhill") + " movement on stone");
		}
		context.runOnClient(client -> {
			var player = client.player;
			check(player != null && player.onGround(), "Player did not settle on the test platform");
			Vec3 pull = GravityMotion.pull(player);
			check(pull != null && pull.y < 0 && pull.horizontalDistance() == 0,
				"Gravity must pull straight toward the supporting ground");
			check(GravityMotion.supported(player, pull, new Vec3(0.3, 0.2, 0)).distanceTo(pull) < 1.0E-8,
				"Ground grip must release an upward launch before onGround clears");
			Vec3 up = GravityMotion.down(player, player.getBoundingBox().getCenter()).reverse();
			var shownUp = CubeFlight.bodyFrame(player, 1.0F).transform(new org.joml.Vector3f(0, 1, 0));
			check(new Vec3(shownUp.x, shownUp.y, shownUp.z).distanceTo(up) < 1.0E-5, "Eye up disagrees with the smooth orientation reference");
			Vec3 vanillaEye = player.getEyePosition();
			for (boolean tilt : new boolean[] {true, false}) {
				ClientConfig.setEdgeCameraTilt(tilt);
				check(CubeFlight.eyePosition(player, 1.0F, vanillaEye).distanceTo(SeamCrossing.shownEye(player, vanillaEye)) < 1.0E-5,
					"Client and server eye calculations disagree with tilt=" + tilt);
			}
			ClientConfig.setEdgeCameraTilt(true);
			player.addEffect(new MobEffectInstance(GravityLock.STEADFAST, 100));
			check(CubeFlight.eyePosition(player, 1.0F, vanillaEye).distanceTo(vanillaEye) < 1.0E-5,
				"Steadfast eye orientation must agree with server interactions immediately");
			player.removeEffect(GravityLock.STEADFAST);
			player.setDeltaMovement(Vec3.ZERO);
			player.jumpFromGround();
			Vec3 jump = player.getDeltaMovement();
			check(jump.y > 0.4 && jump.horizontalDistance() < 1.0E-5, "Grounded jump did not push away from its supporting face");
			player.setDeltaMovement(Vec3.ZERO);
			player.setSprinting(true);
			player.jumpFromGround();
			Vec3 sprint = player.getDeltaMovement();
			check(Math.abs(sprint.y - jump.y) < 1.0E-5 && sprint.subtract(jump).horizontalDistance() > 0.19,
				"Sprint impulse must follow the supporting ground without consuming jump clearance");
			player.setSprinting(false);
		});
		context.waitTicks(25);
		context.waitFor(client -> client.player.onGround(), 40);
		checkComesToRest(context, "After landing a sprint jump");
		testMomentumAndIce(context, world);
		world.getConnection().waitForChunksRender();
		context.takeScreenshot("gravity-ground");
	}

	/** Grounded movement must actually stop and remain stopped, rather than maintain a gravity-driven drift. */
	static void checkComesToRest(ClientGameTestContext context, String reason) {
		context.waitTicks(20);
		Vec3 stopped = context.computeOnClient(client -> {
			check(client.player.onGround(), reason + ": player lost ground contact");
			check(client.player.getDeltaMovement().horizontalDistance() < 1.0E-4,
				reason + ": still sliding at " + client.player.getDeltaMovement());
			return client.player.position();
		});
		context.waitTicks(40);
		context.runOnClient(client -> {
			check(client.player.onGround(), reason + ": player did not stay grounded");
			check(client.player.position().distanceTo(stopped) < 1.0E-4,
				reason + ": drifted " + client.player.position().distanceTo(stopped) + " blocks while idle");
		});
	}

	private static void testMomentumAndIce(ClientGameTestContext context, TestSingleplayerContext world) {
		Vec3 before = context.computeOnClient(client -> {
			var player = client.player;
			player.setDeltaMovement(new Vec3(-0.35, player.getDeltaMovement().y, 0));
			return player.position();
		});
		context.waitTick();
		context.runOnClient(client -> check(before.x - client.player.getX() > 0.15,
			"Ground braking erased an impulse instead of slowing it"));
		checkComesToRest(context, "After a grounded impulse");
		setPlatform(context, world, Blocks.ICE);
		Vec3 idle = context.computeOnClient(client -> client.player.position());
		context.waitTicks(12);
		context.runOnClient(client -> {
			check(client.player.position().distanceTo(idle) < 1.0E-4, "Gravity started a sideways slide on ice");
			client.player.setDeltaMovement(new Vec3(-0.2, client.player.getDeltaMovement().y, 0));
		});
		Vec3 iceStart = context.computeOnClient(client -> client.player.position());
		context.waitTicks(12);
		context.runOnClient(client -> {
			check(client.player.onGround(), "Player left the ice platform");
			check(iceStart.x - client.player.getX() > 0.1 && client.player.getDeltaMovement().x < -0.02,
				"Removing sideways gravity also erased intentional momentum on ice");
		});
		setPlatform(context, world, Blocks.STONE);
		checkComesToRest(context, "After regaining traction from ice");
	}

	private static void setPlatform(ClientGameTestContext context, TestSingleplayerContext world, net.minecraft.world.level.block.Block block) {
		world.getServer().runOnServer(server -> {
			var level = server.overworld();
			int x = SeamLayout.of(level).radius / 2;
			for (BlockPos pos : BlockPos.betweenClosed(x - 12, 109, -8, x + 12, 109, 8)) {
				level.setBlock(pos, block.defaultBlockState(), 3);
			}
		});
		world.getConnection().waitForClientboundPackets();
		context.waitTick();
	}

	/** A real walk around a sharp, fixed two-face ridge, with collision and ordinary movement input enabled. */
	private static void testWalkingRidge(ClientGameTestContext context, TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			var player = server.getPlayerList().getPlayers().getFirst();
			var level = player.level();
			SeamLayout layout = SeamLayout.of(level);
			int h = layout.radius + 48;
			int[] storage = new int[3];
			for (BlockPos cube : BlockPos.betweenClosed(h - 16, h - 16, -4, h + 8, h + 8, 4)) {
				int y = cube.getY() + layout.centerY;
				int face = layout.ownerFace(cube.getX(), y, cube.getZ());
				layout.toStorage(face, cube.getX(), y, cube.getZ(), storage);
				level.setBlock(new BlockPos(storage[0], storage[1], storage[2]),
					cube.getX() <= h && cube.getY() <= h ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
			}
			Vec3 down = layout.gravity.directionAt(h - 6.5, layout.centerY + h + 1.0 + player.getBbHeight() / 2.0, 0.5);
			player.connection.teleport(h - 6.5, layout.centerY + h + 1.0, 0.5, -90.0F,
				(float) Math.toDegrees(Math.atan2(-down.x, -down.y)) + 20.0F);
		});
		world.getConnection().waitForClientboundPackets();
		context.waitTicks(30);
		context.runOnClient(GravityClientTest::checkCameraAim);
		testEyeClearance(context, world);
		world.getConnection().waitForChunksRender();
		context.takeScreenshot("ridge-uphill");
		Pose previous = context.computeOnClient(GravityClientTest::pose);
		var trace = new ArrayList<String>();
		trace.add("tick,face,x,y,z,look_x,look_y,look_z,body_up_x,body_up_y,body_up_z,view_up_x,view_up_y,view_up_z");
		boolean crossed = false;
		boolean departed = false;
		var model = new AvatarModelClientTest.Continuity("ridge");
		context.runOnClient(model::check);
		context.getInput().holdKey(options -> options.keyUp);
		try {
			for (int tick = 0; tick < 180; tick++) {
				context.waitTick();
				Pose now = context.computeOnClient(GravityClientTest::pose);
				context.runOnClient(GravityClientTest::checkCameraAim);
				context.runOnClient(model::check);
				trace.add(context.computeOnClient(GravityClientTest::tracePose));
				double angle = Math.toDegrees(2.0 * Math.acos(Math.clamp(Math.abs(previous.rotation.dot(now.rotation)), 0.0, 1.0)));
				check(angle < 3.0, "Walking camera jumped " + angle + " degrees at " + previous.face + " -> " + now.face);
				check(previous.position.distanceTo(now.position) < 2.0, "Walking eye jumped at the ridge");
				if (previous.face != now.face) {
					crossed = true;
					context.takeScreenshot("ridge-crest");
				}
				if (now.face == 1 && context.computeOnClient(client -> {
					SeamLayout layout = SeamLayout.of(client.level);
					Vec3 center = client.player.getBoundingBox().getCenter();
					return layout.cubeOffset(1, center.x, center.y, center.z).y < layout.radius + 44.0;
				})) {
					departed = true;
					break;
				}
				previous = now;
			}
		} finally {
			context.getInput().releaseKey(options -> options.keyUp);
			model.write();
			try {
				Files.write(net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("camera-ridge.csv"), trace);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
		check(crossed && departed, "Walking did not crest the ridge and reach the next face");
		context.waitFor(client -> client.player.onGround(), 40);
		checkComesToRest(context, "After walking over the ridge");
		context.takeScreenshot("ridge-downhill");
	}

	private static void testCrossing(ClientGameTestContext context, TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			var player = server.getPlayerList().getPlayers().getFirst();
			SeamLayout layout = SeamLayout.of(player.level());
			double height = layout.radius + 64.0;
			player.setGameMode(GameType.CREATIVE);
			player.setNoGravity(true);
			player.noPhysics = true;
			player.getAbilities().flying = true;
			player.onUpdateAbilities();
			player.connection.teleport(height - 4.0 + 0.5, layout.centerY + height + 0.5 - player.getBbHeight() / 2.0, 0.5, -90.0F, 45.0F);
		});
		world.getConnection().waitForClientboundPackets();
		context.runOnClient(client -> {
			client.player.noPhysics = true;
			client.player.setNoGravity(true);
			client.player.setDeltaMovement(Vec3.ZERO);
		});
		context.waitTicks(30);
		testStabilization(context);
		context.runOnClient(client -> {
			var player = client.player;
			Vec3 expected = GravityMotion.pull(player);
			Quaternionf frame = CubeFlight.frame(player, 1.0F);
			check(CubeFlight.enterFrame(player), "The flight frame was not entered");
			try {
				Vec3 pull = GravityMotion.pull(player);
				check(CubeFlight.fromFrame(frame, pull).distanceTo(expected) < 1.0E-6,
					"Flight applied gravity in the wrong coordinate frame");
			} finally {
				CubeFlight.leaveFrame(player);
			}
		});
		for (double sign : new double[] {1.0, -1.0}) {
			Pose previous = context.computeOnClient(GravityClientTest::pose);
			var model = new AvatarModelClientTest.Continuity("powered-" + sign);
			context.runOnClient(model::check);
			int crossings = 0;
			for (int tick = 0; tick < 24; tick++) {
				context.runOnClient(client -> {
					SeamLayout layout = SeamLayout.of(client.level);
					int face = layout.regionAt(client.player.getBlockX(), client.player.getBlockZ());
					int[] r = layout.rotation(face);
					Vec3 cube = new Vec3(sign * 0.35, -sign * 0.35, 0.0);
					client.player.setDeltaMovement(new Vec3(r[0] * cube.x + r[3] * cube.y, r[1] * cube.x + r[4] * cube.y, r[2] * cube.x + r[5] * cube.y));
				});
				context.waitTick();
				Pose now = context.computeOnClient(GravityClientTest::pose);
				context.runOnClient(GravityClientTest::checkCameraAim);
				context.runOnClient(model::check);
				double angle = Math.toDegrees(2.0 * Math.acos(Math.clamp(Math.abs(previous.rotation.dot(now.rotation)), 0.0, 1.0)));
				check(angle < 2.0, "Camera jumped " + angle + " degrees at face " + previous.face + " -> " + now.face);
				check(previous.position.distanceTo(now.position) < 3.0, "Camera eye jumped at a seam");
				if (previous.face != now.face) {
					crossings++;
				}
				previous = now;
			}
			check(crossings > 0, "The test never crossed a face");
			model.write();
			context.runOnClient(client -> client.player.setDeltaMovement(Vec3.ZERO));
			context.waitTicks(4);
		}
		world.getConnection().waitForServerboundPackets();
		world.getServer().runOnServer(server -> {
			var player = server.getPlayerList().getPlayers().getFirst();
			SeamLayout layout = SeamLayout.of(player.level());
			check(layout.regionAt(player.getBlockX(), player.getBlockZ()) == 0, "Server did not follow the return crossing");
		});
		context.takeScreenshot("gravity-crossing");
	}

	private static void testEyeClearance(ClientGameTestContext context, TestSingleplayerContext world) {
		BlockPos wall = context.computeOnClient(client -> client.player.blockPosition().offset(1, 1, 0));
		world.getServer().runOnServer(server -> server.overworld().setBlock(wall, Blocks.STONE.defaultBlockState(), 3));
		world.getConnection().waitForClientboundPackets();
		context.waitTick();
		context.runOnClient(client -> {
			checkCameraAim(client);
			client.gameRenderer.mainCamera().update(DeltaTracker.ONE);
			check(client.gameRenderer.mainCamera().position().x <= wall.getX() - 0.21,
				"The tilted camera entered the wall's near-plane margin");
			ItemTargetingClientTest.checkRay(client);
		});
		context.getInput().holdKey(options -> options.keyShift);
		try {
			for (int tick = 0; tick < 4; tick++) {
				context.waitTick();
				context.runOnClient(client -> {
					checkCameraAim(client);
					ItemTargetingClientTest.checkRay(client);
				});
			}
		} finally {
			context.getInput().releaseKey(options -> options.keyShift);
		}
		world.getServer().runOnServer(server -> server.overworld().setBlock(wall, Blocks.AIR.defaultBlockState(), 3));
		world.getConnection().waitForClientboundPackets();
		for (int tick = 0; tick < 12; tick++) {
			context.waitTick();
			context.runOnClient(client -> {
				checkCameraAim(client);
				ItemTargetingClientTest.checkRay(client);
			});
		}
	}

	/** A short positional jolt changes gravity immediately, but the gaze follows gently and then becomes still. */
	private static void testStabilization(ClientGameTestContext context) {
		Vector3f before = context.computeOnClient(client -> CubeFlight.viewFrame(client.player, 1).transform(new Vector3f(0, 1, 0)));
		context.runOnClient(client -> {
			var player = client.player;
			player.setPos(player.position().add(0, 4, 0));
			player.setDeltaMovement(Vec3.ZERO);
		});
		context.waitTick();
		context.runOnClient(client -> {
			var player = client.player;
			Vector3f physical = CubeFlight.bodyFrame(player, 1).transform(new Vector3f(0, 1, 0));
			Vector3f shown = CubeFlight.viewFrame(player, 1).transform(new Vector3f(0, 1, 0));
			check(physical.distance(before) > 0.005F, "The jolt did not change physical up");
			check(shown.distance(before) < physical.distance(before) * 0.3F,
				"Gaze followed an entire body jolt instead of stabilizing it");
			checkCameraAim(client);
		});
		context.waitTicks(40);
		Vec3 settled = context.computeOnClient(client -> {
			var player = client.player;
			Vector3f physical = CubeFlight.bodyFrame(player, 1).transform(new Vector3f(0, 1, 0));
			Vector3f shown = CubeFlight.viewFrame(player, 1).transform(new Vector3f(0, 1, 0));
			check(shown.distance(physical) < 1.0E-5, "Gaze did not settle toward local up");
			return player.getLookAngle();
		});
		context.waitTicks(40);
		context.runOnClient(client -> {
			var player = client.player;
			check(player.getLookAngle().distanceTo(settled) < 1.0E-5, "Standing still caused gaze drift");
			Vec3 oldLook = CubeFlight.viewLook(player, 0, player.getViewVector(0));
			player.turn(60, 0);
			Vec3 turned = CubeFlight.viewLook(player, 1, player.getLookAngle());
			check(turned.distanceTo(oldLook) > 0.1, "Mouse yaw did not reach the gaze immediately");
			for (float partial : new float[] {0, 0.25F, 0.5F, 0.75F, 1}) {
				check(CubeFlight.viewLook(player, partial, player.getViewVector(partial)).distanceTo(turned) < 1.0E-5,
					"Mouse input was delayed by camera interpolation");
			}
			for (int i = 0; i < 100; i++) {
				player.turn(0, 0);
			}
			check(CubeFlight.viewLook(player, 1, player.getLookAngle()).distanceTo(turned) < 1.0E-6, "Zero mouse input caused drift");
			player.turn(-60, 0);
			checkCameraAim(client);
		});
	}

	/** Two different face handoffs near a corner must not add pitch, roll or a targeting error. */
	private static void testCorner(ClientGameTestContext context, TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			var player = server.getPlayerList().getPlayers().getFirst();
			SeamLayout layout = SeamLayout.of(player.level());
			double h = layout.radius + 64;
			player.connection.teleport(h - 2 + 0.5, layout.centerY + h + 0.5 - player.getBbHeight() / 2.0,
				h - 6 + 0.5, -90, 20);
		});
		world.getConnection().waitForClientboundPackets();
		context.runOnClient(client -> client.player.setDeltaMovement(Vec3.ZERO));
		context.waitTicks(30);
		Pose previous = context.computeOnClient(GravityClientTest::pose);
		int crossings = 0;
		var model = new AvatarModelClientTest.Continuity("powered-corner");
		context.runOnClient(model::check);
		for (int tick = 0; tick < 40; tick++) {
			context.runOnClient(client -> {
				SeamLayout layout = SeamLayout.of(client.level);
				int face = layout.regionAt(client.player.getBlockX(), client.player.getBlockZ());
				Vector3f velocity = SeamRenderer.motionRotation(layout.rotation(face)).conjugate()
					.transform(new Vector3f(0.25F, -0.2F, 0.5F));
				client.player.setDeltaMovement(new Vec3(velocity));
			});
			context.waitTick();
			Pose now = context.computeOnClient(GravityClientTest::pose);
			double angle = Math.toDegrees(2 * Math.acos(Math.clamp(Math.abs(previous.rotation.dot(now.rotation)), 0, 1)));
			check(angle < 3, "Corner crossing rotated the camera by " + angle + " degrees");
			check(previous.position.distanceTo(now.position) < 2, "Eye jumped at a corner");
			context.runOnClient(GravityClientTest::checkCameraAim);
			context.runOnClient(model::check);
			if (previous.face != now.face) {
				crossings++;
			}
			previous = now;
		}
		context.runOnClient(client -> client.player.setDeltaMovement(Vec3.ZERO));
		check(crossings >= 2, "The corner test did not cross two different seams");
		model.write();
		context.waitTicks(100);
		context.runOnClient(PitchOnlyClientTest::checkLevel);
		context.takeScreenshot("gravity-corner");
	}

	/** Exercises actual camera and pick mixins at multiple render fractions, not just matching helper calculations. */
	static void checkCameraAim(Minecraft client) {
		AvatarModelClientTest.checkFacing(client);
		var player = client.player;
		var camera = client.gameRenderer.mainCamera();
		for (float partial : new float[] {0, 0.25F, 0.5F, 0.75F, 1}) {
			camera.update(new FrameTime(partial));
			Vec3 eye = CubeFlight.pickEye(player, partial, player.getEyePosition(partial));
			Vec3 look = CubeFlight.viewLook(player, partial, player.getViewVector(partial));
			check(eye.distanceTo(camera.position()) < 1.0E-6, "Camera and targeting eyes disagree");
			check(look.distanceTo(new Vec3(camera.forwardVector())) < 1.0E-5,
				"Crosshair and targeting directions disagree at " + partial + ": " + look + " / " + camera.forwardVector());
			for (var hit : new net.minecraft.world.phys.HitResult[] {
				player.pick(5, partial, false), player.raycastHitResult(partial, player)
			}) {
				Vec3 ray = hit.getLocation().subtract(eye);
				check(ray.cross(look).length() < 1.0E-4, "An interaction ray left the crosshair");
			}
		}
		camera.update(client.getDeltaTracker());
	}

	record FrameTime(float partial) implements DeltaTracker {
		@Override public float getGameTimeDeltaTicks() { return 0; }
		@Override public float getGameTimeDeltaPartialTick(boolean ignored) { return partial; }
		@Override public float getRealtimeDeltaTicks() { return 0; }
	}

	private record Pose(int face, Vec3 position, Quaternionf rotation) {}

	private static String tracePose(Minecraft client) {
		var player = client.player;
		SeamLayout layout = SeamLayout.of(client.level);
		int face = layout.regionAt(player.getBlockX(), player.getBlockZ());
		Quaternionf toCube = SeamRenderer.motionRotation(layout.rotation(face));
		Vec3 p = layout.cubeOffset(face, player.getX(), player.getY(), player.getZ());
		Vector3f look = toCube.transform(CubeFlight.look(player.getYRot(), player.getXRot()));
		Vector3f body = toCube.transform(CubeFlight.bodyFrame(player, 1.0F).transform(new Vector3f(0, 1, 0)));
		Vector3f view = toCube.transform(CubeFlight.viewFrame(player, 1.0F).transform(new Vector3f(0, 1, 0)));
		return String.format(Locale.ROOT, "%d,%d,%.6f,%.6f,%.6f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f",
			player.tickCount, face, p.x, p.y, p.z, look.x, look.y, look.z, body.x, body.y, body.z, view.x, view.y, view.z);
	}

	private static Pose pose(Minecraft client) {
		SeamLayout layout = SeamLayout.of(client.level);
		var camera = client.gameRenderer.mainCamera();
		Vec3 p = camera.position();
		int face = layout.regionAt((int) Math.floor(p.x), (int) Math.floor(p.z));
		return new Pose(face, layout.cubeOffset(face, p.x, p.y, p.z),
			SeamRenderer.motionRotation(layout.rotation(face)).mul(camera.rotation()).normalize());
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
