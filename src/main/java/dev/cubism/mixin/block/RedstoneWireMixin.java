package dev.cubism.mixin.block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.seam.SeamContact;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.RedstoneWireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 红石粉会越过接缝连接红石粉。从一个面看，下一个面边缘的红石粉位于下一级台阶的边缘方块的侧面上，
 * 因此两条线的连接方式与原版中红石粉向下一级台阶连接的方式相同。
 */
@Mixin(RedstoneWireBlock.class)
public abstract class RedstoneWireMixin {
	@WrapOperation(
		method = {
			"getConnectingSide(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;Z)Lnet/minecraft/world/level/block/state/properties/RedstoneSide;",
			"shouldConnectTo(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Z"
		},
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/BlockGetter;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;")
	)
	private static BlockState cubism$dustAcrossSeam(BlockGetter level, BlockPos pos, Operation<BlockState> original) {
		return SeamContact.wire(level, pos, original.call(level, pos));
	}

	/** 越过接缝低一级或高一级的红石粉会得知此红石粉改变了形状，并反向连接。 */
	@WrapOperation(
		method = "updateIndirectNeighbourShapes",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/LevelAccessor;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;")
	)
	private BlockState cubism$indirectAcrossSeam(LevelAccessor level, BlockPos pos, Operation<BlockState> original) {
		return SeamContact.wire(level, pos, original.call(level, pos));
	}

	/** 越过接缝低一级或高一级的红石粉会得知此红石粉被放置或移除，并重新获取能量。 */
	@WrapOperation(
		method = "checkCornerChangeAt",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;")
	)
	private BlockState cubism$cornerAcrossSeam(Level level, BlockPos pos, Operation<BlockState> original) {
		return SeamContact.wire(level, pos, original.call(level, pos));
	}
}
