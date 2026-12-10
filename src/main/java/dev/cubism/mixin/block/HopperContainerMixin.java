package dev.cubism.mixin.block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamContact;
import dev.cubism.seam.TurnedContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 面向越过接缝的容器的漏斗或投掷器会接触到拥有该坐标的面上的容器。
 * 被清空的位置没有方块实体，而箱子无法旋转 90 度，因此它被读取为空气。
 */
@Mixin(HopperBlockEntity.class)
public abstract class HopperContainerMixin {
	@WrapOperation(
		method = "getContainerAt(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;DDD)Lnet/minecraft/world/Container;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/HopperBlockEntity;getBlockContainer(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/Container;")
	)
	private static @Nullable Container cubism$containerAcrossSeam(Level level, BlockPos pos, BlockState state, Operation<Container> original) {
		BlockPos owner = SeamContact.loadedOwner(level, pos);
		if (owner == null) {
			return original.call(level, pos, state);
		}
		Container container = original.call(level, owner, level.getBlockState(owner));
		if (!(container instanceof WorldlyContainer sided)) {
			return container;
		}
		return new TurnedContainer(sided, SeamLayout.of(level).motionBetween(pos.getX(), owner.getX()));
	}
}
