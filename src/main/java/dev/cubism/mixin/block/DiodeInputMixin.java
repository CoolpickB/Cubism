package dev.cubism.mixin.block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.seam.SeamContact;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ComparatorBlock;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 中继器或比较器把它身后越过接缝的方块读取为拥有该坐标的面上的方块。
 * 红石粉和箱子无法旋转 90 度，因此它们旋转后的状态是空气，红石粉的能量和箱子的填充度就会丢失。
 */
@Mixin({DiodeBlock.class, ComparatorBlock.class})
public abstract class DiodeInputMixin {
	@WrapOperation(
		method = "getInputSignal",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;")
	)
	private BlockState cubism$inputAcrossSeam(Level level, BlockPos pos, Operation<BlockState> original) {
		return SeamContact.touched(level, pos, original.call(level, pos));
	}
}
