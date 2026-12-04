package dev.cubism.test;

import dev.cubism.cube.SeamLayout;
import dev.cubism.gravity.GravityMotion;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Real ground contact at a three-face corner, including each of its storage handoffs. */
final class GroundedCornerTest {
	private static final int[] FACES = {0, 1, 4}; // UP, EAST, SOUTH meet at the positive corner.

	static void run(ClientGameTestContext context, TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			var level = server.overworld();
			SeamLayout layout = SeamLayout.of(level);
			int h = layout.radius + 48;
			int[] storage = new int[3];
			for (BlockPos cube : BlockPos.betweenClosed(h - 20, h - 20, h - 20, h + 8, h + 8, h + 8)) {
				int y = cube.getY() + layout.centerY;
				int face = layout.ownerFace(cube.getX(), y, cube.getZ());
				layout.toStorage(face, cube.getX(), y, cube.getZ(), storage);
				level.setBlock(new BlockPos(storage[0], storage[1], storage[2]),
					cube.getX() <= h && cube.getY() <= h && cube.getZ() <= h
						? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
			}
		});
		for (int i = 0; i < FACES.length; i++) {
			int face = FACES[i];
			int next = FACES[(i + 1) % FACES.length];
			place(context, world, face, next);
			context.runOnClient(client -> {
				Vec3 pull = GravityMotion.pull(client.player);
				check(pull != null && pull.y < 0 && pull.horizontalDistance() == 0,
					"Corner gravity must pull straight toward the supporting ground");
				Vec3 down = GravityMotion.down(client.player, client.player.getBoundingBox().getCenter());
				check(down.horizontalDistance() > -down.y * 1.3,
					"The corner fixture must retain its smooth orientation reference");
				check(!client.player.noPhysics && !client.player.isNoGravity() && !client.player.getAbilities().flying,
					"The corner test must use ordinary walking physics");
			});
			GravityClientTest.checkComesToRest(context, "Standing near the corner on face " + face);
			Vec3 before = context.computeOnClient(client -> client.player.position());
			context.getInput().holdKey(options -> options.keyUp);
			try {
				context.waitTicks(8);
			} finally {
				context.getInput().releaseKey(options -> options.keyUp);
			}
			check(context.computeOnClient(client -> client.player.position().distanceTo(before)) > 0.4,
				"The corner stop test did not walk");
			GravityClientTest.checkComesToRest(context, "Releasing movement near the corner on face " + face);
			context.getInput().holdKey(options -> options.keyJump);
			try {
				context.waitTicks(2);
				context.runOnClient(client -> check(!client.player.onGround(), "Corner grip prevented a jump"));
			} finally {
				context.getInput().releaseKey(options -> options.keyJump);
			}
			context.waitFor(client -> client.player.onGround(), 80);
			GravityClientTest.checkComesToRest(context, "Landing near the corner on face " + face);
			context.runOnClient(client -> {
				SeamLayout layout = SeamLayout.of(client.level);
				check(layout.regionAt(client.player.getBlockX(), client.player.getBlockZ()) == face,
					"Standing, walking and landing must be checked on each adjoining face");
			});
			place(context, world, face, next);
			walkAcross(context, face, next);
		}
		context.takeScreenshot("gravity-grounded-corner");
	}

	private static void place(ClientGameTestContext context, TestSingleplayerContext world, int face, int next) {
		world.getServer().runOnServer(server -> {
			var player = server.getPlayerList().getPlayers().getFirst();
			SeamLayout layout = SeamLayout.of(player.level());
			double h = layout.radius + 48;
			double half = player.getBbHeight() / 2.0;
			Vec3 center = layout.cubeToStorage(face == 1 ? h + 1 + half : h - 4.5,
				face == 0 ? h + 1 + half : h - 4.5, face == 4 ? h + 1 + half : h - 4.5);
			Vec3 up = layout.gravity.directionAt(center.x, center.y, center.z).reverse();
			Vec3 heading = intoFace(layout.rotation(face), layout.faceDown(next).reverse());
			Vec3 look = heading.subtract(up.scale(heading.dot(up))).normalize();
			player.setNoGravity(false);
			player.noPhysics = false;
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
			player.setDeltaMovement(Vec3.ZERO);
			player.connection.teleport(center.x, center.y - half, center.z,
				(float) Math.toDegrees(Math.atan2(-look.x, look.z)), (float) Math.toDegrees(Math.asin(-look.y)));
		});
		world.getConnection().waitForClientboundPackets();
		context.runOnClient(client -> {
			client.player.noPhysics = false;
			client.player.setNoGravity(false);
			client.player.setDeltaMovement(Vec3.ZERO);
		});
		context.waitFor(client -> client.player.onGround(), 40);
		context.waitTicks(5);
		context.runOnClient(client -> {
			SeamLayout layout = SeamLayout.of(client.level);
			check(layout.regionAt(client.player.getBlockX(), client.player.getBlockZ()) == face, "Wrong corner starting face");
		});
	}

	private static void walkAcross(ClientGameTestContext context, int from, int to) {
		boolean arrived = false;
		int crossedAt = -1;
		var model = new AvatarModelClientTest.Continuity("corner-" + from + "-" + to);
		context.runOnClient(model::check);
		context.getInput().holdKey(options -> options.keyUp);
		try {
			for (int tick = 0; tick < 150; tick++) {
				context.waitTick();
				context.runOnClient(model::check);
				boolean inNextFace = context.computeOnClient(client -> {
					SeamLayout layout = SeamLayout.of(client.level);
					return layout.regionAt(client.player.getBlockX(), client.player.getBlockZ()) == to;
				});
				if (inNextFace && crossedAt < 0) {
					crossedAt = tick;
				}
				if (inNextFace && tick >= crossedAt + 6 && context.computeOnClient(client -> client.player.onGround())) {
					arrived = true;
					break;
				}
			}
		} finally {
			context.getInput().releaseKey(options -> options.keyUp);
			model.write();
		}
		check(arrived, "The grounded corner walk never reached face " + from + " -> " + to);
		GravityClientTest.checkComesToRest(context, "After the grounded corner crossing " + from + " -> " + to);
		context.runOnClient(client -> {
			var up = dev.cubism.client.CubeFlight.modelFrame(client.player, 1).transform(new org.joml.Vector3f(0, 1, 0));
			check(new Vec3(up).distanceTo(new Vec3(0, 1, 0)) < 1.0E-5, "The model did not settle upright after the corner");
		});
	}

	private static Vec3 intoFace(int[] r, Vec3 v) {
		return new Vec3(r[0] * v.x + r[3] * v.y + r[6] * v.z,
			r[1] * v.x + r[4] * v.y + r[7] * v.z, r[2] * v.x + r[5] * v.y + r[8] * v.z);
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
