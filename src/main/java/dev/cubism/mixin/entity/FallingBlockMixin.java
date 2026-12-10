package dev.cubism.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 楔形向下收窄，因此对角线上每个方块的下方都是属于下一个面的被清空空间。
 * 那里的沙砾和沙子会将下一个面的方块读取为支撑，从而保持在原位。
 */
@Mixin(FallingBlock.class)
public abstract class FallingBlockMixin {
	/**
	 * 方块刻比实体多运行到外面一个区块。在那里开始下落的沙子会变成一个服务端从不移动的实体，
	 * 而客户端会让它自行下落：落入虚空，或落入对角线之外被清空的空气中。接缝区块沿整条接缝都有这样的边缘。
	 * 该方块会等到其区块运行实体时再下落。
	 */
	@Inject(method = "tick", at = @At("HEAD"), cancellable = true)
	private void cubism$waitForEntityTicking(BlockState state, ServerLevel level, BlockPos pos, RandomSource random, CallbackInfo ci) {
		if (SeamLayout.of(level) != null && !level.isPositionEntityTicking(pos)) {
			level.scheduleTick(pos, (Block) (Object) this, 20);
			ci.cancel();
		}
	}

	@WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState cubism$supportAcrossSeam(ServerLevel level, BlockPos pos, Operation<BlockState> original) {
		SeamLayout layout = SeamLayout.of(level);
		return layout == null ? original.call(level, pos) : SeamInteraction.stateAcrossSeam(level, layout, pos);
	}
}
