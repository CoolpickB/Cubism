package dev.cubism.fabric;

import dev.cubism.CubismMod;
import dev.cubism.network.CubeNetworking;
import dev.cubism.seam.ItemAim;
import dev.cubism.worldgen.PlanetMap;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.world.level.levelgen.GenerationStep;

public final class CubismFabric implements ModInitializer {
	@Override
	public void onInitialize() {
		CubismMod.REGISTRIES.forEach(CubismMod::register);
		for (CubismMod.TabEntry entry : CubismMod.tabEntries()) {
			CreativeModeTabEvents.modifyOutputEvent(entry.tab()).register(output -> output.insertAfter(entry.after(), entry.item()));
		}
		BiomeModifications.addFeature(BiomeSelectors.all(), GenerationStep.Decoration.RAW_GENERATION, CubismMod.CORE_CAVERN);

		PayloadTypeRegistry.clientboundConfiguration().register(CubeNetworking.ProtocolPayload.TYPE, CubeNetworking.ProtocolPayload.CODEC);
		ServerConfigurationConnectionEvents.CONFIGURE.register((handler, server) -> {
			if (!CubeNetworking.hasCube(server)) {
				return;
			}
			if (!ServerConfigurationNetworking.canSend(handler, CubeNetworking.ProtocolPayload.TYPE)) {
				handler.disconnect(CubeNetworking.missingModMessage());
				return;
			}
			ServerConfigurationNetworking.send(handler, CubeNetworking.protocolPayload());
		});
		PayloadTypeRegistry.serverboundPlay().register(CubeNetworking.ItemEyePayload.TYPE, CubeNetworking.ItemEyePayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(CubeNetworking.ItemEyePayload.TYPE, (payload, context) -> ItemAim.receive(context.player(), payload.sequence(), payload.offset()));
		PayloadTypeRegistry.clientboundPlay().register(CubeNetworking.SeamPayload.TYPE, CubeNetworking.SeamPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(CubeNetworking.MovingBlockPayload.TYPE, CubeNetworking.MovingBlockPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(CubeNetworking.PlanetPayload.TYPE, CubeNetworking.PlanetPayload.CODEC);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> PlanetMap.clear());
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> CubeNetworking.onJoin(handler.getPlayer(), server));

		CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> CubismMod.registerCommands(dispatcher));
		ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> CubismMod.onChunkLoad(level, chunk));
		ServerTickEvents.END_LEVEL_TICK.register(CubismMod::onLevelTickEnd);
	}
}
