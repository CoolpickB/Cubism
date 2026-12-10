package dev.cubism.client.compat.voxy.mixin;

import dev.cubism.client.compat.voxy.VoxyFaces;
import me.cortex.voxy.client.core.rendering.Viewport;
import me.cortex.voxy.client.core.rendering.ViewportSelector;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 每个面一个视口：Voxy 按视口保存其遮挡信息和上一帧看到的区段，而每个面都有自己的相机。 */
@Mixin(value = ViewportSelector.class, remap = false)
public abstract class VoxyViewportSelectorMixin<T extends Viewport<?>> {
	@Shadow
	private T getOrCreate(Object holder) {
		throw new AssertionError();
	}

	@Inject(method = "getViewport", at = @At("HEAD"), cancellable = true)
	private void cubism$faceViewport(CallbackInfoReturnable<T> cir) {
		if (VoxyFaces.active()) {
			cir.setReturnValue(this.getOrCreate(VoxyFaces.viewportKey()));
		}
	}
}
