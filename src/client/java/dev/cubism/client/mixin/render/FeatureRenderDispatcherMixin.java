package dev.cubism.client.mixin.render;

import dev.cubism.client.render.FaceLightmaps;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 原版一次性准备一帧中所有实体、方块实体和粒子的绘制，每个都带有当时请求的光照贴图。
 * 它们获得所有面的光照贴图，并各自读取其所在面的那一张，参见
 * {@link FaceLightmaps#tag}。
 */
@Mixin(FeatureRenderDispatcher.class)
public abstract class FeatureRenderDispatcherMixin {
	@Inject(method = "prepareFrame", at = @At("HEAD"))
	private void cubism$stackedLight(SubmitNodeStorage storage, CallbackInfoReturnable<FeatureRenderDispatcher.PreparedFrame> cir) {
		FaceLightmaps.preparingFeatures(true);
	}

	@Inject(method = "prepareFrame", at = @At("RETURN"))
	private void cubism$cameraLight(SubmitNodeStorage storage, CallbackInfoReturnable<FeatureRenderDispatcher.PreparedFrame> cir) {
		FaceLightmaps.preparingFeatures(false);
	}
}
