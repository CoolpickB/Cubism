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
	 * 本类中载荷的版本。当某个载荷改变其格式时提高它，这样格式不同的客户端和
	 * 服务器会带着消息拒绝加入，而不是在游戏中读取载荷失败。
	 */
	public static final int PROTOCOL_VERSION = 1;

	/** 在客户端配置期间发送。协议版本不同的客户端会离开，见 {@link #PROTOCOL_VERSION}。 */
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

	/** 一次物品使用时摄像机的眼睛位置，以相对于脚部的偏移表示。见 {@link ItemAim}。 */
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
	 * 告知客户端服务器每个立方体 level 的立方体形状。不在其中的 level 没有立方体，
	 * 例如在立方体下界出现之前创建的世界中的原版下界。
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

		/** 各立方体的布局，按服务器构建它们的方式构建。 */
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

	/** 用于太空视图的表面粗略地图，见 {@link dev.cubism.worldgen.PlanetMap}。 */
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
	 * 接缝旁边的移动中的活塞方块。客户端会自行运行活塞移动，但它看不到接缝另一侧的
	 * 方块，因此无法生成来自下一个面或去往下一个面的移动方块。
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
	 * 在 level 刻结束时发送移动方块。活塞方块事件在运行时发出，客户端
	 * 自行运行移动，这会结束或移除它在活塞前方找到的移动方块。在事件之前
	 * 到达的移动方块会丢失。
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
	 * 在加入、重生或切换维度时，随 level 信息一起发送立方体的形状。ServerReplay 把录制的
	 * 每个快照构建为一次独立的加入，加入事件看不到它，并且它只记录经过
	 * 玩家连接的内容。没有此载荷的回放会显示一排六个楔形。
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
				// 不翻译：没有 Cubism 的客户端没有它的任何翻译。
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
				// 地图在后台生成，准备好后再发出。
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
