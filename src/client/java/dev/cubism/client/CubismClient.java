package dev.cubism.client;

import dev.cubism.client.debug.DebugLight;
import dev.cubism.client.debug.LoadTraceClient;
import dev.cubism.client.render.CubeSky;
import dev.cubism.client.render.SeamRenderer;
import dev.cubism.cube.SeamLayout;
import dev.cubism.debug.LoadTrace;
import dev.cubism.network.CubeNetworking;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Screenshot;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.multiplayer.ClientLevel;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;

import java.io.File;

public class CubismClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		LoadTrace.enabled |= ClientConfig.traceLoads;
		CubeSky.init();
		// 调试：把接下来几秒的追踪写入 logs/cubism-load-<time>.log，包含 DebugTrace 的行。
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
			ClientCommands.literal("cubetrace").then(ClientCommands.argument("seconds", IntegerArgumentType.integer(1, 600)).executes(context -> {
				LoadTrace.enabled = true;
				LoadTraceClient.begin("/cubetrace");
				LoadTrace.endAfter(IntegerArgumentType.getInteger(context, "seconds") * 1000L);
				context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("Tracing to logs/cubism-load-*.log"));
				return 1;
			}))));
		if (ClientConfig.debugCommands) {
			ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
				ClientCommands.literal("cubelight").executes(context -> DebugLight.print())));
			ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
				ClientCommands.literal("cubevoxy").then(ClientCommands.literal("hide").then(
					ClientCommands.argument("mode", IntegerArgumentType.integer(0, 2)).executes(context -> {
						ClientConfig.voxyHide = IntegerArgumentType.getInteger(context, "mode");
						return 1;
					}))).then(ClientCommands.literal("only").then(
					ClientCommands.argument("face", IntegerArgumentType.integer(-1, 6)).executes(context -> {
						ClientConfig.voxyOnly = IntegerArgumentType.getInteger(context, "face");
						return 1;
					}))).then(ClientCommands.literal("voxel").then(ClientCommands.argument("x", IntegerArgumentType.integer())
					.then(ClientCommands.argument("y", IntegerArgumentType.integer()).then(ClientCommands.argument("z", IntegerArgumentType.integer())
					.executes(context -> {
						// 也写入日志，以便能从日志中读回这些行。
						for (String line : dev.cubism.client.compat.voxy.VoxyFaces.describe(IntegerArgumentType.getInteger(context, "x"),
							IntegerArgumentType.getInteger(context, "y"), IntegerArgumentType.getInteger(context, "z"))) {
							context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal(line));
							org.slf4j.LoggerFactory.getLogger("cubism").info("cubevoxy voxel {}", line);
						}
						return 1;
					})))))));
		}

		net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking.registerGlobalReceiver(CubeNetworking.ProtocolPayload.TYPE, (payload, context) -> {
			if (payload.version() != CubeNetworking.PROTOCOL_VERSION) {
				context.responseSender().disconnect(net.minecraft.network.chat.Component.translatable(
					"cubism.disconnect.protocol", payload.modVersion(), CubeNetworking.modVersion()
				));
			}
		});

		ClientPlayNetworking.registerGlobalReceiver(CubeNetworking.SeamPayload.TYPE, (payload, context) -> {
			SeamClient.seam = payload;
			SeamLayout.setClient(payload.layouts());
			ClientLevel level = context.client().level;
			SeamClient.layout = level == null ? null : SeamLayout.of(level);
		});

		ClientPlayNetworking.registerGlobalReceiver(CubeNetworking.PlanetPayload.TYPE, (payload, context) -> context.client().execute(() -> dev.cubism.client.render.PlanetView.load(payload.data())));
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> dev.cubism.client.render.PlanetView.clear());

		// 旧维度的接缝区块属于另一个立方体，或不属于任何立方体。
		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> {
			SeamRenderer.clear();
			SeamClient.layout = SeamLayout.of(level);
		});

		ClientPlayNetworking.registerGlobalReceiver(CubeNetworking.MovingBlockPayload.TYPE, (payload, context) -> {
			ClientLevel level = context.client().level;
			if (level == null) {
				return;
			}
			BlockPos pos = payload.pos();
			// 客户端自己运行的移动已经有其移动中的方块。新建一个会让动画重新开始。
			if (level.getBlockEntity(pos) instanceof PistonMovingBlockEntity own && own.getMovedState() == payload.movedState()
				&& own.getDirection() == payload.direction() && own.isExtending() == payload.extending()) {
				return;
			}
			// 该载荷在同一刻的方块更新之前到达。
			level.setBlock(pos, payload.pistonState(), Block.UPDATE_CLIENTS);
			level.setBlockEntity(MovingPistonBlock.newMovingBlockEntity(
				pos, payload.pistonState(), payload.movedState(), payload.direction(), payload.extending(), payload.source()
			));
		});

		if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
			// 让测试脚本无需按键即可截取游戏截图：在游戏目录中创建 screenshot.request。
			ClientTickEvents.END_CLIENT_TICK.register(client -> {
				File request = new File(client.gameDirectory, "screenshot.request");
				if (request.delete()) {
					Screenshot.grab(client, false);
				}
			});
		}

		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			LoadTrace.end("disconnected");
			SeamClient.layout = null;
			SeamClient.seam = null;
			SeamLayout.setClient(null);
			SeamRenderer.clear();
		});
		// 曾有原版世界在打开时带着之前那个世界的立方体，因此仅靠 DISCONNECT 还不够。INIT
		// 在服务端能发送立方体世界的布局之前到达。
		ClientPlayConnectionEvents.INIT.register((handler, client) -> {
			SeamClient.layout = null;
			SeamClient.seam = null;
			SeamLayout.setClient(null);
			SeamRenderer.clear();
			dev.cubism.client.render.PlanetView.clear();
		});
	}
}
