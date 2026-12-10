package dev.cubism.client;

import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/** 在不卸载区块的情况下，把区块移入或移出原版客户端区块存储。 */
public interface SeamChunkStorageAccess {
	/**
	 * 当环形存储某个槽中的区块属于接缝存储时（参见 {@link SeamClient#isSeamChunk}），将其取出并返回。
	 * 当槽为空或其区块保留时返回 null。
	 */
	@Nullable LevelChunk cubism$detachIfSeam(int index, int centerX, int centerZ, int radius);

	void cubism$attach(LevelChunk chunk);

	int cubism$slotCount();
}
