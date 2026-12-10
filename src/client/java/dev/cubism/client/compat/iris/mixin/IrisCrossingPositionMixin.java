package dev.cubism.client.compat.iris.mixin;

import dev.cubism.client.compat.iris.FrameCrossing;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 把 Iris 保存的上一帧相机位置放入相机跨入的那个面的坐标系中。 */
@Mixin(targets = "net.irisshaders.iris.uniforms.CameraUniforms$CameraPositionTracker", remap = false)
public abstract class IrisCrossingPositionMixin {
	@Inject(method = "update", at = @At("HEAD"))
	private void cubism$beginFrame(CallbackInfo ci) {
		FrameCrossing.begin();
	}

	@Inject(method = "getPreviousCameraPosition", at = @At("RETURN"), cancellable = true)
	private void cubism$carryPosition(CallbackInfoReturnable<Vector3d> cir) {
		cir.setReturnValue(FrameCrossing.position(cir.getReturnValue()));
	}

	@Inject(method = "getPreviousCameraPositionUnshifted", at = @At("RETURN"), cancellable = true)
	private void cubism$carryUnshifted(CallbackInfoReturnable<Vector3d> cir) {
		cir.setReturnValue(FrameCrossing.position(cir.getReturnValue()));
	}
}
