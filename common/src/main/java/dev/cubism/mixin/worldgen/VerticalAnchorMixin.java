package dev.cubism.mixin.worldgen;

import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.VanillaHeights;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Anchors above the bottom count from the top of the core, so that diamonds and the other deepest ores stay over the core
 * at their vanilla depth, however deep the core is. Any other anchor takes its vanilla Y on the stretched stone and
 * deepslate of the cube.
 */
@Mixin(VerticalAnchor.class)
public abstract class VerticalAnchorMixin {
	@Shadow
	@Final
	private VerticalAnchor.Type type;

	@Shadow
	@Final
	private int offset;

	@Inject(method = "resolveY", at = @At("HEAD"), cancellable = true)
	private void cubism$onCube(VerticalAnchor.Context context, CallbackInfoReturnable<Integer> cir) {
		SeamLayout layout = ((VanillaHeights) (Object) context).cubism$layout();
		if (layout == null) {
			return;
		}
		cir.setReturnValue(switch (this.type) {
			case ABOVE_BOTTOM -> layout.surfaceY - layout.coreDepth + this.offset;
			case BELOW_TOP -> layout.storageY(VanillaHeights.TOP_Y - this.offset);
			case ABSOLUTE -> layout.storageY(this.offset);
			case RELATIVE_TO_SEA_LEVEL -> layout.storageY(context.seaLevel() + this.offset);
		});
	}
}
