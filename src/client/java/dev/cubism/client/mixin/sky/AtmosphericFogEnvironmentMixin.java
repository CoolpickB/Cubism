package dev.cubism.client.mixin.sky;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.client.render.CubeSky;
import net.minecraft.client.renderer.fog.environment.AtmosphericFogEnvironment;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 相机朝向太阳时，原版用日出颜色给雾着色。在立方体上，{@link CubeSky} 的大气着色器会在大气的
 * 每个部分绘制这种辉光，因此原版的雾不再获得它。
 */
@Mixin(AtmosphericFogEnvironment.class)
public abstract class AtmosphericFogEnvironmentMixin {
	@WrapOperation(method = "getBaseColor", at = @At(value = "INVOKE", target = "Lorg/joml/Vector3fc;dot(FFF)F"))
	private float cubism$noSunriseTint(Vector3fc forward, float x, float y, float z, Operation<Float> original) {
		return CubeSky.active() ? 0.0F : original.call(forward, x, y, z);
	}
}
