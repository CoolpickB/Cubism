package dev.cubism.mixin.item;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 越过接缝时，被点击面旁边的方块可能位于被点击方块的楔形之外。流体会转到所有者坐标，
 * 就像 {@code BlockPlaceContextMixin} 中放置的方块那样。在楔形之外，客户端会拒绝放置流体，因此不会播放声音，
 * 而服务端会把放置者听到的声音交给客户端播放。
 */
@Mixin(BucketItem.class)
public abstract class BucketItemMixin {
	@ModifyExpressionValue(method = "use", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;relative(Lnet/minecraft/core/Direction;)Lnet/minecraft/core/BlockPos;"))
	private BlockPos cubism$besideAcrossSeam(BlockPos pos, @Local(argsOnly = true) Level level) {
		SeamLayout layout = SeamLayout.of(level);
		return layout == null ? pos : SeamInteraction.owner(layout, pos);
	}
}
