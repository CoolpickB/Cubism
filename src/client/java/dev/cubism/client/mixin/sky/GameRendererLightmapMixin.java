package dev.cubism.client.mixin.sky;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.cubism.client.render.FaceLightmaps;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.Lightmap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Sodium 和 Voxy 每次绘制一个面时都会请求光照贴图，因此每个面可以有自己的光照贴图。原版获得所有面的光照贴图，参见 {@link FaceLightmaps#view}。 */
@Mixin(GameRenderer.class)
public abstract class GameRendererLightmapMixin {
	@Shadow @Final private Lightmap lightmap;

	@Inject(method = {"lightmap", "levelLightmap"}, at = @At("RETURN"), cancellable = true)
	private void cubism$faceLightmap(CallbackInfoReturnable<GpuTextureView> cir) {
		cir.setReturnValue(FaceLightmaps.view(cir.getReturnValue(), this.lightmap.getTextureView()));
	}
}
