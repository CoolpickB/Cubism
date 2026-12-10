package dev.cubism.client.compat.iris.mixin;

import dev.cubism.client.compat.iris.FrameCrossing;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 把 Iris 保存的上一帧模型视图矩阵放入相机跨入的那个面的坐标系中。 */
@Mixin(targets = "net.irisshaders.iris.uniforms.MatrixUniforms$Previous", remap = false)
public abstract class IrisCrossingMatrixMixin {
	@Inject(method = "get()Lorg/joml/Matrix4fc;", at = @At("RETURN"), cancellable = true)
	private void cubism$carryMatrix(CallbackInfoReturnable<Matrix4fc> cir) {
		cir.setReturnValue(FrameCrossing.modelView(cir.getReturnValue()));
	}
}
