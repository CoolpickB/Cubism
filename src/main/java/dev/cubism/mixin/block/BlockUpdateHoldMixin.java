package dev.cubism.mixin.block;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 接缝旁的方块可以立在下一个面的方块上：面的边缘行上的铁轨立在其相邻面的边缘方块上。
 * 当那个区块未加载时，支撑方块读取为空气，任何更新都会使铁轨掉落。
 * 由于原版不会更新未加载区块旁的方块，更新会等到该区块加载后再进行。
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockUpdateHoldMixin {
	@Inject(method = "handleNeighborChanged", at = @At("HEAD"), cancellable = true)
	private void cubism$holdNeighborChange(Level level, BlockPos pos, Block block, @Nullable Orientation orientation, boolean movedByPiston, CallbackInfo ci) {
		if (cubism$ownerMissing(level, pos)) {
			ci.cancel();
		}
	}

	@Inject(method = "updateShape", at = @At("HEAD"), cancellable = true)
	private void cubism$holdShapeUpdate(
		LevelReader level, ScheduledTickAccess ticks, BlockPos pos, Direction direction, BlockPos neighbourPos, BlockState neighbourState, RandomSource random,
		CallbackInfoReturnable<BlockState> cir
	) {
		if (cubism$ownerMissing(level, pos)) {
			cir.setReturnValue((BlockState) (Object) this);
		}
	}

	@Unique
	private static boolean cubism$ownerMissing(LevelReader level, BlockPos pos) {
		if (!(level instanceof ServerLevel serverLevel)) {
			return false;
		}
		SeamLayout layout = SeamLayout.of(serverLevel);
		return layout != null && SeamInteraction.ownerMissing(serverLevel, layout, new AABB(pos).inflate(1.0));
	}
}
