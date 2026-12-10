package dev.cubism.fabric.client;

import dev.cubism.client.CubismClient;
import dev.cubism.network.CubeNetworking;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;

public final class CubismFabricClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		CubismClient.init();
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> CubismClient.registerCommands(dispatcher, FabricClientCommandSource::sendFeedback));

		ClientConfigurationNetworking.registerGlobalReceiver(CubeNetworking.ProtocolPayload.TYPE, (payload, context) -> {
			Component reason = CubismClient.protocolMismatch(payload);
			if (reason != null) {
				context.responseSender().disconnect(reason);
			}
		});
		ClientPlayNetworking.registerGlobalReceiver(CubeNetworking.SeamPayload.TYPE, (payload, context) -> CubismClient.onSeam(payload));
		ClientPlayNetworking.registerGlobalReceiver(CubeNetworking.PlanetPayload.TYPE, (payload, context) -> CubismClient.onPlanet(payload));
		ClientPlayNetworking.registerGlobalReceiver(CubeNetworking.MovingBlockPayload.TYPE, (payload, context) -> CubismClient.onMovingBlock(payload));

		ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> CubismClient.onLevelChange(level));
		ClientPlayConnectionEvents.INIT.register((handler, client) -> CubismClient.onConnectionStart());
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> CubismClient.onDisconnect());
		if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
			ClientTickEvents.END_CLIENT_TICK.register(CubismClient::takeRequestedScreenshot);
		}
	}
}
