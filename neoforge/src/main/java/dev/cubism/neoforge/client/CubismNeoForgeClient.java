package dev.cubism.neoforge.client;

import dev.cubism.CubismMod;
import dev.cubism.client.CubismClient;
import dev.cubism.network.CubeNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * The client events. NeoForge has no event at the start of a connection or after a change of the client level, where
 * Fabric has them, so {@code ClientPacketListenerMixin} and {@code MinecraftMixin} call those two.
 */
@Mod(value = CubismMod.MOD_ID, dist = Dist.CLIENT)
public final class CubismNeoForgeClient {
	public CubismNeoForgeClient(IEventBus modBus) {
		CubismClient.init();
		modBus.addListener((RegisterClientPayloadHandlersEvent event) -> {
			event.register(CubeNetworking.ProtocolPayload.TYPE, (payload, context) -> {
				Component reason = CubismClient.protocolMismatch(payload);
				if (reason != null) {
					context.disconnect(reason);
				}
			});
			event.register(CubeNetworking.SeamPayload.TYPE, (payload, context) -> CubismClient.onSeam(payload));
			event.register(CubeNetworking.PlanetPayload.TYPE, (payload, context) -> CubismClient.onPlanet(payload));
			event.register(CubeNetworking.MovingBlockPayload.TYPE, (payload, context) -> CubismClient.onMovingBlock(payload));
		});

		NeoForge.EVENT_BUS.addListener((RegisterClientCommandsEvent event) ->
			CubismClient.registerCommands(event.getDispatcher(), (source, line) -> source.sendSuccess(() -> line, false)));
		NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> CubismClient.onDisconnect());
		if (!FMLLoader.getCurrent().isProduction()) {
			NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> CubismClient.takeRequestedScreenshot(Minecraft.getInstance()));
		}
	}
}
