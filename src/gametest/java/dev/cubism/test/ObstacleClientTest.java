package dev.cubism.test;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cubism.client.CubeFlight;
import dev.cubism.cube.SeamLayout;
import dev.cubism.gravity.GravityMotion;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Real obstacle clearance and the actual injected third-person body transform, with ordinary player collision. */
final class ObstacleClientTest {
	private enum Place { CENTER, EDGE, CORNER }
	private enum Approach { UPHILL, DOWNHILL, ACROSS }
	private enum Obstacle { BLOCK, SLAB, STAIRS, WALL, LOW_CEILING }
	private static final Method ROTATIONS = rotations();

	static void run(ClientGameTestContext context, TestSingleplayerContext world) {
		var failures = new ArrayList<String>();
		var trace = new ArrayList<String>();
		trace.add("case,tick,x,y,z,vx,vy,vz,ground,collision,body_anchor_error");
		try {
			for (Place place : Place.values()) {
				for (CameraType camera : new CameraType[] {CameraType.FIRST_PERSON, CameraType.THIRD_PERSON_BACK}) {
					for (Approach approach : Approach.values()) {
						for (boolean sprint : new boolean[] {false, true}) {
							runCase(context, world, place, approach, camera, sprint, Obstacle.BLOCK, trace, failures);
						}
					}
					for (Obstacle obstacle : new Obstacle[] {Obstacle.SLAB, Obstacle.STAIRS, Obstacle.WALL, Obstacle.LOW_CEILING}) {
						runCase(context, world, place, Approach.UPHILL, camera, false, obstacle, trace, failures);
					}
				}
			}
			context.takeScreenshot("gravity-obstacle-clearance");
		} finally {
			context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));
			try {
				Files.write(FabricLoader.getInstance().getGameDir().resolve("obstacle-motion.csv"), trace);
				Files.write(FabricLoader.getInstance().getGameDir().resolve("obstacle-errors.txt"), failures);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
		check(failures.isEmpty(), String.join("\n", failures));
	}

	private static void runCase(ClientGameTestContext context, TestSingleplayerContext world, Place place,
		Approach approach, CameraType camera, boolean sprint, Obstacle obstacle, List<String> trace, List<String> failures) {
		String name = place + "-" + approach + "-" + camera + "-" + (sprint ? "SPRINT" : "WALK") + "-" + obstacle;
		Vec3 heading = switch (approach) {
			case UPHILL -> new Vec3(1, 0, 0);
			case DOWNHILL -> new Vec3(-1, 0, 0);
			case ACROSS -> place == Place.CORNER ? new Vec3(1, 0, -1).normalize() : new Vec3(0, 0, 1);
		};
		Vec3 origin = prepare(context, world, place, heading, camera, obstacle);
		double highest = 0;
		double anchorError = 0;
		boolean cleared = false;
		boolean jumped = false;
		int jumpedAt = -1;
		boolean blocked = obstacle == Obstacle.WALL || obstacle == Obstacle.LOW_CEILING;
		boolean step = obstacle == Obstacle.SLAB || obstacle == Obstacle.STAIRS;
		context.getInput().holdKey(options -> options.keyUp);
		if (sprint) {
			context.getInput().holdKey(options -> options.keySprint);
		}
		try {
			for (int tick = 0; tick < 65; tick++) {
				double along = context.computeOnClient(client -> client.player.position().subtract(origin).dot(heading));
				if (!step && !jumped && along >= -1.8) {
					context.getInput().holdKey(options -> options.keyJump);
					jumped = true;
					jumpedAt = tick;
				}
				if (jumped && tick == jumpedAt + 2) {
					context.getInput().releaseKey(options -> options.keyJump);
				}
				context.waitTick();
				Sample sample = context.computeOnClient(client -> sample(client, name, trace));
				anchorError = Math.max(anchorError, sample.anchorError);
				highest = Math.max(highest, sample.position.y - origin.y);
				along = sample.position.subtract(origin).dot(heading);
				double requiredHeight = obstacle == Obstacle.SLAB ? 0.5 : 1.0;
				if (along > 0.25 && (sample.position.y >= origin.y + requiredHeight - 1.0E-5 || along > 2.8)) {
					cleared = true;
					break;
				}
				if (jumpedAt >= 0 && tick > jumpedAt + 35) {
					break;
				}
			}
		} finally {
			context.getInput().releaseKey(options -> options.keyUp);
			context.getInput().releaseKey(options -> options.keySprint);
			context.getInput().releaseKey(options -> options.keyJump);
		}
		if (cleared == blocked) {
			failures.add(name + (blocked ? ": passed a blocking obstacle" : ": could not clear the obstacle")
				+ "; highest rise=" + highest);
		}
		if (obstacle == Obstacle.LOW_CEILING && highest > 0.2001) {
			failures.add(name + ": head passed through the low ceiling; rise=" + highest);
		}
		if (anchorError > 2.0E-5) {
			failures.add(name + ": rendered body/eye moved away from the collision center by " + anchorError);
		}
		if (cleared && approach == Approach.UPHILL && !sprint && obstacle == Obstacle.BLOCK) {
			context.takeScreenshot("obstacle-" + place.name().toLowerCase(Locale.ROOT) + "-" + camera.name().toLowerCase(Locale.ROOT));
		}
	}

	private static Vec3 prepare(ClientGameTestContext context, TestSingleplayerContext world, Place place,
		Vec3 heading, CameraType camera, Obstacle obstacle) {
		world.getServer().runOnServer(server -> {
			var player = server.getPlayerList().getPlayers().getFirst();
			var level = player.level();
			SeamLayout layout = SeamLayout.of(level);
			int h = layout.radius + 16;
			int x = place == Place.CENTER ? 0 : h - 16;
			int z = place == Place.CORNER ? h - 16 : 0;
			int y = layout.centerY + h + 1;
			for (BlockPos pos : BlockPos.betweenClosed(x - 12, y - 1, z - 12, x + 12, y + 5, z + 12)) {
				double along = (pos.getX() - x) * heading.x + (pos.getZ() - z) * heading.z;
				double across = (pos.getZ() - z) * heading.x - (pos.getX() - x) * heading.z;
				var state = pos.getY() == y - 1 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
				if (along >= 0 && along < 2 && Math.abs(across) <= 5
					&& pos.getY() >= y && pos.getY() < y + (obstacle == Obstacle.WALL ? 5 : 1)) {
					state = switch (obstacle) {
						case SLAB -> Blocks.STONE_SLAB.defaultBlockState();
						case STAIRS -> Blocks.STONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING,
							Direction.getApproximateNearest(heading.x, 0, heading.z));
						default -> Blocks.STONE.defaultBlockState();
					};
				}
				if (obstacle == Obstacle.LOW_CEILING && pos.getY() == y + 2) {
					state = Blocks.STONE.defaultBlockState();
				}
				level.setBlock(pos, state, 3);
			}
			Vec3 start = new Vec3(x + 0.5, y, z + 0.5).subtract(heading.scale(4.5));
			Vec3 up = layout.gravity.directionAt(start.x, start.y + player.getBbHeight() / 2, start.z).reverse();
			// Keep the requested ground heading even when both horizontal gravity components are nonzero.
			Vec3 look = new Vec3(heading.x, -(heading.x * up.x + heading.z * up.z) / up.y, heading.z).normalize();
			player.noPhysics = false;
			player.setNoGravity(false);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
			player.setDeltaMovement(Vec3.ZERO);
			player.connection.teleport(start.x, start.y, start.z, (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
				(float) Math.toDegrees(Math.asin(-look.y)));
		});
		world.getConnection().waitForClientboundPackets();
		context.runOnClient(client -> {
			client.options.autoJump().set(false);
			client.options.setCameraType(camera);
			client.player.setDeltaMovement(Vec3.ZERO);
			client.player.setSprinting(false);
			CubeFlight.reset();
			CubeFlight.tick(client.player);
		});
		context.waitFor(client -> client.player.onGround(), 40);
		context.waitTicks(8);
		return context.computeOnClient(client -> {
			SeamLayout layout = SeamLayout.of(client.level);
			int h = layout.radius + 16;
			return new Vec3(place == Place.CENTER ? 0.5 : h - 15.5, layout.centerY + h + 1,
				place == Place.CORNER ? h - 15.5 : 0.5);
		});
	}

	private record Sample(Vec3 position, double anchorError) {}

	private static Sample sample(Minecraft client, String name, List<String> trace) {
		var player = client.player;
		PitchOnlyClientTest.checkLevel(client);
		double error = bodyAnchorError(client);
		Vec3 p = player.position();
		Vec3 v = player.getDeltaMovement();
		trace.add(String.format(Locale.ROOT, "%s,%d,%.8f,%.8f,%.8f,%.8f,%.8f,%.8f,%b,%b,%.8f",
			name, player.tickCount, p.x, p.y, p.z, v.x, v.y, v.z, player.onGround(),
			player.horizontalCollision || player.verticalCollision, error));
		check(!player.noPhysics && !player.isNoGravity() && !player.getAbilities().flying, name + ": bypassed normal collision/gravity");
		return new Sample(p, error);
	}

	/** Invoke the real renderer after extraction, so a wrong model pivot cannot hide behind matching helper methods. */
	@SuppressWarnings("unchecked")
	private static double bodyAnchorError(Minecraft client) {
		var player = client.player;
		var renderer = (AvatarRenderer<LocalPlayer>) (Object) client.getEntityRenderDispatcher().getRenderer(player);
		double error = 0;
		for (float partial : new float[] {0, 0.5F, 1}) {
			AvatarRenderState state = renderer.createRenderState();
			renderer.extractRenderState(player, state, partial);
			PoseStack pose = new PoseStack();
			pose.scale(state.scale, state.scale, state.scale);
			try {
				ROTATIONS.invoke(renderer, state, pose, state.bodyRot, state.scale);
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
			float half = player.getBbHeight() / 2;
			Vector3f center = pose.last().pose().transformPosition(0, half / state.scale, 0, new Vector3f());
			Vec3 up = GravityMotion.down(player, player.getPosition(partial).add(0, half, 0)).reverse();
			Vec3 eye = new Vec3(pose.last().pose().transformPosition(0, player.getEyeHeight() / state.scale, 0, new Vector3f()));
			Vec3 expectedEye = new Vec3(0, half, 0).add(up.scale(player.getEyeHeight() - half));
			error = Math.max(error, Math.max(new Vec3(center).distanceTo(new Vec3(0, half, 0)), eye.distanceTo(expectedEye)));
		}
		return error;
	}

	private static Method rotations() {
		try {
			Method method = AvatarRenderer.class.getDeclaredMethod("setupRotations", AvatarRenderState.class, PoseStack.class, float.class, float.class);
			method.setAccessible(true);
			return method;
		} catch (ReflectiveOperationException e) {
			throw new RuntimeException(e);
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
