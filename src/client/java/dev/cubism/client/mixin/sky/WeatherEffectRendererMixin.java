package dev.cubism.client.mixin.sky;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.cubism.client.SeamClient;
import dev.cubism.client.render.CubeWeather;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/** 相机附近相邻面上方的天气，向圆角表面倾斜。参见 {@link CubeWeather}。 */
@Mixin(WeatherEffectRenderer.class)
public abstract class WeatherEffectRendererMixin {
	/** 收集相邻面的雨柱时为 true，以免它们再次收集相邻面。 */
	@Unique
	private boolean cubism$gathering;

	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void cubism$addNeighborFaces(ClientLevel level, float partialTicks, Vec3 cameraPos, WeatherRenderState state, CallbackInfo ci) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || state.intensity <= 0.0F) {
			return;
		}
		CubeWeather.fitColumns(level, layout, state.rainColumns, cameraPos, state.radius);
		CubeWeather.fitColumns(level, layout, state.snowColumns, cameraPos, state.radius);
		if (this.cubism$gathering) {
			return;
		}
		int cameraFace = layout.regionOfX(Mth.floor(cameraPos.x));
		WeatherRenderState neighbor = new WeatherRenderState();
		this.cubism$gathering = true;
		try {
			for (int face = 0; face < SeamLayout.FACES.length; face++) {
				int[] motion = layout.motion(cameraFace, face);
				// 对面的旋转项 Y 为 -1。
				if (face == cameraFace || motion[4] == -1) {
					continue;
				}
				Vec3 camera = SeamInteraction.move(motion, cameraPos);
				if (!CubeWeather.reaches(layout, face, camera, state.radius)) {
					continue;
				}
				neighbor.reset();
				((WeatherEffectRenderer) (Object) this).extractRenderState(level, partialTicks, camera, neighbor);
				state.rainColumns.addAll(neighbor.rainColumns);
				state.snowColumns.addAll(neighbor.snowColumns);
			}
		} finally {
			this.cubism$gathering = false;
		}
	}

	@WrapOperation(method = "prepare", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/WeatherEffectRenderer;prepareInstances(Lcom/mojang/blaze3d/vertex/VertexConsumer;Ljava/util/List;Lnet/minecraft/world/phys/Vec3;FIF)V"))
	private void cubism$leanColumns(
		WeatherEffectRenderer renderer, VertexConsumer builder, List<WeatherEffectRenderer.ColumnInstance> columns, Vec3 cameraPos, float maxAlpha,
		int radius, float intensity, Operation<Void> original
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			original.call(renderer, builder, columns, cameraPos, maxAlpha, radius, intensity);
		} else {
			CubeWeather.addColumns(builder, layout, columns, cameraPos, maxAlpha, radius, intensity);
		}
	}
}
