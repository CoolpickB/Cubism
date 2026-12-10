package dev.cubism.client.mixin.sky;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.cube.SeamLayout;
import dev.cubism.client.render.CubeSky;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.fog.FogData;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 相机低于世界底部时，原版会把雾的颜色渐变为黑色。锁定下落（Steadfast）保持其所在面的存储坐标系，
 * 因此它在仍位于立方体另一个面旁边时就会越过该深度。立方体下方没有虚空，因此关闭此渐变。
 */
@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {
	@WrapOperation(method = "computeFogColor", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;getMinY()I"))
	private int cubism$noVoidDarkness(ClientLevel level, Operation<Integer> original) {
		return SeamLayout.of(level) == null ? original.call(level) : Integer.MIN_VALUE / 2;
	}

	/**
	 * 相机处大气的雾在轨道上没有意义：行星的大气由 {@link CubeSky} 的大气着色器绘制，
	 * 相机与地形之间没有大气。雾以与天空相同的转变过程消失。
	 */
	@Inject(method = "setupFog", at = @At("RETURN"))
	private void cubism$noFogInOrbit(Camera camera, int renderDistance, DeltaTracker tracker, float darkness, ClientLevel level, CallbackInfoReturnable<FogData> cir) {
		float orbit = CubeSky.orbit();
		// 雨和其他天气会使整个立方体上的雾变浓，因此它从平流层顶部开始消散，比天空的转变更快。
		float clear = Math.max(Math.min(2.0F * orbit, 1.0F), CubeSky.fogClear());
		if (clear > 0.0F && CubeSky.active()) {
			FogData fog = cir.getReturnValue();
			// 随着轨道权重趋近 1，这些距离无限增大，因此雾会均匀变稀。进入轨道一半时雾就消失了：其距离是相机下方生物群系的距离。
			float reach = 1.0F / Math.max(1.0F - clear, 1.0E-5F);
			fog.environmentalStart = Math.min(fog.environmentalStart * reach, FAR_FOG);
			fog.environmentalEnd = Math.min(fog.environmentalEnd * reach, FAR_FOG * 2.0F);
		}
	}

	private static final float FAR_FOG = 1.0E6F;
}
