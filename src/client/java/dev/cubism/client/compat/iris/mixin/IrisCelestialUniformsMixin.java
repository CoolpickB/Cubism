package dev.cubism.client.compat.iris.mixin;

import dev.cubism.client.render.CubeSky;
import dev.cubism.client.compat.iris.CubeShaderPatch;
import net.irisshaders.iris.gl.uniform.UniformHolder;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.uniforms.CelestialUniforms;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Iris 把太阳放在穿过相机所在面坐标系的原版弧线上，当相机跨到下一个面时，它会跳转四分之一圈。
 * 位置取自 {@link CubeSky#tiltedCelestial()} 的倾斜天空坐标系，从而使
 * 太阳在面坐标系上方的仰角与当地时间一致。太阳的角度，以及由此决定显示太阳还是月亮，
 * 也遵循该当地时间。世界空间位置会提供给 Iris 的阴影剔除，因此它跟随阴影相机。
 * 同时添加 {@link CubeShaderPatch} 的 uniform。
 */
@Mixin(value = CelestialUniforms.class, remap = false)
public abstract class IrisCelestialUniformsMixin {
	@Inject(method = "addCelestialUniforms", at = @At("TAIL"))
	private void cubism$cubeUniforms(UniformHolder uniforms, CallbackInfo ci) {
		CubeShaderPatch.addUniforms(uniforms);
	}

	@Inject(method = "getCelestialPosition", at = @At("HEAD"), cancellable = true)
	private void cubism$viewPosition(boolean sun, float y, CallbackInfoReturnable<Vector4f> cir) {
		Matrix3f celestial = CubeSky.tiltedCelestial();
		if (celestial != null) {
			Vector3f direction = celestial.getColumn(1, new Vector3f()).mul(sun ? 100.0F : -100.0F);
			cir.setReturnValue(new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView()).transform(new Vector4f(direction, 1.0F)));
		}
	}

	@Inject(method = "getCelestialPositionInWorldSpace", at = @At("HEAD"), cancellable = true)
	private void cubism$worldPosition(boolean sun, float y, CallbackInfoReturnable<Vector4f> cir) {
		Matrix3f celestial = CubeShaderPatch.active() ? CubeSky.celestial() : CubeSky.tiltedCelestial();
		if (celestial != null) {
			cir.setReturnValue(new Vector4f(celestial.getColumn(1, new Vector3f()).mul(sun ? 100.0F : -100.0F), 0.0F));
		}
	}
}
