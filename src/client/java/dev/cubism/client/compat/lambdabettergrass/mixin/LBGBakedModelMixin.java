package dev.cubism.client.compat.lambdabettergrass.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * LambdaBetterGrass 会在草方块前方低一格处有相同方块时，用草覆盖草方块的侧面，
 * 使斜坡看起来完整。在立方体的棱上，草方块下方的方块可能属于下一个面，并被旋转成
 * 顶部朝外、与其上方的侧面处于同一平面。于是那个侧面也会长草，草便绕过
 * 棱延续下去。
 */
@Mixin(targets = "dev.lambdaurora.lambdabettergrass.model.LBGBakedModel", remap = false)
public abstract class LBGBakedModelMixin {
	@ModifyReturnValue(method = "canFullyConnect", at = @At("RETURN"))
	private boolean cubism$connectOverEdge(boolean connects, BlockAndTintGetter level, BlockState state, BlockPos pos, Direction side) {
		SeamLayout layout = SeamClient.layout;
		int x = pos.getX(), y = pos.getY(), z = pos.getZ();
		if (connects || layout == null || !layout.insideWedge(x, y, z) || layout.insideWedge(x, y - 1, z)) {
			return connects;
		}
		// 下一个面是方块更靠近的那条棱对面的面；在角上则不止一个面。
		int lx = x - layout.offsetX(layout.faceIndexAt(x));
		if (Math.abs(lx) == Math.abs(z)) {
			return false;
		}
		Direction out = Math.abs(lx) > Math.abs(z) ? (lx > 0 ? Direction.EAST : Direction.WEST) : (z > 0 ? Direction.SOUTH : Direction.NORTH);
		return side == out && level.getBlockState(pos.below()) == state;
	}
}
