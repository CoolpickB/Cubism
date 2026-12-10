package dev.cubism.mixin.worldgen;

import dev.cubism.worldgen.VanillaHeights;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.placement.HeightRangePlacement;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/**
 * 被立方体的层拉伸的高度范围会获得更多放置次数，被压缩的则更少，这样其中的矿石和
 * 其他地物能保持其原版密度。
 */
@Mixin(HeightRangePlacement.class)
public abstract class HeightRangePlacementMixin {
	@Shadow
	@Final
	private HeightProvider height;

	@Inject(method = "modify", at = @At("HEAD"), cancellable = true)
	private void cubism$keepDensity(PlacementContext context, RandomSource random, BlockPos origin, Consumer<BlockPos> output, CallbackInfo ci) {
		float stretch = VanillaHeights.stretch(this.height, context);
		// 原版的层不拉伸任何东西，此时区块的随机序列保持与原版相同。
		if (stretch == 1.0F) {
			return;
		}
		int count = (int) stretch;
		if (random.nextFloat() < stretch - count) {
			count++;
		}
		for (int i = 0; i < count; i++) {
			output.accept(origin.atY(this.height.sample(random, context)));
		}
		ci.cancel();
	}
}
