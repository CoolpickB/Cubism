package dev.cubism.client.mixin.sky;

import com.mojang.blaze3d.platform.Lighting;
import dev.cubism.client.SeamClient;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 原版从关卡中固定的两个方向照亮实体和手持物品，二者大多来自上方。跨越会在相机下方把关卡坐标系
 * 旋转 90 度，使这种明暗立即翻转。在立方体上，光源随相机所显示的上方旋转，参见 {@link SeamClient#lightFrame}。
 */
@Mixin(Lighting.class)
public abstract class LightingMixin {
	@Shadow @Final private static Vector3fc DIFFUSE_LIGHT_0;
	@Shadow @Final private static Vector3fc DIFFUSE_LIGHT_1;

	@Shadow
	private void updateBuffer(Lighting.Entry entry, Vector3fc light0, Vector3fc light1) {}

	@Inject(method = "setupFor", at = @At("HEAD"))
	private void cubism$turnLevelLights(Lighting.Entry entry, CallbackInfo ci) {
		if (entry == Lighting.Entry.LEVEL && SeamClient.layout != null) {
			this.updateBuffer(entry, SeamClient.lightFrame.transform(DIFFUSE_LIGHT_0, new Vector3f()), SeamClient.lightFrame.transform(DIFFUSE_LIGHT_1, new Vector3f()));
		}
	}
}
