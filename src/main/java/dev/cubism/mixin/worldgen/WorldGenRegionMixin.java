package dev.cubism.mixin.worldgen;

import dev.cubism.CubismMod;
import dev.cubism.worldgen.structure.FeatureTransaction;
import dev.cubism.cube.SeamLayout;
import dev.cubism.debug.StructureAudit;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 面楔形之外的空间在存储中为空，但在立方体中它是其他面的地形。地物
 * 看到的是该地形的简化版本：立方体表面以下为石头，以上为空气。地物不能在
 * 那里写入，因此不会有东西长在楔形壁上或溢入另一个面的空间。
 */
@Mixin(WorldGenRegion.class)
public abstract class WorldGenRegionMixin {
	@Shadow public abstract ServerLevel getLevel();

	@Unique private @Nullable SeamLayout seamLayout;
	@Unique private boolean seamChecked;

	@Unique
	private @Nullable SeamLayout cubism$layout() {
		if (!this.seamChecked) {
			this.seamLayout = SeamLayout.of(this.getLevel());
			this.seamChecked = true;
		}
		return this.seamLayout;
	}

	@Unique
	private @Nullable BlockState cubism$outsideState(BlockPos pos) {
		SeamLayout layout = this.cubism$layout();
		if (layout == null || layout.insideWedge(pos.getX(), pos.getY(), pos.getZ())) {
			return null;
		}
		return layout.belowCubeSurface(pos.getX(), pos.getY(), pos.getZ()) ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
	}

	@Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
	private void cubism$outsideBlock(BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
		BlockState state = this.cubism$outsideState(pos);
		if (state != null) {
			// 在这里读到石头的地物会不写入就跳过该格，就像冰山对海面下的假石头
			// 所做的那样。对于切割测试，这算作一次被拒绝的写入。
			FeatureTransaction transaction = state.is(Blocks.STONE) ? FeatureTransaction.open() : null;
			if (transaction != null) {
				transaction.refused(pos);
			}
			cir.setReturnValue(state);
		}
	}

	@Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
	private void cubism$outsideFluid(BlockPos pos, CallbackInfoReturnable<FluidState> cir) {
		if (this.cubism$outsideState(pos) != null) {
			cir.setReturnValue(Fluids.EMPTY.defaultFluidState());
		}
	}

	@Inject(method = "setBlock", at = @At("HEAD"), cancellable = true)
	private void cubism$noWriteOutside(BlockPos pos, BlockState state, int flags, int updateLimit, CallbackInfoReturnable<Boolean> cir) {
		FeatureTransaction transaction = this.cubism$layout() == null ? null : FeatureTransaction.open();
		boolean outside = this.cubism$outsideState(pos) != null;
		if (StructureAudit.ENABLED && this.cubism$layout() != null) {
			StructureAudit.write(pos, !outside);
		}
		if (outside) {
			if (transaction != null) {
				transaction.refused(pos);
			}
			cir.setReturnValue(false);
		} else if (transaction != null) {
			transaction.accepted(pos, ((WorldGenRegion) (Object) this).getBlockState(pos));
		}
	}
}
