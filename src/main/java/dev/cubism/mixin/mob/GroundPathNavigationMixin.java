package dev.cubism.mixin.mob;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GroundPathNavigation.class)
public abstract class GroundPathNavigationMixin {
	/**
	 * 越过接缝的目标位于生物的楔形之外，那里的存储是被清空的空气。原版对地表的搜索在该列中找不到方块，
	 * 于是返回世界顶部，生物就会尽可能地向高处爬。目标是实体的位置，它本来就在地表上。
	 */
	@WrapOperation(method = "createPath(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/pathfinder/Path;", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/navigation/GroundPathNavigation;findSurfacePosition(Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/core/BlockPos;"))
	private BlockPos cubism$keepTargetAcrossSeam(GroundPathNavigation navigation, LevelChunk chunk, BlockPos pos, int reachRange, Operation<BlockPos> original) {
		SeamLayout layout = SeamLayout.of(chunk.getLevel());
		return layout != null && !layout.insideWedge(pos.getX(), pos.getY(), pos.getZ()) ? pos : original.call(navigation, chunk, pos, reachRange);
	}
}
