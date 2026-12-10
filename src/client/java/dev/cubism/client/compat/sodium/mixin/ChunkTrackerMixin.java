package dev.cubism.client.compat.sodium.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTracker;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Sodium 只在区块的 8 个相邻区块都有方块和光照数据时才绘制它。面的条带之外不会加载区块，
 * 所以条带最外一行从未被绘制。那一行是空气，只有在棱上方接近建筑高度处例外，那里
 * 楔形比条带更宽，放置的方块会一直不可见。位于所有区域之外的相邻区块视为已就绪。
 */
@Mixin(value = ChunkTracker.class, remap = false)
public abstract class ChunkTrackerMixin {
	@WrapOperation(method = "updateMerged", at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/Long2IntOpenHashMap;get(J)I", ordinal = 1))
	private int cubism$readyPastStrip(Long2IntOpenHashMap statuses, long pos, Operation<Integer> original) {
		SeamLayout layout = SeamClient.layout;
		if (layout != null) {
			int x = ChunkPos.getX(pos) * 16 + 8;
			int z = ChunkPos.getZ(pos) * 16 + 8;
			if (layout.regionAt(x, z) < 0) {
				return 3;
			}
		}
		return original.call(statuses, pos);
	}
}
