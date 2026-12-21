package dev.cubism.client.mixin.navigation;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** The targeted block and fluid lines of the F3 screen show cube coordinates, as the position lines do (see {@link DebugEntryPositionMixin}). */
// 26.4 reads the position in the lambda that writes the line, which takes the position as its first argument.
@Mixin(targets = "net.minecraft.client.gui.components.debug.DebugEntryLookingAt$DebugEntryLookingAtState")
public abstract class DebugEntryLookingAtMixin {
	@ModifyExpressionValue(method = "lambda$extractInfo$0", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;getX()I"))
	private static int cubism$cubeX(int x, @com.llamalad7.mixinextras.sugar.Local(argsOnly = true) BlockPos pos) {
		int[] cube = cubism$cube(pos);
		return cube == null ? x : cube[0];
	}

	@ModifyExpressionValue(method = "lambda$extractInfo$0", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;getY()I"))
	private static int cubism$cubeY(int y, @com.llamalad7.mixinextras.sugar.Local(argsOnly = true) BlockPos pos) {
		int[] cube = cubism$cube(pos);
		return cube == null ? y : cube[1];
	}

	@ModifyExpressionValue(method = "lambda$extractInfo$0", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;getZ()I"))
	private static int cubism$cubeZ(int z, @com.llamalad7.mixinextras.sugar.Local(argsOnly = true) BlockPos pos) {
		int[] cube = cubism$cube(pos);
		return cube == null ? z : cube[2];
	}

	@Unique
	private static int @org.jspecify.annotations.Nullable [] cubism$cube(BlockPos pos) {
		SeamLayout layout = SeamClient.layout;
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, pos.getX(), pos.getZ());
		if (face < 0) {
			return null;
		}
		int[] cube = new int[3];
		layout.toCube(face, pos.getX(), pos.getY(), pos.getZ(), cube);
		cube[1] -= layout.centerY;
		return cube;
	}
}
