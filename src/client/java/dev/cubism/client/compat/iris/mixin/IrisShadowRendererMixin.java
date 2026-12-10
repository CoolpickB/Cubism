package dev.cubism.client.compat.iris.mixin;

import dev.cubism.client.compat.sodium.SeamFaces;
import net.irisshaders.iris.shadows.ShadowRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Iris 在地形的主设置之后、主绘制之前渲染阴影。它会结束 Sodium 持有的管理器的阴影状态，
 * 因此其他面的管理器必须在同一时刻退出该状态。
 */
@Mixin(value = ShadowRenderer.class, remap = false)
public abstract class IrisShadowRendererMixin {
	@Inject(
		method = "renderShadowPass",
		at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/mixinterface/ShadowRenderListAccess;iris$endShadowRenderListScope()V")
	)
	private void cubism$endFaceShadowScopes(CallbackInfo ci) {
		if (SeamFaces.active()) {
			SeamFaces.endShadowScope();
		}
	}
}
