package dev.cubism.mixin.mob;

import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在楔形之外，面区域只有被清空的空气，因此通往越过接缝的目标的路径会在对角线处终止。
 * 寻路器从拥有这些方块的面读取它们。这些方块保留其自身所在面的朝向，对完整方块来说这是精确的。
 */
@Mixin(PathNavigationRegion.class)
public abstract class PathNavigationRegionMixin {
	@Shadow @Final protected Level level;

	@Shadow
	public abstract BlockState getBlockState(BlockPos pos);

	@Shadow
	public abstract FluidState getFluidState(BlockPos pos);

	@Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
	private void cubism$blockAcrossSeam(BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
		BlockPos owner = this.cubism$owner(pos);
		if (owner != null) {
			cir.setReturnValue(this.getBlockState(owner));
		}
	}

	@Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
	private void cubism$fluidAcrossSeam(BlockPos pos, CallbackInfoReturnable<FluidState> cir) {
		BlockPos owner = this.cubism$owner(pos);
		if (owner != null) {
			cir.setReturnValue(this.getFluidState(owner));
		}
	}

	// 该区域只复制路径周围的区块，而所有者坐标位于另一个面区域中。
	@Inject(method = "getChunk(II)Lnet/minecraft/world/level/chunk/ChunkAccess;", at = @At("RETURN"), cancellable = true)
	private void cubism$loadedChunkOutsideRegion(int chunkX, int chunkZ, CallbackInfoReturnable<ChunkAccess> cir) {
		if (cir.getReturnValue() instanceof EmptyLevelChunk && SeamLayout.of(this.level) != null) {
			LevelChunk chunk = this.level.getChunkSource().getChunkNow(chunkX, chunkZ);
			if (chunk != null) {
				cir.setReturnValue(chunk);
			}
		}
	}

	/** 真实方块的位置；当该位置在其楔形内或不在任何区域中时为 null。 */
	@Unique
	private @Nullable BlockPos cubism$owner(BlockPos pos) {
		SeamLayout layout = SeamLayout.of(this.level);
		BlockPos owner = layout == null ? pos : SeamInteraction.owner(layout, pos);
		return owner == pos ? null : owner;
	}
}
