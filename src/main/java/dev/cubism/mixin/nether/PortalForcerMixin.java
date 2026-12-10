package dev.cubism.mixin.nether;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.portal.PortalForcer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 在楔形之外，面区域是代表其他面的被清空空气。新的传送门不能建在那里，否则它会悬在
 * 下一个面的空中。传送门及其框架空间的每个方块都必须位于楔形之内。
 */
@Mixin(PortalForcer.class)
public abstract class PortalForcerMixin {
	@Shadow
	@Final
	private ServerLevel level;

	@ModifyReturnValue(method = "canPortalReplaceBlock", at = @At("RETURN"))
	private boolean cubism$insideWedge(boolean replaceable, BlockPos.MutableBlockPos pos) {
		if (!replaceable) {
			return false;
		}
		SeamLayout layout = SeamLayout.of(this.level);
		return layout == null || layout.insideWedge(pos.getX(), pos.getY(), pos.getZ());
	}
}
