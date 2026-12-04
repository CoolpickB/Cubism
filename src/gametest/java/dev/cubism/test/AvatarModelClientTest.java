package dev.cubism.test;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cubism.client.CubeFlight;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Measures the submitted skin, including model scale, animation and feet, rather than only setupRotations. */
final class AvatarModelClientTest {
	private static final CameraType[] VIEWS = {CameraType.THIRD_PERSON_BACK, CameraType.THIRD_PERSON_FRONT};
	/** Vanilla skin matrices use float sin/cos near quarter turns: allow 0.023 degrees of mesh error. */
	private static final double HEAD_TOLERANCE = 4.0E-4;

	static void run(ClientGameTestContext context, TestSingleplayerContext world) {
		var trace = new ArrayList<String>();
		trace.add("face,place,camera,phase,partial,up_y,left_foot_y,right_foot_y,head_error");
		try {
			for (int face = 0; face < 6; face++) {
				for (int place = 0; place < 3; place++) {
					prepare(context, world, face, place);
					int testedFace = face;
					int testedPlace = place;
					for (CameraType view : VIEWS) {
						context.runOnClient(client -> {
							client.options.setCameraType(view);
							var player = client.player;
							for (float yaw : new float[] {-135, -45, 45, 135}) {
								for (float pitch : new float[] {-80, 0, 80}) {
									// A lagging head and torso must not rotate the torso ahead of the actual look.
									player.setYRot(yaw + 20);
									player.yRotO = yaw - 20;
									player.setXRot(pitch);
									player.xRotO = pitch / 2;
									player.yHeadRot = player.yHeadRotO = yaw - 40;
									player.yBodyRot = player.yBodyRotO = yaw - 15;
									for (float partial : new float[] {0, 0.5F, 1}) {
										Sample sample = sample(client, partial);
										check(sample.up.distanceTo(new Vec3(0, 1, 0)) < 1.0E-5, "A grounded model leaned with the camera");
										check(Math.abs(sample.leftFoot.y) < 0.01 && Math.abs(sample.rightFoot.y) < 0.01,
											"Standing feet left their ground plane: " + sample.leftFoot + " / " + sample.rightFoot);
										Vec3 expectedBody = heading(yaw - 15);
										check(sample.body.distanceTo(expectedBody) < 1.0E-5, "Head lag changed the torso's facing");
										record(trace, testedFace, testedPlace, view, "standing", partial, sample);
									}
								}
							}
							aim(player, -90, 20);
							CubeFlight.reset();
							CubeFlight.tick(player);
						});
						if (face == 0 && place == 2) {
							world.getConnection().waitForChunksRender();
							context.takeScreenshot("model-grounded-corner-" + view.name().toLowerCase(Locale.ROOT));
							movement(context, world, trace, face, place, view);
							prepare(context, world, face, place);
						}
					}
				}
			}
		} finally {
			context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));
			try {
				Files.write(FabricLoader.getInstance().getGameDir().resolve("avatar-model.csv"), trace);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
	}

	private static void movement(ClientGameTestContext context, TestSingleplayerContext world, List<String> trace,
		int face, int place, CameraType view) {
		context.getInput().holdKey(options -> options.keyUp);
		try {
			ticks(context, trace, face, place, view, "walking", 10);
		} finally {
			context.getInput().releaseKey(options -> options.keyUp);
		}
		context.getInput().holdKey(options -> options.keyShift);
		try {
			ticks(context, trace, face, place, view, "crouching", 4);
		} finally {
			context.getInput().releaseKey(options -> options.keyShift);
		}
		context.waitTicks(4);
		context.runOnClient(client -> client.player.jumpFromGround());
		boolean airborne = false;
		for (int tick = 0; tick < 50; tick++) {
			ticks(context, trace, face, place, view, "jump", 1);
			boolean ground = context.computeOnClient(client -> client.player.onGround());
			airborne |= !ground;
			if (airborne && ground) {
				break;
			}
		}
		check(airborne && context.computeOnClient(client -> client.player.onGround()), "The model test did not jump and land");
		world.getServer().runOnServer(server -> {
			var player = server.getPlayerList().getPlayers().getFirst();
			player.getAbilities().flying = true;
			player.onUpdateAbilities();
		});
		world.getConnection().waitForClientboundPackets();
		context.getInput().holdKey(options -> options.keyJump);
		try {
			ticks(context, trace, face, place, view, "powered-flight", 6);
		} finally {
			context.getInput().releaseKey(options -> options.keyJump);
		}
	}

	private static void ticks(ClientGameTestContext context, List<String> trace, int face, int place, CameraType view, String phase, int count) {
		for (int tick = 0; tick < count; tick++) {
			context.waitTick();
			context.runOnClient(client -> {
				for (float partial : new float[] {0, 0.5F, 1}) {
					Sample sample = sample(client, partial);
					check(sample.up.distanceTo(new Vec3(0, 1, 0)) < 1.0E-5, phase + ": the model acquired a persistent ground-relative tilt");
					record(trace, face, place, view, phase, partial, sample);
				}
			});
		}
	}

	/** Also used during real ridge, corner and powered-flight handoffs. */
	static void checkFacing(Minecraft client) {
		if (client.player.isFallFlying() || client.player.isVisuallySwimming() || client.player.isSleeping()) {
			return;
		}
		for (float partial : new float[] {0, 0.5F, 1}) {
			sample(client, partial);
		}
	}

	/** Samples the submitted model in common cube axes, so a storage-axis snap cannot pass as an upright body. */
	static final class Continuity {
		private final String name;
		private final List<String> trace = new ArrayList<>();
		private Vec3 previousUp;
		private Vec3 previousBody;
		private int lastTick;

		Continuity(String name) {
			this.name = name;
			trace.add("tick,face,partial,up_x,up_y,up_z,body_x,body_y,body_z,up_step,body_step");
		}

		void check(Minecraft client) {
			var player = client.player;
			SeamLayout layout = SeamLayout.of(client.level);
			int face = layout.regionAt(player.getBlockX(), player.getBlockZ());
			for (float partial : new float[] {0, 0.25F, 0.5F, 0.75F, 1}) {
				Sample sample = sample(client, partial);
				Vec3 up = SeamInteraction.rotate(layout.rotation(face), sample.up).normalize();
				Vec3 body = SeamInteraction.rotate(layout.rotation(face), sample.body).normalize();
				double upStep = previousUp == null ? 0 : angle(previousUp, up);
				double bodyStep = previousBody == null ? 0 : angle(previousBody, body);
				trace.add(String.format(Locale.ROOT, "%d,%d,%.2f,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%.6f,%.6f",
					player.tickCount, face, partial, up.x, up.y, up.z, body.x, body.y, body.z, upStep, bodyStep));
				int elapsed = Math.max(1, player.tickCount - lastTick);
				// A 90-degree change settles over several ticks; quarter-tick renders must remain continuous too.
				if (upStep >= (partial == 0 ? 15 * elapsed : 6) || bodyStep >= (partial == 0 ? 40 * elapsed : 20)) {
					write();
				}
				AvatarModelClientTest.check(upStep < (partial == 0 ? 15 * elapsed : 6), name + ": body up snapped " + upStep + " degrees");
				AvatarModelClientTest.check(bodyStep < (partial == 0 ? 40 * elapsed : 20), name + ": torso snapped " + bodyStep + " degrees");
				previousUp = up;
				previousBody = body;
				lastTick = player.tickCount;
			}
		}

		void write() {
			try {
				Files.write(FabricLoader.getInstance().getGameDir().resolve("avatar-seam-" + name + ".csv"), trace);
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}

		private static double angle(Vec3 from, Vec3 to) {
			return Math.toDegrees(Math.acos(Math.clamp(from.dot(to), -1, 1)));
		}
	}

	private record Sample(Vec3 up, Vec3 body, Vec3 leftFoot, Vec3 rightFoot, double headError) {}

	@SuppressWarnings("unchecked")
	private static Sample sample(Minecraft client, float partial) {
		var player = client.player;
		var renderer = (AvatarRenderer<LocalPlayer>) (Object) client.getEntityRenderDispatcher().getRenderer(player);
		AvatarRenderState state = renderer.createRenderState(player, partial);
		Matrix4f[] submitted = {null};
		SubmitNodeCollector collector = (SubmitNodeCollector) Proxy.newProxyInstance(SubmitNodeCollector.class.getClassLoader(),
			new Class<?>[] {SubmitNodeCollector.class}, (proxy, method, args) -> {
				if (method.getName().equals("order")) {
					return proxy;
				}
				if (method.getName().equals("submitModel") && args[0] == renderer.getModel()) {
					submitted[0] = new Matrix4f(((PoseStack) args[2]).last().pose());
				}
				return null;
			});
		PoseStack pose = new PoseStack();
		Vec3 offset = renderer.getRenderOffset(state);
		pose.translate(offset.x, offset.y, offset.z);
		renderer.submit(state, pose, collector, new CameraRenderState());
		check(submitted[0] != null, "The renderer never submitted the player model");
		var model = renderer.getModel();
		model.setupAnim(state);
		pose.last().pose().set(submitted[0]);
		model.root().translateAndRotate(pose);
		Matrix4f root = new Matrix4f(pose.last().pose());
		Vec3 up = new Vec3(root.transformDirection(new Vector3f(0, -1, 0)).normalize());
		Vec3 body = new Vec3(root.transformDirection(new Vector3f(0, 0, -1)).normalize());
		model.head.translateAndRotate(pose);
		Vec3 head = new Vec3(pose.last().pose().transformDirection(new Vector3f(0, 0, -1)).normalize());
		Vec3 look = CubeFlight.viewLook(player, partial, player.getViewVector(partial));
		double error = head.distanceTo(look);
		check(error < HEAD_TOLERANCE, "The rendered head looked away from targeting at " + partial + ": " + head + " / " + look);
		return new Sample(up, body, foot(root, model.leftLeg), foot(root, model.rightLeg), error);
	}

	private static Vec3 foot(Matrix4f root, ModelPart leg) {
		PoseStack pose = new PoseStack();
		pose.last().pose().set(root);
		leg.translateAndRotate(pose);
		return new Vec3(pose.last().pose().transformPosition(0, 12.0F / 16.0F, 0, new Vector3f()));
	}

	private static Vec3 heading(float yaw) {
		double radians = Math.toRadians(yaw);
		return new Vec3(-Math.sin(radians), 0, Math.cos(radians));
	}

	private static void aim(LocalPlayer player, float yaw, float pitch) {
		player.setYRot(yaw);
		player.yRotO = player.yHeadRot = player.yHeadRotO = player.yBodyRot = player.yBodyRotO = yaw;
		player.setXRot(pitch);
		player.xRotO = pitch;
	}

	private static void prepare(ClientGameTestContext context, TestSingleplayerContext world, int face, int place) {
		world.getServer().runOnServer(server -> {
			var player = server.getPlayerList().getPlayers().getFirst();
			var level = player.level();
			SeamLayout layout = SeamLayout.of(level);
			int x = layout.offsetX(face) + (place == 0 ? 0 : layout.radius - 12);
			int z = place == 2 ? layout.radius - 12 : 0;
			int y = layout.centerY + layout.radius + 25;
			for (BlockPos pos : BlockPos.betweenClosed(x - 6, y - 1, z - 6, x + 6, y + 6, z + 6)) {
				level.setBlock(pos, pos.getY() == y - 1 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 3);
			}
			player.setGameMode(GameType.CREATIVE);
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
			player.setDeltaMovement(Vec3.ZERO);
			player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			player.inventoryMenu.sendAllDataToRemote();
			player.connection.teleport(x + 0.5, y, z + 0.5, 0, 0);
		});
		world.getConnection().waitForClientboundPackets();
		world.getConnection().waitForChunksDownload();
		context.runOnClient(client -> {
			client.player.setDeltaMovement(Vec3.ZERO);
			CubeFlight.reset();
			CubeFlight.tick(client.player);
		});
		context.waitTicks(24);
		context.runOnClient(client -> check(client.player.onGround(),
			"The model fixture did not reach the ground on face " + face + " / " + place + ": " + client.player.position()
				+ " velocity=" + client.player.getDeltaMovement() + " flying=" + client.player.getAbilities().flying
				+ " gliding=" + client.player.isFallFlying() + " noGravity=" + client.player.isNoGravity()));
	}

	private static void record(List<String> trace, int face, int place, CameraType camera, String phase, float partial, Sample sample) {
		trace.add(String.format(Locale.ROOT, "%d,%d,%s,%s,%.2f,%.9f,%.9f,%.9f,%.9f",
			face, place, camera, phase, partial, sample.up.y, sample.leftFoot.y, sample.rightFoot.y, sample.headError));
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
