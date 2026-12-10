package dev.cubism.client.compat.iris.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cubism.client.render.CubeSky;
import dev.cubism.client.compat.iris.CubeShaderPatch;
import net.irisshaders.iris.shadows.ShadowMatrices;
import net.irisshaders.iris.uniforms.CelestialUniforms;
import org.joml.Matrix3f;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 让阴影相机沿太阳或月亮的真实方向看去，并以太阳的轴作为阴影贴图的上方。 */
@Mixin(value = ShadowMatrices.class, remap = false)
public abstract class IrisShadowMatricesMixin {
	@Inject(method = "createBaselineModelViewMatrix", at = @At("HEAD"), cancellable = true)
	private static void cubism$lookAlongSun(PoseStack target, float shadowAngle, float sunPathRotation, float nearPlane, float farPlane, CallbackInfo ci) {
		// 经过修补的光影包按相机处的时间从真实的太阳或月亮投射阴影。其他光影包把太阳放在倾斜的
		// 坐标系上，阴影跟随它们的光源。
		Matrix3f celestial = CubeShaderPatch.active() ? CubeSky.celestial() : CubeSky.tiltedCelestial();
		if (celestial == null) {
			return;
		}
		// 夜间光影包以月亮为光源，与太阳相对。绕该轴旋转半圈可以保持坐标系为右手系。
		float light = CubeShaderPatch.active() ? CubeSky.shadowLightSign() : CelestialUniforms.isDay() ? 1.0F : -1.0F;
		Vector3f side = celestial.getColumn(0, new Vector3f()).mul(light);
		Vector3f sun = celestial.getColumn(1, new Vector3f()).mul(light);
		Vector3f axis = celestial.getColumn(2, new Vector3f());
		// 这些行旋转世界，使太阳成为阴影相机的 +Z。轴、侧向和太阳构成右手坐标系。
		Matrix3f turn = new Matrix3f(axis.x, side.x, sun.x, axis.y, side.y, sun.y, axis.z, side.z, sun.z);
		target.last().pose().identity().set(turn);
		target.last().normal().set(turn);
		ci.cancel();
	}
}
