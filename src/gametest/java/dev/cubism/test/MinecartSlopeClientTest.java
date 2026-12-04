package dev.cubism.test;

import dev.cubism.cube.SeamLayout;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.vehicle.minecart.Minecart;
import net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Runs the injected legacy rail movement, including vanilla's additional height-change acceleration. */
final class MinecartSlopeClientTest {
	static void run(TestSingleplayerContext world) {
		var trace = new ArrayList<String>();
		trace.add("face,place,shape,direction,strength,expected_speed,actual_speed,error");
		try {
			world.getServer().runOnServer(server -> {
				ServerLevel level = server.overworld();
				SeamLayout layout = SeamLayout.of(level);
				for (int face = 0; face < 6; face++) {
					for (int place = 0; place < 3; place++) {
						BlockPos pos = new BlockPos(layout.offsetX(face) + (place == 0 ? 0 : layout.radius - 16),
							layout.centerY + layout.radius + 25, place == 2 ? layout.radius - 16 : 0);
						testSlopes(level, pos, face, place, trace);
					}
				}
				// A vanilla dimension must retain both unmodified acceleration terms.
				testSlopes(server.getLevel(Level.END), new BlockPos(0, 150, 0), -1, 0, trace);
			});
		} finally {
			try {
				Files.write(FabricLoader.getInstance().getGameDir().resolve("minecart-slopes.csv"), trace);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
	}

	private static void testSlopes(ServerLevel level, BlockPos pos, int face, int place, List<String> trace) {
		for (BlockPos block : BlockPos.betweenClosed(pos.offset(-2, -1, -2), pos.offset(2, 3, 2))) {
			level.setBlock(block, block.getY() == pos.getY() - 1 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 18);
		}
		for (RailShape shape : new RailShape[] {
			RailShape.ASCENDING_EAST, RailShape.ASCENDING_WEST, RailShape.ASCENDING_SOUTH, RailShape.ASCENDING_NORTH
		}) {
			level.setBlock(pos, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, shape), 18);
			Vec3 uphill = switch (shape) {
				case ASCENDING_EAST -> new Vec3(1, 0, 0);
				case ASCENDING_WEST -> new Vec3(-1, 0, 0);
				case ASCENDING_SOUTH -> new Vec3(0, 0, 1);
				default -> new Vec3(0, 0, -1);
			};
			for (int sign : new int[] {-1, 1}) {
				Minecart cart = new Minecart(EntityTypes.MINECART, level);
				check(cart.getBehavior() instanceof OldMinecartBehavior, "The slope regression needs legacy cart physics");
				var behavior = (OldMinecartBehavior) cart.getBehavior();
				cart.setPos(pos.getX() + 0.5, pos.getY() + 0.5625, pos.getZ() + 0.5);
				cart.setDeltaMovement(uphill.scale(sign * 0.2));
				double strength = strength(level, cart.getBoundingBox().getCenter());
				double slide = sign * 0.2 - strength * 0.0078125;
				Vec3 start = cart.position();
				behavior.moveAlongTrack(level);
				// At this speed the cart stays on this rail, moves by the slide-adjusted velocity, then loses 4% to drag.
				Vec3 delta = cart.position().subtract(start);
				check(delta.horizontal().distanceTo(uphill.scale(slide)) < 1.0E-7, "The cart did not follow the test slope");
				check(Math.abs(delta.y - slide) < 1.0E-7, "The cart did not climb/descend its rail");
				// Vanilla samples the height term after movement, before snapping Y back to the rail.
				double afterStrength = strength(level, new Vec3(cart.getX(), pos.getY() + 1 + cart.getBbHeight() / 2.0, cart.getZ()));
				double expected = Math.abs(slide) * 0.96 - delta.y * 0.05 * afterStrength;
				double actual = cart.getDeltaMovement().horizontalDistance();
				double error = Math.abs(actual - expected);
				check(error < 1.0E-7, "Legacy slope lost uphill braking/downhill acceleration: " + shape + " / " + sign + " / " + error);
				trace.add(String.format(Locale.ROOT, "%d,%d,%s,%d,%.9f,%.9f,%.9f,%.9f",
					face, place, shape, sign, strength, expected, actual, error));
			}
		}
	}

	private static double strength(ServerLevel level, Vec3 center) {
		SeamLayout layout = SeamLayout.of(level);
		return layout == null ? 1 : layout.gravity.accelerationAt(center.x, center.y, center.z).length();
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
