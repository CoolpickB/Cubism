package dev.cubism.client;

import java.util.Collection;
import net.minecraft.world.level.chunk.LevelChunk;

/** 客户端区块缓存在原版存储之外保存的相邻面的区块。 */
public interface SeamChunkCacheAccess {
	Collection<LevelChunk> cubism$seamChunks();
}
