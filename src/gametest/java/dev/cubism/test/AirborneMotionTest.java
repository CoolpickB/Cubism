package dev.cubism.test;

import dev.cubism.client.CubeFlight;
import dev.cubism.client.render.SeamRenderer;
import dev.cubism.cube.SeamLayout;
import dev.cubism.gravity.GravityMotion;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Complete, collision-enabled ballistic trajectories, measured in one cube-world frame. */
final class AirborneMotionTest {
	private enum Place { CENTER, EDGE, CORNER }
	private enum Motion { JUMP, RUNNING_JUMP, DROP, SEAM_DROP }

	static void run(ClientGameTestContext context, TestSingleplayerContext world) {
		var trace = new ArrayList<String>();
		var failures = new ArrayList<String>();
		trace.add("case,tick,face,ground,collision,x,y,z,vx,vy,vz,gx,gy,gz,input_x,input_z,"
			+ "eye_x,eye_y,eye_z,look_x,look_y,look_z,up_x,up_y,up_z,position_error,velocity_error");
		try {
			for (Place place : Place.values()) {
				makePlatform(world, place);
				for (Motion motion : Motion.values()) {
					if (place == Place.CENTER && motion == Motion.SEAM_DROP) {
						continue;
					}
					place(context, world, place);
					runTrajectory(context, place + "-" + motion, motion, trace, failures);
				}
			}
		} finally {
			try {
				Files.write(FabricLoader.getInstance().getGameDir().resolve("airborne-motion.csv"), trace);
				Files.write(FabricLoader.getInstance().getGameDir().resolve("airborne-errors.txt"), failures);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
		check(failures.isEmpty(), String.join("\n", failures));
	}

	private static void makePlatform(TestSingleplayerContext world, Place place) {
		world.getServer().runOnServer(server -> {
			var level = server.overworld();
			SeamLayout layout = SeamLayout.of(level);
			int h = layout.radius + 48;
			int x = place == Place.CENTER ? 0 : h - 8;
			int z = place == Place.CORNER ? h - 8 : 0;
			int[] storage = new int[3];
			for (BlockPos cube : BlockPos.betweenClosed(x - 20, h - 20, z - 20, x + 20, h + 28, z + 20)) {
				int y = cube.getY() + layout.centerY;
				int face = layout.ownerFace(cube.getX(), y, cube.getZ());
				layout.toStorage(face, cube.getX(), y, cube.getZ(), storage);
				level.setBlock(new BlockPos(storage[0], storage[1], storage[2]),
					cube.getY() <= h && cube.getX() <= h && cube.getZ() <= h
						? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
			}
		});
	}

	private static void place(ClientGameTestContext context, TestSingleplayerContext world, Place place) {
		world.getServer().runOnServer(server -> {
			var player = server.getPlayerList().getPlayers().getFirst();
			SeamLayout layout = SeamLayout.of(player.level());
			int h = layout.radius + 48;
			double x = place == Place.CENTER ? 0.5 : h - 8.5;
			double z = place == Place.CORNER ? h - 8.5 : 0.5;
			double y = layout.centerY + h + 1.0;
			Vec3 down = layout.gravity.directionAt(x, y + player.getBbHeight() / 2.0, z);
			Vec3 heading = new Vec3(1, 0, 0);
			Vec3 look = heading.subtract(down.scale(heading.dot(down))).normalize();
			player.setGameMode(GameType.CREATIVE);
			player.setNoGravity(false);
			player.noPhysics = false;
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
			player.setDeltaMovement(Vec3.ZERO);
			player.connection.teleport(x, y, z, (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
				(float) Math.toDegrees(Math.asin(-look.y)));
		});
		world.getConnection().waitForClientboundPackets();
		context.waitFor(client -> client.player.onGround(), 60);
		context.waitTicks(30);
	}

	private static void runTrajectory(ClientGameTestContext context, String name, Motion motion,
		List<String> trace, List<String> failures) {
		if (motion == Motion.RUNNING_JUMP) {
			context.getInput().holdKey(options -> options.keyUp);
			context.getInput().holdKey(options -> options.keySprint);
			try {
				context.waitTicks(10);
			} finally {
				context.getInput().releaseKey(options -> options.keyUp);
				context.getInput().releaseKey(options -> options.keySprint);
			}
		}
		context.runOnClient(client -> {
			var player = client.player;
			check(player.onGround() && !player.noPhysics && !player.isNoGravity() && !player.getAbilities().flying,
				name + ": fixture is not using ordinary ground physics");
			Vec3 up = GravityMotion.pull(player).normalize().reverse();
			if (motion == Motion.DROP || motion == Motion.SEAM_DROP) {
				player.setPos(player.position().add(up.scale(12.0)));
				player.setOnGround(false);
				Vec3 heading = new Vec3(1, 0, 0);
				player.setDeltaMovement(motion == Motion.DROP ? Vec3.ZERO
					: heading.subtract(up.scale(heading.dot(up))).normalize().scale(1.2));
				player.xo = player.getX();
				player.yo = player.getY();
				player.zo = player.getZ();
				CubeFlight.reset();
				CubeFlight.tick(player);
			} else {
				// The downward contact probe is not momentum: collision stops it every grounded tick.
				Vec3 before = player.getDeltaMovement();
				Vec3 momentum = new Vec3(before.x, Math.max(0.0, before.y), before.z);
				Vec3 boost = Vec3.ZERO;
				if (player.isSprinting()) {
					Vec3 look = player.getLookAngle();
					boost = look.subtract(up.scale(look.dot(up))).horizontal().normalize().scale(0.2);
				}
				player.jumpFromGround();
				Vec3 launched = player.getDeltaMovement();
				Vec3 impulse = launched.subtract(momentum).subtract(boost);
				if (Math.abs(launched.y - Math.max(0.42F, momentum.y)) > 1.0E-5 || impulse.horizontalDistance() > 1.0E-5) {
					failures.add(name + ": launch lost normal clearance or changed unblocked momentum; before=" + before
						+ ", actual=" + launched + ", impulse=" + impulse);
				}
			}
		});
		Sample previous = context.computeOnClient(AirborneMotionTest::sample);
		Sample start = previous;
		addTrace(trace, name, previous, 0, 0);
		int airborne = 0;
		int landedAt = -1;
		double worstPosition = 0;
		double worstVelocity = 0;
		boolean cameraFailed = false;
		int crossings = 0;
		for (int tick = 0; tick < 150; tick++) {
			context.waitTick();
			Sample now = context.computeOnClient(AirborneMotionTest::sample);
			check(now.tick == previous.tick + 1, name + ": trajectory skipped a tick");
			Vec3 step = previous.velocity;
			double positionError = now.center.distanceTo(previous.center.add(step));
			int physicsFace = previous.face;
			Vec3 reference = context.computeOnClient(client -> GravityOracle.motionAt(SeamLayout.of(client.level), physicsFace, now.center));
			Vec3 sampledForce = context.computeOnClient(client -> GravityOracle.motionAt(SeamLayout.of(client.level), now.face, now.center));
			check(sampledForce.distanceTo(now.pull) < 2.0E-6, name + ": gravity disagrees with independently integrated ground-normal force");
			Vec3 accelerated = step.add(reference.scale(0.08));
			if (previous.ground) {
				Vec3 normal = previous.faceUp.scale(accelerated.dot(previous.faceUp));
				accelerated = normal.add(accelerated.subtract(normal).scale(0.6F));
			}
			Vec3 down = reference.normalize();
			Vec3 vertical = down.scale(accelerated.dot(down));
			Vec3 expected = vertical.scale(0.98F).add(accelerated.subtract(vertical).scale(0.91F));
			double velocityError = expected.distanceTo(now.velocity);
			addTrace(trace, name, now, positionError, velocityError);
			if (!now.ground && !now.collision) {
				if (motion == Motion.DROP || motion == Motion.JUMP) {
					Vec3 moved = now.center.subtract(start.center);
					check(moved.subtract(start.faceUp.scale(moved.dot(start.faceUp))).length() < 1.0E-5,
						name + ": stationary jump/drop acquired sideways drift");
				}
				airborne++;
				worstPosition = Math.max(worstPosition, positionError);
				worstVelocity = Math.max(worstVelocity, velocityError);
				Vec3 sideways = now.levelUp.cross(previous.look).normalize();
				check(Math.abs(now.look.dot(sideways)) < 1.0E-4,
					name + ": gravity changed gaze sideways instead of supplying pitch-only tilt: " + now.look.dot(sideways));
				Sample from = previous;
				context.runOnClient(client -> checkEyePath(client, from, now, name));
			}
			if (now.face != previous.face) {
				crossings++;
			}
			if (!cameraFailed) {
				String cameraError = context.computeOnClient(client -> {
					try {
						GravityClientTest.checkCameraAim(client);
						return null;
					} catch (AssertionError e) {
						return e.getMessage();
					}
				});
				if (cameraError != null) {
					failures.add(name + ": " + cameraError);
					cameraFailed = true;
				}
			}
			if (now.ground && airborne > 0 && landedAt < 0) {
				landedAt = tick;
			}
			if (landedAt >= 0 && tick - landedAt >= 8) {
				break;
			}
			previous = now;
		}
		check(airborne >= 5 && landedAt >= 0, name + ": did not complete an airborne trajectory and land");
		check(motion != Motion.SEAM_DROP || crossings > 0, name + ": did not cross an airborne seam");
		if (worstPosition > 1.0E-5 || worstVelocity > 1.0E-5) {
			failures.add(name + ": airborne integration mismatch: position=" + worstPosition + ", velocity=" + worstVelocity);
		}
		GravityClientTest.checkComesToRest(context, name + " after touchdown");
	}

	private record Sample(int tick, int face, Vec3 faceUp, boolean ground, boolean collision, Vec3 center, Vec3 velocity,
		Vec3 pull, double inputX, double inputZ, Vec3 eye, Vec3 look, Vec3 viewUp, Vec3 levelUp) {}

	/** The rendered eye must follow the same continuous body path, including frames within a storage handoff. */
	private static void checkEyePath(Minecraft client, Sample from, Sample to, String name) {
		var player = client.player;
		SeamLayout layout = SeamLayout.of(client.level);
		var camera = client.gameRenderer.mainCamera();
		for (float partial : new float[] {0, 0.25F, 0.5F, 0.75F, 1}) {
			camera.update(new GravityClientTest.FrameTime(partial));
			Vec3 center = from.center.lerp(to.center, partial);
			Vec3 up = layout.gravity.inCube(center.x, center.y, center.z).normalize().reverse();
			Vec3 expected = center.add(up.scale(player.getEyeHeight() - player.getBbHeight() / 2.0));
			Vec3 eye = camera.position();
			Vec3 shown = layout.cubeOffset(to.face, eye.x, eye.y, eye.z);
			check(shown.distanceTo(expected) < 1.0E-5,
				name + ": camera left the physical trajectory at " + partial + " by " + shown.distanceTo(expected));
		}
	}

	private static Sample sample(Minecraft client) {
		var player = client.player;
		SeamLayout layout = SeamLayout.of(client.level);
		int face = layout.regionAt(player.getBlockX(), player.getBlockZ());
		int[] r = layout.rotation(face);
		Vec3 center = player.getBoundingBox().getCenter();
		var camera = client.gameRenderer.mainCamera();
		camera.update(DeltaTracker.ONE);
		Vec3 eye = camera.position();
		Quaternionf toCube = SeamRenderer.motionRotation(r);
		return new Sample(player.tickCount, face, layout.faceDown(face).reverse(), player.onGround(), player.horizontalCollision || player.verticalCollision,
			layout.cubeOffset(face, center.x, center.y, center.z), rotate(r, player.getDeltaMovement()),
			rotate(r, GravityMotion.pull(player)), player.input.getMoveVector().x, player.input.getMoveVector().y,
			layout.cubeOffset(face, eye.x, eye.y, eye.z), new Vec3(toCube.transform(camera.forwardVector(), new org.joml.Vector3f())),
			new Vec3(toCube.transform(CubeFlight.viewFrame(player, 1).transform(new org.joml.Vector3f(0, 1, 0)))),
			new Vec3(toCube.transform(CubeFlight.screenFrame(player, 1).transform(new org.joml.Vector3f(0, 1, 0)))));
	}

	private static Vec3 rotate(int[] r, Vec3 v) {
		return new Vec3(r[0] * v.x + r[1] * v.y + r[2] * v.z,
			r[3] * v.x + r[4] * v.y + r[5] * v.z, r[6] * v.x + r[7] * v.y + r[8] * v.z);
	}

	private static void addTrace(List<String> trace, String name, Sample s, double positionError, double velocityError) {
		trace.add(String.format(Locale.ROOT,
			"%s,%d,%d,%b,%b,%s,%s,%s,%.6f,%.6f,%s,%s,%s,%.9f,%.9f",
			name, s.tick, s.face, s.ground, s.collision, csv(s.center), csv(s.velocity), csv(s.pull), s.inputX, s.inputZ,
			csv(s.eye), csv(s.look), csv(s.viewUp), positionError, velocityError));
	}

	private static String csv(Vec3 v) {
		return String.format(Locale.ROOT, "%.9f,%.9f,%.9f", v.x, v.y, v.z);
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
