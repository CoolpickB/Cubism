package dev.cubism.neoforge;

import dev.cubism.CubismMod;
import dev.cubism.network.CubeNetworking;
import dev.cubism.seam.ItemAim;
import dev.cubism.time.CubeTime;
import dev.cubism.worldgen.PlanetMap;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.configuration.ServerConfigurationPacketListener;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.ClockAdjustment;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.SleepFinishedTimeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.configuration.ICustomConfigurationTask;
import net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.function.Consumer;

@Mod(CubismMod.MOD_ID)
public final class CubismNeoForge {
	public CubismNeoForge(IEventBus modBus) {
		modBus.addListener((RegisterEvent event) -> {
			if (CubismMod.REGISTRIES.contains(event.getRegistryKey())) {
				CubismMod.register(event.getRegistryKey());
			}
		});
		modBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
			for (CubismMod.TabEntry entry : CubismMod.tabEntries()) {
				if (entry.tab().equals(event.getTabKey())) {
					event.insertAfter(new ItemStack(entry.after()), new ItemStack(entry.item()), CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
				}
			}
		});
		modBus.addListener(CubismNeoForge::registerPayloads);
		modBus.addListener((RegisterConfigurationTasksEvent event) -> {
			if (CubeNetworking.hasCube(ServerLifecycleHooks.getCurrentServer())) {
				event.register(new ProtocolTask(event.getListener()));
			}
		});

		NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent event) -> CubismMod.registerCommands(event.getDispatcher()));
		NeoForge.EVENT_BUS.addListener((ChunkEvent.Load event) -> {
			if (event.getLevel() instanceof ServerLevel level) {
				CubismMod.onChunkLoad(level, event.getChunk());
			}
		});
		NeoForge.EVENT_BUS.addListener((LevelTickEvent.Post event) -> {
			if (event.getLevel() instanceof ServerLevel level) {
				CubismMod.onLevelTickEnd(level);
			}
		});
		NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> PlanetMap.clear());
		NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
			if (event.getEntity() instanceof ServerPlayer player) {
				CubeNetworking.onJoin(player, player.level().getServer());
			}
		});
		// On Fabric, ServerLevelMixin wraps the wake-up call that NeoForge replaces with this event.
		NeoForge.EVENT_BUS.addListener((SleepFinishedTimeEvent event) -> {
			ServerLevel level = (ServerLevel) event.getLevel();
			long clockTicks = level.getServer().clockManager().getInstance(level.dimensionType().defaultClock().orElseThrow()).totalTicks();
			int ticks = CubeTime.ticksToSleeperMorning(level, clockTicks);
			if (ticks >= 0) {
				event.setAdjustment(new ClockAdjustment.Relative(ticks));
			}
		});
	}

	/**
	 * The payloads are optional so that a client without Cubism can still join a server without a cube, as on Fabric.
	 * {@link ProtocolTask} turns it away from a cube world with a message. The client handlers are in
	 * {@link dev.cubism.neoforge.client.CubismNeoForgeClient}.
	 */
	private static void registerPayloads(RegisterPayloadHandlersEvent event) {
		PayloadRegistrar registrar = event.registrar("1").optional();
		registrar.configurationToClient(CubeNetworking.ProtocolPayload.TYPE, CubeNetworking.ProtocolPayload.CODEC);
		registrar.playToServer(CubeNetworking.ItemEyePayload.TYPE, CubeNetworking.ItemEyePayload.CODEC,
			(payload, context) -> ItemAim.receive(context.player(), payload.sequence(), payload.offset()));
		registrar.playToClient(CubeNetworking.SeamPayload.TYPE, CubeNetworking.SeamPayload.CODEC);
		registrar.playToClient(CubeNetworking.MovingBlockPayload.TYPE, CubeNetworking.MovingBlockPayload.CODEC);
		registrar.playToClient(CubeNetworking.PlanetPayload.TYPE, CubeNetworking.PlanetPayload.CODEC);
	}

	/** Sends the protocol version while the client configures, or turns away a client without Cubism. */
	private record ProtocolTask(ServerConfigurationPacketListener listener) implements ICustomConfigurationTask {
		private static final ConfigurationTask.Type TYPE = new ConfigurationTask.Type(Identifier.fromNamespaceAndPath(CubismMod.MOD_ID, "protocol"));

		@Override
		public void run(Consumer<CustomPacketPayload> sender) {
			if (!this.listener.hasChannel(CubeNetworking.ProtocolPayload.TYPE)) {
				this.listener.disconnect(CubeNetworking.missingModMessage());
				return;
			}
			sender.accept(CubeNetworking.protocolPayload());
			this.listener.finishCurrentTask(TYPE);
		}

		@Override
		public ConfigurationTask.Type type() {
			return TYPE;
		}
	}
}
