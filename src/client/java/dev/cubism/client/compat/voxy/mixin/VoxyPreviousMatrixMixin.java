package dev.cubism.client.compat.voxy.mixin;

import dev.cubism.client.compat.iris.mixin.IrisCrossingMatrixMixin;

import dev.cubism.client.compat.iris.FrameCrossing;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Voxy 为光影包自行保存上一帧的矩阵，与 {@link IrisCrossingMatrixMixin} 在跨越时
 * 延续的 Iris 矩阵是分开的。光影包用它们重投影细节层级水面上的
 * 反射，而当相机跨到下一个面时，它们会跳变一帧。
 */
@Mixin(targets = "me.cortex.voxy.client.iris.VoxyUniforms$PreviousMat", remap = false)
public abstract class VoxyPreviousMatrixMixin {
	@Inject(method = "get()Lorg/joml/Matrix4fc;", at = @At("RETURN"), cancellable = true)
	private void cubism$carryMatrix(CallbackInfoReturnable<Matrix4fc> cir) {
		cir.setReturnValue(FrameCrossing.modelView(cir.getReturnValue()));
	}
}
