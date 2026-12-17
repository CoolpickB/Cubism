package dev.cubism.client.mixin.sky;

import com.mojang.renderpearl.frontend.FrontendRenderPass;
import dev.cubism.client.render.CubeSky;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only one pass may be open at a time, so the planet under a shader pack draws after the pass of the sky closes. */
@Mixin(FrontendRenderPass.class)
public abstract class FrontendRenderPassMixin {
	@Inject(method = "close", at = @At("TAIL"))
	private void cubism$planetAfterSky(CallbackInfo ci) {
		CubeSky.renderPlanetAfterPass();
	}
}
