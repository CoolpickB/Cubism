package dev.cubism.test;

import dev.cubism.client.CubeFlight;
import dev.cubism.cube.SeamLayout;
import dev.cubism.gravity.GravityMotion;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Locale;

/** Flight angles must describe the actual gaze, even when screen up and flight up differ. */
final class ElytraClientTest {
	static void run(ClientGameTestContext context, TestSingleplayerContext world) {
		var trace = new ArrayList<String>();
		trace.add("face,place,yaw,pitch,look_error,velocity_error");
		try {
			for (int face = 0; face < 6; face++) {
				for (int place = 0; place < 3; place++) {
					int testedFace = face;
					int testedPlace = place;
					world.getServer().runOnServer(server -> {
						var player = server.getPlayerList().getPlayers().getFirst();
						SeamLayout layout = SeamLayout.of(player.level());
						player.setGameMode(GameType.CREATIVE);
						player.getAbilities().flying = false;
						player.onUpdateAbilities();
						player.connection.teleport(layout.offsetX(testedFace) + (testedPlace == 0 ? 0.5 : layout.radius - 8.5),
							layout.centerY + layout.radius + 40, testedPlace == 2 ? layout.radius - 8.5 : 0.5, 0, 0);
					});
					world.getConnection().waitForClientboundPackets();
					context.runOnClient(client -> {
						var player = client.player;
						Vec3 position = player.position();
						player.setOnGround(false);
						player.startFallFlying();
						player.noPhysics = true;
						try {
							CubeFlight.reset();
							CubeFlight.tick(player);
							Quaternionf frame = CubeFlight.frame(player, 1);
							Quaterniond toWorld = new Quaterniond(frame).normalize();
							Quaterniond toFlight = new Quaterniond(toWorld).conjugate();
							for (float yaw : new float[] {-135, -45, 45, 135}) {
								for (float pitch : new float[] {-60, -15, 0, 60}) {
									player.setPos(position);
									player.setYRot(yaw);
									player.setXRot(pitch);
									Vec3 look = new Vec3(CubeFlight.look(yaw, pitch));
									Vec3 velocity = new Vec3(0.37, -0.19, 0.23);
									player.setDeltaMovement(velocity);
									check(CubeFlight.enterFrame(player), "Elytra did not enter its flight frame");
									double lookError;
									try {
										Vec3 flightLook = new Vec3(CubeFlight.look(player.getYRot(), player.getXRot()));
										lookError = turn(toWorld, flightLook).distanceTo(look);
										check(lookError < 1.0E-5, "Elytra steering left the actual look: " + lookError);
									} finally {
										CubeFlight.leaveFrame(player);
									}
									check(player.getYRot() == yaw && player.getXRot() == pitch,
										"Flight frame conversion changed the pilot's look");
									check(player.getDeltaMovement().distanceTo(velocity) < 1.0E-6,
										"Flight frame conversion changed momentum");
									Vec3 pull = turn(toFlight, GravityMotion.pull(player));
									Vec3 expected = turn(toWorld, glide(turn(toFlight, velocity), turn(toFlight, look), pull));
									// The real Player.travel wrapper must use those angles for vanilla elytra aerodynamics.
									player.travel(Vec3.ZERO);
									double velocityError = player.getDeltaMovement().distanceTo(expected);
									// Vanilla's lookup-table trig is less precise than the independent vector calculation.
									check(velocityError < 1.0E-4, "Elytra travel steered away from the gaze: " + velocityError);
									trace.add(String.format(Locale.ROOT, "%d,%d,%.0f,%.0f,%.9f,%.9f",
										testedFace, testedPlace, yaw, pitch, lookError, velocityError));
								}
							}
						} finally {
							player.stopFallFlying();
							player.noPhysics = false;
							player.setPos(position);
							player.setDeltaMovement(Vec3.ZERO);
							CubeFlight.reset();
						}
					});
				}
			}
		} finally {
			try {
				Files.write(FabricLoader.getInstance().getGameDir().resolve("elytra-steering.csv"), trace);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
	}

	/** Vanilla lift, dive conversion, steering and drag, with ground-normal gravity in the free-flight frame. */
	private static Vec3 glide(Vec3 movement, Vec3 look, Vec3 pull) {
		double horizontalLook = look.horizontalDistance();
		double horizontalSpeed = movement.horizontalDistance();
		double lift = horizontalLook * horizontalLook;
		movement = movement.add(pull.scale(0.08 * (1 - lift * 0.75)));
		Vec3 heading = look.horizontal().scale(1 / horizontalLook);
		if (movement.y < 0) {
			double convert = -movement.y * 0.1 * lift;
			movement = movement.add(heading.scale(convert)).add(0, convert, 0);
		}
		if (look.y > 0) {
			double convert = horizontalSpeed * look.y * 0.04;
			movement = movement.subtract(heading.scale(convert)).add(0, convert * 3.2, 0);
		}
		movement = movement.add(heading.scale(horizontalSpeed).subtract(movement.horizontal()).scale(0.1));
		return movement.multiply(0.99F, 0.98F, 0.99F);
	}

	private static Vec3 turn(Quaterniond q, Vec3 v) {
		Vector3d result = q.transform(new Vector3d(v.x, v.y, v.z));
		return new Vec3(result.x, result.y, result.z);
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
