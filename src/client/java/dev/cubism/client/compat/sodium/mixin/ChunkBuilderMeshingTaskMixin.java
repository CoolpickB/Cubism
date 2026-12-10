package dev.cubism.client.compat.sodium.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.sodium.ShadeSlice;
import dev.cubism.cube.SeamLayout;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.tasks.ChunkBuilderMeshingTask;
import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 区段只绘制其楔形内部或太空中的方块，参见 {@code SectionCompilerMixin}，并告诉切片它正在渲染
 * 哪个方块，以决定其各个面的明暗。
 */
@Mixin(value = ChunkBuilderMeshingTask.class, remap = false)
public abstract class ChunkBuilderMeshingTaskMixin {
	@WrapOperation(
		method = "execute",
		at = @At(
			value = "INVOKE",
			target = "Lnet/caffeinemc/mods/sodium/client/world/LevelSlice;getBlockState(III)Lnet/minecraft/world/level/block/state/BlockState;"
		)
	)
	private BlockState cubism$skipOutsideWedge(LevelSlice slice, int x, int y, int z, Operation<BlockState> original) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return original.call(slice, x, y, z);
		}
		if (!layout.drawsBlock(x, y, z)) {
			return Blocks.AIR.defaultBlockState();
		}
		((ShadeSlice) (Object) slice).cubism$setShadePos(x, y, z);
		return original.call(slice, x, y, z);
	}
}
