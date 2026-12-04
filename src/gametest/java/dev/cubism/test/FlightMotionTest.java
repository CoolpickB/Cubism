package dev.cubism.test;

import dev.cubism.client.CubeFlight;
import dev.cubism.cube.SeamLayout;
import dev.cubism.gravity.GravityMotion;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Real ground-relative flight and falling, with gravity strength independently integrated from Newton's law. */
final class FlightMotionTest {
	private enum Place { CENTER, EDGE, CORNER }

	static void run(ClientGameTestContext context, TestSingleplayerContext world) {
		var trace = new ArrayList<String>();
		var failures = new ArrayList<String>();
		trace.add("case,phase,tick,face,camera,x,y,z,vx,vy,vz,gx,gy,gz,control_up_x,control_up_y,control_up_z,half_height,air_density,input_y,position_error,velocity_error");
		try {
			checkSpaceFall(context, world, trace);
			for (GameType mode : new GameType[] {GameType.CREATIVE, GameType.SPECTATOR}) {
				for (int face = 0; face < 6; face++) {
					for (Place place : Place.values()) {
						prepare(context, world, face, place, mode);
						String name = mode + "-" + face + "-" + place;
						Sample start = context.computeOnClient(FlightMotionTest::sample);
						Vec3 up = context.computeOnClient(client -> SeamLayout.of(client.level).faceDown(faceOf(client)).reverse());
						double worst = 0;
						for (int phase = 0; phase < 3; phase++) {
							int direction = phase == 0 ? 1 : phase == 1 ? -1 : 0;
							int ticks = phase == 0 ? 10 : phase == 1 ? 20 : 12;
							if (direction != 0) {
								context.getInput().holdKey(options -> direction > 0 ? options.keyJump : options.keyShift);
							}
							try {
								for (int tick = 0; tick < ticks; tick++) {
									int camera = tick % 3;
									context.runOnClient(client -> {
										client.options.setCameraType(CameraType.values()[camera]);
										client.player.turn(11, tickPitch(client));
									});
									Sample before = context.computeOnClient(FlightMotionTest::sample);
									double thrust = context.computeOnClient(client -> (double) (direction * client.player.getAbilities().getFlyingSpeed() * 3.0F));
									context.waitTick();
									Sample after = context.computeOnClient(FlightMotionTest::sample);
									check(after.tick == before.tick + 1 && after.flying && !after.collision,
										name + ": invalid flight fixture: before=" + before + ", after=" + after);
									Vec3 step = before.velocity.add(up.scale(thrust));
									Vec3 vertical = up.scale(step.dot(up));
									Vec3 expected = vertical.scale(0.6).add(step.subtract(vertical).scale(0.91F));
									double positionError = after.center.distanceTo(before.center.add(step));
									double velocityError = after.velocity.distanceTo(expected);
									worst = Math.max(worst, Math.max(positionError, velocityError));
									record(trace, name, phase == 0 ? "rise" : phase == 1 ? "descend" : "coast",
										after, direction, positionError, velocityError);
									context.runOnClient(client -> {
										if (client.options.getCameraType() == CameraType.FIRST_PERSON) {
											GravityClientTest.checkCameraAim(client);
										}
									});
								}
							} finally {
								if (direction != 0) {
									context.getInput().releaseKey(options -> direction > 0 ? options.keyJump : options.keyShift);
								}
							}
						}
						Sample end = context.computeOnClient(FlightMotionTest::sample);
						Vec3 moved = end.center.subtract(start.center);
						double lateral = moved.subtract(up.scale(moved.dot(up))).length();
						if (worst > 1.0E-5 || lateral > 1.0E-4) {
							failures.add(name + ": powered vertical movement deviated from ground up; integration=" + worst + ", sideways=" + lateral);
						}
						if (mode == GameType.CREATIVE) {
							checkFall(context, name, trace, failures);
						}
					}
				}
			}
			context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));
			checkHandoffs(context, world, trace);
		} finally {
			context.getInput().releaseKey(options -> options.keyJump);
			context.getInput().releaseKey(options -> options.keyShift);
			context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));
			world.getServer().runOnServer(server -> {
				var player = server.getPlayerList().getPlayers().getFirst();
				player.setGameMode(GameType.CREATIVE);
				player.getAbilities().flying = false;
				player.onUpdateAbilities();
			});
			world.getConnection().waitForClientboundPackets();
			try {
				Files.write(FabricLoader.getInstance().getGameDir().resolve("flight-motion.csv"), trace);
				Files.write(FabricLoader.getInstance().getGameDir().resolve("flight-errors.txt"), failures);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
		check(failures.isEmpty(), String.join("\n", failures));
	}

	private static double tickPitch(Minecraft client) {
		return client.player.getXRot() > 70 ? -7 : 5;
	}

	private static void prepare(ClientGameTestContext context, TestSingleplayerContext world, int face, Place place, GameType mode) {
		prepare(context, world, face, place, mode, 32.0);
	}

	private static void prepare(ClientGameTestContext context, TestSingleplayerContext world, int face, Place place, GameType mode, double margin) {
		world.getServer().runOnServer(server -> {
			var player = server.getPlayerList().getPlayers().getFirst();
			SeamLayout layout = SeamLayout.of(player.level());
			double height = layout.radius + 80;
			double x = layout.offsetX(face) + 0.5 + (place == Place.CENTER ? 0 : height - margin);
			double z = 0.5 + (place == Place.CORNER ? height - margin : 0);
			BlockPos center = BlockPos.containing(x, layout.centerY + height, z);
			for (BlockPos pos : BlockPos.betweenClosed(center.offset(-10, -32, -10), center.offset(10, 12, 10))) {
				player.level().setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
			}
			player.setGameMode(mode);
			player.setNoGravity(false);
			player.getAbilities().flying = true;
			player.onUpdateAbilities();
			player.setDeltaMovement(Vec3.ZERO);
			player.connection.teleport(x, layout.centerY + 0.5 + height - player.getBbHeight() / 2.0, z, -90, 20);
		});
		world.getConnection().waitForClientboundPackets();
		context.runOnClient(client -> {
			client.player.setDeltaMovement(Vec3.ZERO);
			client.player.setOnGround(false);
			client.player.setNoGravity(false);
			client.options.autoJump().set(false);
			CubeFlight.reset();
			CubeFlight.tick(client.player);
		});
		// Vanilla's full view-square wait includes chunks outside the cube's visible wedge.
		context.waitFor(client -> client.level.hasChunkAt(client.player.blockPosition()));
		context.waitTicks(2);
	}

	private static void checkFall(ClientGameTestContext context, String name, List<String> trace, List<String> failures) {
		context.runOnClient(client -> {
			Vec3 before = client.player.getDeltaMovement();
			client.player.getAbilities().flying = false;
			client.player.onUpdateAbilities();
			check(client.player.getDeltaMovement().equals(before), "Disabling flight changed momentum");
		});
		double worst = 0;
		double forceError = 0;
		Sample start = context.computeOnClient(FlightMotionTest::sample);
		Vec3 up = context.computeOnClient(client -> SeamLayout.of(client.level).faceDown(start.face).reverse());
		for (int tick = 0; tick < 18; tick++) {
			Sample before = context.computeOnClient(FlightMotionTest::sample);
			context.waitTick();
			Sample after = context.computeOnClient(FlightMotionTest::sample);
			check(after.tick == before.tick + 1 && !after.flying && !after.collision, name + ": invalid falling fixture");
			Vec3 reference = context.computeOnClient(client -> GravityOracle.motionAt(SeamLayout.of(client.level), before.face, after.center));
			forceError = Math.max(forceError, reference.distanceTo(after.pull));
			Vec3 accelerated = before.velocity.add(reference.scale(0.08));
			Vec3 down = reference.normalize();
			Vec3 vertical = down.scale(accelerated.dot(down));
			Vec3 expected = vertical.scale(0.98F).add(accelerated.subtract(vertical).scale(0.91F));
			double positionError = after.center.distanceTo(before.center.add(before.velocity));
			double velocityError = after.velocity.distanceTo(expected);
			worst = Math.max(worst, Math.max(positionError, velocityError));
			record(trace, name, "flight-to-fall", after, 0, positionError, velocityError);
			Vec3 moved = after.center.subtract(start.center);
			check(after.face == start.face && moved.subtract(up.scale(moved.dot(up))).length() < 1.0E-5,
				name + ": vertical fall acquired sideways drift");
		}
		if (worst > 1.0E-5 || forceError > 2.0E-6) {
			failures.add(name + ": independent fall mismatch; integration=" + worst + ", force=" + forceError);
		}
		context.runOnClient(client -> {
			Vec3 before = client.player.getDeltaMovement();
			client.player.getAbilities().flying = true;
			client.player.onUpdateAbilities();
			check(client.player.getDeltaMovement().equals(before), "Enabling flight changed momentum");
		});
		for (int tick = 0; tick < 6; tick++) {
			Sample before = context.computeOnClient(FlightMotionTest::sample);
			context.waitTick();
			Sample after = context.computeOnClient(FlightMotionTest::sample);
			checkFlightStep(trace, name, "fall-to-flight", before, after);
		}
	}

	/** A real crossing carries momentum, and identical inputs produce the same path for different mouse motion. */
	private static void checkHandoffs(ClientGameTestContext context, TestSingleplayerContext world, List<String> trace) {
		for (int face = 0; face < 6; face++) {
			for (Place place : new Place[] {Place.EDGE, Place.CORNER}) {
				List<Sample> baseline = new ArrayList<>();
				for (int attempt = 0; attempt < 3; attempt++) {
					prepare(context, world, face, place, GameType.CREATIVE, 0.75);
					if (attempt == 2) {
						context.runOnClient(client -> {
							client.player.setXRot(-45);
							client.player.xRotO = -45;
						});
					}
					context.runOnClient(client -> client.player.setDeltaMovement(new Vec3(1.2, -0.9, place == Place.CORNER ? 1.0 : 0)));
					String name = "HANDOFF-" + face + "-" + place + "-" + attempt;
					var model = new AvatarModelClientTest.Continuity(name.toLowerCase(Locale.ROOT));
					context.runOnClient(model::check);
					int crossings = 0;
					for (int tick = 0; tick < 48; tick++) {
						if (attempt == 1) {
							context.runOnClient(client -> client.player.turn(37, tickPitch(client)));
						}
						Sample before = context.computeOnClient(FlightMotionTest::sample);
						context.waitTick();
						Sample after = context.computeOnClient(FlightMotionTest::sample);
						check(after.flying && !after.collision, name + ": flight encountered an obstacle");
						checkFlightStep(trace, name, "handoff", before, after);
						check(before.controlUp.dot(after.controlUp) > Math.cos(Math.toRadians(15)), name + ": controls snapped at a seam");
						crossings += before.face != after.face ? 1 : 0;
						if (attempt == 0) {
							baseline.add(after);
						} else {
							check(after.center.distanceTo(baseline.get(tick).center) < 1.0E-5
								&& after.velocity.distanceTo(baseline.get(tick).velocity) < 1.0E-5,
								name + ": mouse direction changed the powered-flight trajectory");
						}
						context.runOnClient(GravityClientTest::checkCameraAim);
						context.runOnClient(model::check);
					}
					check(crossings > 0, name + ": never crossed a face");
					model.write();
					context.runOnClient(client -> {
						Sample settled = sample(client);
						Vec3 up = SeamLayout.of(client.level).faceDown(settled.face).reverse();
						check(up.dot(settled.controlUp) > 0.99999, name + ": powered controls did not settle to the new face");
						Vec3 velocity = client.player.getDeltaMovement();
						for (int cycle = 0; cycle < 100; cycle++) {
							check(CubeFlight.enterFrame(client.player), name + ": could not enter the flight frame");
							CubeFlight.leaveFrame(client.player);
						}
						check(velocity.distanceTo(client.player.getDeltaMovement()) < 1.0E-10, name + ": frame conversion changed momentum");
					});
				}
			}
		}
	}

	private static void checkFlightStep(List<String> trace, String name, String phase, Sample before, Sample after) {
		check(after.tick == before.tick + 1 && after.flying && !after.collision, name + ": invalid collision-free powered-flight fixture");
		Vec3 vertical = before.controlUp.scale(before.velocity.dot(before.controlUp));
		Vec3 expected = vertical.scale(0.6).add(before.velocity.subtract(vertical).scale(0.91F));
		double positionError = after.center.distanceTo(before.center.add(before.velocity));
		double velocityError = after.velocity.distanceTo(expected);
		record(trace, name, phase, after, 0, positionError, velocityError);
		check(positionError < 1.0E-5 && velocityError < 1.0E-5, name + ": flight acquired a coordinate impulse; " + positionError + ", " + velocityError);
	}

	/** Vacuum retains ground-normal attraction and momentum while ordinary movement/jump/sneak keys are held. */
	private static void checkSpaceFall(ClientGameTestContext context, TestSingleplayerContext world, List<String> trace) {
		for (Vec3 direction : new Vec3[] {new Vec3(0, 1, 0), new Vec3(0, -1, 0), new Vec3(1, 0, 0), new Vec3(1, 1, 1).normalize()}) {
			world.getServer().runOnServer(server -> {
				var player = server.getPlayerList().getPlayers().getFirst();
				SeamLayout layout = SeamLayout.of(player.level());
				Vec3 cube = direction.scale(layout.gravity.exosphereRadius() + 200);
				player.setGameMode(GameType.CREATIVE);
				player.getAbilities().flying = true;
				player.onUpdateAbilities();
				player.connection.teleport(cube.x + SeamLayout.SPACE_X + 0.5,
					cube.y + layout.centerY + 0.5 - player.getBbHeight() / 2.0, cube.z + 0.5, 25, 20);
			});
			world.getConnection().waitForClientboundPackets();
			context.waitFor(client -> client.level.hasChunkAt(client.player.blockPosition()));
			context.runOnClient(client -> {
				var player = client.player;
				player.setDeltaMovement(new Vec3(0.21, 0.03, -0.17));
				player.setOnGround(false);
				player.getAbilities().flying = false;
				player.onUpdateAbilities();
				CubeFlight.reset();
				CubeFlight.tick(player);
				check(GravityMotion.airDensity(player) == 0.0, "Vacuum fixture still has air resistance");
				check(GravityMotion.pull(player).length() > 0, "Gravity disappeared outside the atmosphere");
			});
			context.getInput().holdKey(options -> options.keyUp);
			try {
				for (int phase = 0; phase < 2; phase++) {
					boolean rise = phase == 0;
					context.getInput().holdKey(options -> rise ? options.keyJump : options.keyShift);
					try {
						for (int tick = 0; tick < 12; tick++) {
							Sample before = context.computeOnClient(FlightMotionTest::sample);
							context.waitTick();
							Sample after = context.computeOnClient(FlightMotionTest::sample);
							check(after.face == SeamLayout.SPACE && !after.flying && !after.collision, "Vacuum fixture left free fall");
							// Player pose updates after travel. Sneaking shortens the collision box by 0.3 blocks;
							// that changes its center by 0.15 without adding any physical movement or impulse.
							Vec3 physicsCenter = after.center.add(0, before.halfHeight - after.halfHeight, 0);
							Vec3 reference = context.computeOnClient(client -> GravityOracle.motionAt(SeamLayout.of(client.level), before.face, physicsCenter));
							Vec3 sampledForce = context.computeOnClient(client -> GravityOracle.motionAt(SeamLayout.of(client.level), after.face, after.center));
							double positionError = physicsCenter.distanceTo(before.center.add(before.velocity));
							double velocityError = after.velocity.distanceTo(before.velocity.add(reference.scale(0.08)));
							String name = String.format(Locale.ROOT, "SPACE-%.0f-%.0f-%.0f", direction.x, direction.y, direction.z);
							record(trace, name, rise ? "vacuum-jump" : "vacuum-sneak", after, rise ? 1 : -1, positionError, velocityError);
							check(sampledForce.distanceTo(after.pull) < 2.0E-6 && positionError < 1.0E-5 && velocityError < 1.0E-5,
								"Vacuum free fall acquired drag, swimming force or an incorrect gravitational acceleration: "
									+ positionError + ", " + velocityError + ", force=" + sampledForce.distanceTo(after.pull));
							context.runOnClient(GravityClientTest::checkCameraAim);
						}
					} finally {
						context.getInput().releaseKey(options -> rise ? options.keyJump : options.keyShift);
					}
				}
			} finally {
				context.getInput().releaseKey(options -> options.keyUp);
			}
		}
	}

	private record Sample(int tick, int face, CameraType camera, boolean flying, boolean collision,
		Vec3 center, Vec3 velocity, Vec3 pull, Vec3 controlUp, double halfHeight, double density) {}

	private static int faceOf(Minecraft client) {
		return SeamLayout.of(client.level).regionAt(client.player.getBlockX(), client.player.getBlockZ());
	}

	private static Sample sample(Minecraft client) {
		var player = client.player;
		SeamLayout layout = SeamLayout.of(client.level);
		int face = faceOf(client);
		Vec3 center = player.getBoundingBox().getCenter();
		return new Sample(player.tickCount, face, client.options.getCameraType(), player.getAbilities().flying,
			player.horizontalCollision || player.verticalCollision,
			layout.cubeOffset(face, center.x, center.y, center.z),
			GravityOracle.rotate(layout.rotation(face), player.getDeltaMovement()),
			GravityOracle.rotate(layout.rotation(face), GravityMotion.pull(player)),
			GravityOracle.rotate(layout.rotation(face), new Vec3(CubeFlight.frame(player, 1).transform(new Vector3f(0, 1, 0)))).normalize(),
			player.getBbHeight() / 2.0, GravityMotion.airDensity(player));
	}

	private static void record(List<String> trace, String name, String phase, Sample sample, int input, double positionError, double velocityError) {
		trace.add(String.format(Locale.ROOT, "%s,%s,%d,%d,%s,%s,%s,%s,%s,%.9f,%.9f,%d,%.9f,%.9f", name, phase, sample.tick, sample.face,
			sample.camera, csv(sample.center), csv(sample.velocity), csv(sample.pull), csv(sample.controlUp), sample.halfHeight, sample.density,
			input, positionError, velocityError));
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
