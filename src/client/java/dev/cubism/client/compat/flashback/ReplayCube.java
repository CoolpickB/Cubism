package dev.cubism.client.compat.flashback;

import dev.cubism.client.compat.flashback.mixin.ChunkMapInvoker;
import dev.cubism.cube.SeamLayout;
import dev.cubism.network.CubeNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import java.util.Map;
import net.minecraft.resources.ResourceKey;

/**
 * Flashback 回放的立方体。回放服务端把录制的区块保存在使用空生成器的维度中，并且像对待平坦世界一样
 * 只向观看者发送其周围的区块。有了录制的形状，追踪还会发送观看者隔着接缝所看到的区块。
 * 仅在 Flashback 存在时才加载此类。
 */
public final class ReplayCube {
	private ReplayCube() {}

	/** 为回放服务端的维度设置录制中保存的形状。在回放服务端线程上运行。 */
	public static void apply(MinecraftServer server, CubeNetworking.SeamPayload seam) {
		Map<ResourceKey<Level>, SeamLayout> layouts = seam.layouts();
		for (ServerLevel level : server.getAllLevels()) {
			apply(level, layouts.get(level.dimension()));
		}
	}

	private static void apply(ServerLevel level, @Nullable SeamLayout layout) {
		SeamLayout.setRecorded(level, layout);
		// 观看者可能已在该维度中，其视野是追踪在没有形状时生成的。
		ChunkMapInvoker chunkMap = (ChunkMapInvoker) level.getChunkSource().chunkMap;
		for (ServerPlayer player : level.players()) {
			chunkMap.cubism$updateChunkTracking(player);
		}
	}
}
