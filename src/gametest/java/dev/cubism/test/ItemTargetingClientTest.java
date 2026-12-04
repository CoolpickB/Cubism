package dev.cubism.test;

import dev.cubism.client.CubeFlight;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.ItemAim;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Locale;

/** Real item rays and bucket packets must hit the block shown during camera-only eye easing. */
final class ItemTargetingClientTest {
	static void run(ClientGameTestContext context, TestSingleplayerContext world) {
		var trace = new ArrayList<String>();
		trace.add("face,phase,eye_difference,expected_x,expected_y,expected_z,old_x,old_y,old_z");
		try {
			for (int face : new int[] {0, 1}) {
				for (boolean crouch : new boolean[] {true, false}) {
					prepare(context, world, face);
					if (crouch) {
						context.getInput().holdKey(options -> options.keyShift);
						context.waitTick();
					}
					try {
						int testedFace = face;
						BlockPos placed = context.computeOnClient(client -> {
							var player = client.player;
							var camera = client.gameRenderer.mainCamera();
							if (!crouch) {
								// Sample an obstructed frame and its immediate release before advancing camera time.
								BlockPos wall = player.blockPosition().offset(1, 1, 0);
								client.level.setBlock(wall, Blocks.STONE.defaultBlockState(), 3);
								camera.update(DeltaTracker.ONE);
								client.level.setBlock(wall, Blocks.AIR.defaultBlockState(), 3);
							}
							camera.update(DeltaTracker.ONE);
							Vec3 eye = camera.position();
							Vec3 oldEye = SeamCrossing.shownEye(player, player.getEyePosition());
							Vec3 difference = oldEye.subtract(eye);
							check(difference.length() > 0.02, "The fixture never exercised an eased eye: " + difference);
							// Aim between adjacent wall blocks so the old and shown eyes provably select different blocks.
							boolean splitX = Math.abs(difference.x) > Math.abs(difference.y);
							double x = splitX ? Math.rint(eye.x) - difference.x / 2 : eye.x;
							double y = splitX ? eye.y : Math.rint(eye.y) - difference.y / 2;
							Vec3 look = new Vec3(x, y, 3).subtract(eye).normalize();
							player.setYRot((float) Math.toDegrees(Math.atan2(-look.x, look.z)));
							player.setXRot((float) Math.toDegrees(Math.atan2(-look.y, look.horizontalDistance())));
							player.yRotO = player.getYRot();
							player.xRotO = player.getXRot();
							camera.update(DeltaTracker.ONE);
							checkRay(client);
							Vec3 shownLook = new Vec3(camera.forwardVector());
							BlockHitResult expected = cast(player, camera.position(), shownLook, ClipContext.Fluid.NONE);
							BlockHitResult old = cast(player, oldEye, shownLook, ClipContext.Fluid.NONE);
							check(expected.getType() == HitResult.Type.BLOCK && old.getType() == HitResult.Type.BLOCK,
								"Both fixture rays must reach the wall");
							check(!expected.getBlockPos().equals(old.getBlockPos()), "The old eye still selected the expected block");
							BlockPos target = expected.getBlockPos().relative(expected.getDirection());
							trace.add(String.format(Locale.ROOT, "%d,%s,%.8f,%d,%d,%d,%d,%d,%d", testedFace,
								crouch ? "crouch" : "obstruction-release", difference.length(),
								target.getX(), target.getY(), target.getZ(), old.getBlockPos().getX(), old.getBlockPos().getY(), old.getBlockPos().getZ()));
							player.sendChanges();
							check(client.gameMode.useItem(player, InteractionHand.MAIN_HAND).consumesAction(), "Client bucket use failed");
							return target;
						});
						world.getConnection().waitForServerboundPackets();
						world.getServer().runOnServer(server -> {
							var player = server.getPlayerList().getPlayers().getFirst();
							check(player.level().getBlockState(placed).is(Blocks.WATER), "Server bucket missed the shown block at " + placed);
							check(ItemAim.eye(player, player.getEyePosition()).distanceTo(SeamCrossing.shownEye(player, player.getEyePosition())) < 1.0E-8,
								"The camera eye leaked beyond its item use");
						});
					} finally {
						context.getInput().releaseKey(options -> options.keyShift);
					}
				}
			}
		} finally {
			try {
				Files.write(FabricLoader.getInstance().getGameDir().resolve("item-targeting.csv"), trace);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
	}

	private static void prepare(ClientGameTestContext context, TestSingleplayerContext world, int face) {
		world.getServer().runOnServer(server -> {
			var player = server.getPlayerList().getPlayers().getFirst();
			var level = player.level();
			SeamLayout layout = SeamLayout.of(level);
			int x = layout.offsetX(face) + layout.radius - 12;
			int y = layout.centerY + layout.radius + 25;
			for (BlockPos pos : BlockPos.betweenClosed(x - 5, y - 1, -3, x + 5, y + 5, 4)) {
				level.setBlock(pos, pos.getY() == y - 1 || pos.getZ() == 3 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
			}
			player.setGameMode(GameType.CREATIVE);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
			player.setDeltaMovement(Vec3.ZERO);
			player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WATER_BUCKET));
			player.inventoryMenu.sendAllDataToRemote();
			player.connection.teleport(x + 0.5, y, 0.5, 0, 0);
		});
		world.getConnection().waitForClientboundPackets();
		context.runOnClient(client -> {
			client.player.setDeltaMovement(Vec3.ZERO);
			CubeFlight.reset();
			CubeFlight.tick(client.player);
		});
		context.waitTicks(30);
		context.runOnClient(client -> check(client.player.onGround(), "Item fixture did not settle on its platform"));
	}

	/** Calls the injected Item method used by buckets, boats and lily pads, for all of their fluid modes. */
	static void checkRay(Minecraft client) {
		var camera = client.gameRenderer.mainCamera();
		camera.update(DeltaTracker.ONE);
		for (ClipContext.Fluid fluid : new ClipContext.Fluid[] {ClipContext.Fluid.NONE, ClipContext.Fluid.ANY, ClipContext.Fluid.SOURCE_ONLY}) {
			BlockHitResult expected = cast(client.player, camera.position(), new Vec3(camera.forwardVector()), fluid);
			BlockHitResult actual = ProbeItem.pick(client.level, client.player, fluid);
			check(actual.getType() == expected.getType() && actual.getBlockPos().equals(expected.getBlockPos())
					&& actual.getDirection() == expected.getDirection() && actual.getLocation().distanceTo(expected.getLocation()) < 1.0E-4,
				"Item ray disagrees with the crosshair for " + fluid + ": " + actual.getLocation() + " / " + expected.getLocation());
		}
	}

	private static BlockHitResult cast(Player player, Vec3 eye, Vec3 look, ClipContext.Fluid fluid) {
		SeamLayout layout = SeamLayout.of(player.level());
		return (BlockHitResult) SeamInteraction.toOwner(layout, SeamInteraction.clip(player.level(), layout,
			new ClipContext(eye, eye.add(look.scale(player.blockInteractionRange())), ClipContext.Block.OUTLINE, fluid, player)));
	}

	/** Only exposes the protected vanilla ray method; no test item is instantiated or registered. */
	private abstract static class ProbeItem extends Item {
		private ProbeItem() { super(new Properties()); }

		static BlockHitResult pick(Level level, Player player, ClipContext.Fluid fluid) {
			return getPlayerPOVHitResult(level, player, fluid);
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
