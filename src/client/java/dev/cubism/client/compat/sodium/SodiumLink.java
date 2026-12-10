package dev.cubism.client.compat.sodium;

import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTrackerHolder;
import net.minecraft.client.multiplayer.ClientLevel;

/** 调用 Sodium。仅在安装了 Sodium 时才会执行到。 */
public final class SodiumLink {
	private SodiumLink() {}

	/**
	 * 告知 Sodium 的区块跟踪器某个接缝区块已有方块数据。Sodium 原本在被接缝区块存储
	 * 替换掉的代码中得知这一点，并且只在区块同时具有方块数据和光照数据后才绘制它。
	 */
	public static void blockData(ClientLevel level, int chunkX, int chunkZ) {
		ChunkTrackerHolder.get(level).onChunkStatusAdded(chunkX, chunkZ, 1);
	}

	/** 当 Sodium 绘制该区块时为 true：它及其八个相邻区块都具有方块数据和光照数据。 */
	public static boolean isReady(ClientLevel level, int chunkX, int chunkZ) {
		return ChunkTrackerHolder.get(level).getReadyChunks().contains(net.minecraft.world.level.ChunkPos.pack(chunkX, chunkZ));
	}
}
