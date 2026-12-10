package dev.cubism.network;

import dev.cubism.CubismMod;
import dev.cubism.seam.ItemAim;
import dev.cubism.worldgen.PlanetMap;
import dev.cubism.cube.SeamLayout;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class CubeNetworking {
	private CubeNetworking() {}

	/**
	 * The version of the payloads of this class. Raise it when a payload changes its format, so that a client and a
	 * server with different formats refuse the join with a message, instead of failing to read a payload in play.
	 */
	public static final int PROTOCOL_VERSION = 1;

	/** Sent while a client configures. A client with another protocol version leaves, see {@link #PROTOCOL_VERSION}. */
	public record ProtocolPayload(int version, String modVersion) implements CustomPacketPayload {
		public static final Type<ProtocolPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CubismMod.MOD_ID, "protocol"));
		public static final StreamCodec<ByteBuf, ProtocolPayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, ProtocolPayload::version,
			ByteBufCodecs.STRING_UTF8, ProtocolPayload::modVersion,
			ProtocolPayload::new
		);

		@Override
		public Type<ProtocolPayload> type() {
			return TYPE;
		}
	}

	public static String modVersion() {
		return FabricLoader.getInstance().getModContainer(CubismMod.MOD_ID).orElseThrow().getMetadata().getVersion().getFriendlyString();
	}

	/** The eye of the camera for one item use, as an offset from the feet. See {@link ItemAim}. */
	public record ItemEyePayload(int sequence, Vec3 offset) implements CustomPacketPayload {
		public static final Type<ItemEyePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CubismMod.MOD_ID, "item_eye"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ItemEyePayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, ItemEyePayload::sequence,
			Vec3.STREAM_CODEC, ItemEyePayload::offset,
			ItemEyePayload::new
		);

		@Override
		public Type<ItemEyePayload> type() {
			return TYPE;
		}
	}

	/**
	 * Tells the client the shape of the cube of every cube level of the server. A level that is not in it has no cube,
	 * such as the vanilla Nether of a world made before the cube Nether.
	 */
	public record SeamPayload(Map<ResourceKey<Level>, SeamLayout.Shape> cubes) implements CustomPacketPayload {
		public static final Type<SeamPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CubismMod.MOD_ID, "seam"));
		private static final StreamCodec<ByteBuf, SeamLayout.Shape> SHAPE_CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, SeamLayout.Shape::diameterChunks,
			ByteBufCodecs.VAR_INT, SeamLayout.Shape::edgeRounding,
			ByteBufCodecs.VAR_INT, SeamLayout.Shape::deepslateDepth,
			ByteBufCodecs.VAR_INT, SeamLayout.Shape::coreDepth,
			ByteBufCodecs.BOOL, SeamLayout.Shape::nether,
			SeamLayout.Shape::new
		);
		public static final StreamCodec<RegistryFriendlyByteBuf, SeamPayload> CODEC = ByteBufCodecs.<RegistryFriendlyByteBuf, ResourceKey<Level>, SeamLayout.Shape, Map<ResourceKey<Level>, SeamLayout.Shape>>map(
			HashMap::new, ResourceKey.streamCodec(Registries.DIMENSION), SHAPE_CODEC
		).map(SeamPayload::new, SeamPayload::cubes);

		/** The layouts of the cubes, built as the server built them. */
		public Map<ResourceKey<Level>, SeamLayout> layouts() {
			Map<ResourceKey<Level>, SeamLayout> layouts = new HashMap<>();
			this.cubes.forEach((dimension, shape) -> layouts.put(dimension, SeamLayout.of(shape)));
			return layouts;
		}

		@Override
		public Type<SeamPayload> type() {
			return TYPE;
		}
	}

	/** The coarse map of the surface for the view from space, see {@link dev.cubism.worldgen.PlanetMap}. */
	public record PlanetPayload(byte[] data) implements CustomPacketPayload {
		public static final Type<PlanetPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CubismMod.MOD_ID, "planet"));
		public static final StreamCodec<RegistryFriendlyByteBuf, PlanetPayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.BYTE_ARRAY, PlanetPayload::data,
			PlanetPayload::new
		);

		@Override
		public Type<PlanetPayload> type() {
			return TYPE;
		}
	}

	/**
	 * A moving piston block next to a seam. The client runs piston moves itself, but it does not see the blocks across a
	 * seam, so it cannot make the moving blocks that come from or go to the next face.
	 */
	public record MovingBlockPayload(BlockPos pos, BlockState pistonState, BlockState movedState, Direction direction, boolean extending, boolean source)
		implements CustomPacketPayload {
		public static final Type<MovingBlockPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CubismMod.MOD_ID, "moving_block"));
		private static final StreamCodec<ByteBuf, BlockState> STATE = ByteBufCodecs.idMapper(Block.BLOCK_STATE_REGISTRY);
		public static final StreamCodec<RegistryFriendlyByteBuf, MovingBlockPayload> CODEC = StreamCodec.composite(
			BlockPos.STREAM_CODEC, MovingBlockPayload::pos,
			STATE, MovingBlockPayload::pistonState,
			STATE, MovingBlockPayload::movedState,
			Direction.STREAM_CODEC, MovingBlockPayload::direction,
			ByteBufCodecs.BOOL, MovingBlockPayload::extending,
			ByteBufCodecs.BOOL, MovingBlockPayload::source,
			MovingBlockPayload::new
		);

		@Override
		public Type<MovingBlockPayload> type() {
			return TYPE;
		}
	}

	private record PendingMovingBlock(ServerLevel level, MovingBlockPayload payload) {}

	private static final List<PendingMovingBlock> PENDING_MOVING_BLOCKS = new ArrayList<>();

	/**
	 * Sends the moving block at the end of the level tick. The piston block event goes out when it runs, and the client
	 * runs the move itself, which ends or removes the moving blocks that it finds in front of the piston. A moving block
	 * that came before the event would be lost.
	 */
	public static void sendMovingBlock(ServerLevel level, PistonMovingBlockEntity moving) {
		PENDING_MOVING_BLOCKS.add(new PendingMovingBlock(level, new MovingBlockPayload(
			moving.getBlockPos(), moving.getBlockState(), moving.getMovedState(), moving.getDirection(), moving.isExtending(), moving.isSourcePiston()
		)));
	}

	private static Map<ResourceKey<Level>, SeamLayout.Shape> cubes(MinecraftServer server) {
		Map<ResourceKey<Level>, SeamLayout.Shape> cubes = new HashMap<>();
		for (ServerLevel level : server.getAllLevels()) {
			SeamLayout layout = SeamLayout.of(level);
			if (layout != null) {
				cubes.put(level.dimension(), layout.shape());
			}
		}
		return cubes;
	}

	/**
	 * Sends the shape of the cube with the level info of a join, a respawn or a change of dimension. ServerReplay builds
	 * each snapshot of a recording as a join of its own that the join event does not see, and it records only what goes
	 * through the connection of the player. A replay without this payload shows six wedges in a row.
	 */
	public static void sendSeam(ServerPlayer player, MinecraftServer server) {
		Map<ResourceKey<Level>, SeamLayout.Shape> cubes = cubes(server);
		if (!cubes.isEmpty()) {
			ServerPlayNetworking.send(player, new SeamPayload(cubes));
		}
	}

	public static void register() {
		PayloadTypeRegistry.clientboundConfiguration().register(ProtocolPayload.TYPE, ProtocolPayload.CODEC);
		ServerConfigurationConnectionEvents.CONFIGURE.register((handler, server) -> {
			if (cubes(server).isEmpty()) {
				return;
			}
			if (!ServerConfigurationNetworking.canSend(handler, ProtocolPayload.TYPE)) {
				// Not translated: a client without Cubism has none of its translations.
				handler.disconnect(Component.literal("This server needs Cubism " + modVersion() + " on your client too."));
				return;
			}
			ServerConfigurationNetworking.send(handler, new ProtocolPayload(PROTOCOL_VERSION, modVersion()));
		});
		PayloadTypeRegistry.serverboundPlay().register(ItemEyePayload.TYPE, ItemEyePayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(ItemEyePayload.TYPE, (payload, context) -> ItemAim.receive(context.player(), payload.sequence(), payload.offset()));
		PayloadTypeRegistry.clientboundPlay().register(SeamPayload.TYPE, SeamPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(MovingBlockPayload.TYPE, MovingBlockPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(PlanetPayload.TYPE, PlanetPayload.CODEC);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> PlanetMap.clear());

		ServerTickEvents.END_LEVEL_TICK.register(level -> {
			if (PENDING_MOVING_BLOCKS.isEmpty()) {
				return;
			}
			PENDING_MOVING_BLOCKS.removeIf(pending -> {
				if (pending.level() != level) {
					return false;
				}
				for (ServerPlayer player : PlayerLookup.tracking(level, pending.payload().pos())) {
					ServerPlayNetworking.send(player, pending.payload());
				}
				return true;
			});
		});

		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			if (SeamLayout.of(server.overworld()) != null) {
				// The map is made in the background and goes out when it is ready.
				PlanetMap.of(server.overworld()).thenAccept(data -> server.execute(() -> {
					if (handler.getPlayer().connection == handler) {
						ServerPlayNetworking.send(handler.getPlayer(), new PlanetPayload(data));
					}
				})).exceptionally(error -> {
					org.slf4j.LoggerFactory.getLogger("cubism").error("The planet map failed", error);
					return null;
				});
			}
		});
	}
}
