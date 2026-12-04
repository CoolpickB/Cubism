package dev.cubism.test;

import dev.cubism.client.CubeFlight;
import dev.cubism.cube.SeamLayout;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Screen leveling is measured against real block faces, independently of the camera's reference-frame helpers. */
final class PitchOnlyClientTest {
	static void run(ClientGameTestContext context, TestSingleplayerContext world) {
		var trace = new ArrayList<String>();
		trace.add("face,camera,phase,tick,yaw,pitch,sideways_tilt");
		try {
			for (int face = 0; face < 6; face++) {
				prepare(context, world, face);
				for (CameraType camera : CameraType.values()) {
					context.runOnClient(client -> {
						client.options.setCameraType(camera);
						var player = client.player;
						player.setYRot(-90);
						player.setXRot(20);
						player.yRotO = -90;
						player.xRotO = 20;
						CubeFlight.reset();
						CubeFlight.tick(player);
						Vec3 before = CubeFlight.viewLook(player, 1, player.getLookAngle());
						for (int turn = 0; turn < 24; turn++) {
							float yaw = player.getYRot();
							player.turn(100, 0);
							check(Math.abs(player.getYRot() - yaw - 15) < 0.002, "Mouse yaw deviated from the supporting plane");
							check(Math.abs(player.getXRot() - 20) < 0.002, "Horizontal mouse input changed pitch");
							checkLevel(client);
							record(client, "turn", trace);
							Vec3 latest = CubeFlight.viewLook(player, 1, player.getLookAngle());
							for (float partial : new float[] {0, 0.25F, 0.5F, 0.75F, 1}) {
								check(CubeFlight.viewLook(player, partial, player.getViewVector(partial)).distanceTo(latest) < 1.0E-5,
									"Mouse input was delayed during a leveled turn");
							}
						}
						check(CubeFlight.viewLook(player, 1, player.getLookAngle()).distanceTo(before) < 1.0E-4,
							"A complete turn accumulated pitch drift");
						for (double vertical : new double[] {-2000, 4000, -2000}) {
							player.turn(0, vertical);
							float heldPitch = player.getXRot();
							for (int turn = 0; turn < 12; turn++) {
								float yaw = player.getYRot();
								player.turn(200, 0);
								check(Math.abs(player.getYRot() - yaw - 30) < 0.002, "Mouse yaw became uneven near a pole");
								check(Math.abs(player.getXRot() - heldPitch) < 0.002, "A horizontal turn pulled the view away from its vertical limit");
								checkLevel(client);
								record(client, "pole", trace);
							}
						}
						checkMouseControl(client, trace);
						player.setYRot(-90);
						player.setXRot(25);
						player.yRotO = -90;
						player.xRotO = 25;
						CubeFlight.reset();
						CubeFlight.tick(player);
					});
					context.waitTicks(2);
					if (face == 0) {
						world.getConnection().waitForChunksRender();
						context.takeScreenshot("pitch-only-corner-" + camera.name().toLowerCase(Locale.ROOT));
					}
				}
				context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));
				context.getInput().holdKey(options -> options.keyRight);
				try {
					for (int tick = 0; tick < 8; tick++) {
						context.waitTick();
						context.runOnClient(client -> {
							checkLevel(client);
							record(client, "strafe", trace);
						});
					}
				} finally {
					context.getInput().releaseKey(options -> options.keyRight);
				}
				context.waitTicks(20);
				context.runOnClient(client -> client.player.jumpFromGround());
				boolean airborne = false;
				for (int tick = 0; tick < 45; tick++) {
					context.waitTick();
					context.runOnClient(client -> {
						checkLevel(client);
						record(client, "jump", trace);
					});
					boolean grounded = context.computeOnClient(client -> client.player.onGround());
					airborne |= !grounded;
					if (airborne && grounded) {
						break;
					}
				}
				check(airborne && context.computeOnClient(client -> client.player.onGround()), "Leveling test did not jump and land");
			}
		} finally {
			context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));
			try {
				Files.write(FabricLoader.getInstance().getGameDir().resolve("pitch-only-view.csv"), trace);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
	}

	/** Small inputs, reversals and event batching must match ordinary independent yaw/pitch controls. */
	private static void checkMouseControl(Minecraft client, List<String> trace) {
		var player = client.player;
		for (float initialPitch : new float[] {-89, -60, 0, 60, 89}) {
			aim(client, -90, initialPitch);
			for (int step = 0; step < 400; step++) {
				player.turn(0.05, 0);
				check(Math.abs(player.getXRot() - initialPitch) < 0.002, "Small horizontal input accumulated pitch drift");
			}
			check(Math.abs(player.getYRot() + 87) < 0.01, "Small horizontal inputs lost sensitivity");
			checkLevel(client);
			record(client, "mouse-small-horizontal", trace);
			for (int step = 0; step < 400; step++) {
				player.turn(-0.05, 0);
			}
			check(Math.abs(player.getYRot() + 90) < 0.01, "Reversing horizontal input failed to return the heading");
			check(Math.abs(player.getXRot() - initialPitch) < 0.002, "Reversing horizontal input changed pitch");

			double vertical = initialPitch > 0 ? -0.05 : 0.05;
			for (int step = 0; step < 400; step++) {
				player.turn(0, vertical);
			}
			check(Math.abs(player.getXRot() - (initialPitch + vertical * 400 * 0.15)) < 0.01,
				"Small vertical inputs lost sensitivity near a viewing pole: " + initialPitch + " -> " + player.getXRot());
			check(Math.abs(player.getYRot() + 90) < 0.01, "Vertical mouse input changed heading");
			checkLevel(client);
			record(client, "mouse-small-vertical", trace);

			aim(client, -90, initialPitch);
			double dy = initialPitch > 0 ? -10 : 10;
			player.turn(30, dy);
			Vec3 combined = CubeFlight.viewLook(player, 1, player.getLookAngle());
			player.turn(-30, -dy);
			check(Math.abs(player.getXRot() - initialPitch) < 0.002 && Math.abs(player.getYRot() + 90) < 0.002,
				"Reversing a diagonal mouse move changed its starting aim");
			aim(client, -90, initialPitch);
			for (int step = 0; step < 100; step++) {
				player.turn(0.3, dy / 100);
			}
			check(CubeFlight.viewLook(player, 1, player.getLookAngle()).distanceTo(combined) < 1.0E-4,
				"Mouse sensitivity depended on how input was split across frames");
			checkLevel(client);
			record(client, "mouse-batched-diagonal", trace);
			Vec3 still = player.getLookAngle();
			for (int step = 0; step < 400; step++) {
				player.turn(0, 0);
			}
			check(player.getLookAngle().distanceTo(still) < 1.0E-8, "Zero mouse input caused drift");
		}
		for (int sign : new int[] {-1, 1}) {
			aim(client, -90, sign * 89.8F);
			player.turn(0, sign * 100);
			check(Math.abs(player.getXRot() - sign * 89.9) < 0.002, "Pitch limit was not enforced");
			player.turn(0, -sign * 0.1);
			check(Math.abs(player.getXRot() - sign * 89.885) < 0.002, "Pitch stuck when reversing away from its limit");
			checkLevel(client);
			record(client, "mouse-pitch-limit", trace);
		}
	}

	private static void aim(Minecraft client, float yaw, float pitch) {
		var player = client.player;
		player.setYRot(yaw);
		player.setXRot(pitch);
		player.yRotO = yaw;
		player.xRotO = pitch;
		CubeFlight.reset();
		CubeFlight.tick(player);
	}

	private static void prepare(ClientGameTestContext context, TestSingleplayerContext world, int face) {
		world.getServer().runOnServer(server -> {
			var player = server.getPlayerList().getPlayers().getFirst();
			var level = player.level();
			SeamLayout layout = SeamLayout.of(level);
			int x = layout.offsetX(face) + layout.radius - 12;
			int z = layout.radius - 12;
			int y = layout.centerY + layout.radius + 25;
			for (BlockPos pos : BlockPos.betweenClosed(x - 10, y - 1, z - 10, x + 10, y + 5, z + 10)) {
				level.setBlock(pos, pos.getY() == y - 1 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
			}
			player.noPhysics = false;
			player.setNoGravity(false);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
			player.setDeltaMovement(Vec3.ZERO);
			player.connection.teleport(x + 0.5, y, z + 0.5, -90, 20);
		});
		world.getConnection().waitForClientboundPackets();
		context.runOnClient(client -> {
			client.player.setDeltaMovement(Vec3.ZERO);
			client.options.autoJump().set(false);
			CubeFlight.reset();
			CubeFlight.tick(client.player);
		});
		context.waitFor(client -> client.player.onGround(), 60);
		context.waitTicks(12);
	}

	static void checkLevel(Minecraft client) {
		var camera = client.gameRenderer.mainCamera();
		for (float partial : new float[] {0, 0.25F, 0.5F, 0.75F, 1}) {
			camera.update(new GravityClientTest.FrameTime(partial));
			check(camera.rotation().isFinite(), "Leveling produced an invalid camera orientation");
			double roll = camera.rotation().transform(new Vector3f(1, 0, 0)).y;
			check(Math.abs(roll) < 2.0E-5, "Supporting ground tilted sideways by " + Math.toDegrees(Math.asin(roll)) + " degrees");
		}
		if (client.options.getCameraType() == CameraType.FIRST_PERSON) {
			GravityClientTest.checkCameraAim(client);
		}
		camera.update(client.getDeltaTracker());
	}

	private static void record(Minecraft client, String phase, List<String> trace) {
		var player = client.player;
		SeamLayout layout = SeamLayout.of(client.level);
		double roll = client.gameRenderer.mainCamera().rotation().transform(new Vector3f(1, 0, 0)).y;
		trace.add(String.format(Locale.ROOT, "%d,%s,%s,%d,%.6f,%.6f,%.8f", layout.regionAt(player.getBlockX(), player.getBlockZ()),
			client.options.getCameraType(), phase, player.tickCount, player.getYRot(), player.getXRot(), roll));
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
