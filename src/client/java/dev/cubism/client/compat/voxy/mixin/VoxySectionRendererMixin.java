package dev.cubism.client.compat.voxy.mixin;

import dev.cubism.client.compat.voxy.VoxyFaces;
import me.cortex.voxy.client.core.gl.GlBuffer;
import me.cortex.voxy.client.core.rendering.section.backend.mdic.MDICSectionRenderer;
import me.cortex.voxy.client.core.rendering.section.backend.mdic.MDICViewport;
import me.cortex.voxy.client.core.rendering.util.UploadStream;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 为 Voxy 的着色器提供正在绘制的面的楔形，参见 {@link VoxyFaces#region}。 */
@Mixin(value = MDICSectionRenderer.class, remap = false)
public abstract class VoxySectionRendererMixin {
	@Shadow
	@Final
	private GlBuffer uniform;

	@Shadow
	private void uploadUniformBuffer(MDICViewport viewport) {
	}

	/** 水的第二个通道使用每个面的列表绘制，场景块保存最后绘制的面。 */
	@Inject(method = "renderTranslucent", at = @At("HEAD"))
	private void cubism$sceneOfFace(MDICViewport viewport, CallbackInfo ci) {
		if (VoxyFaces.waterPass()) {
			this.uploadUniformBuffer(viewport);
		}
	}

	@Inject(method = "uploadUniformBuffer", at = @At("TAIL"))
	private void cubism$uploadRegion(MDICViewport viewport, CallbackInfo ci) {
		float[] region = VoxyFaces.region(viewport);
		// 经过修补的场景块把楔形放在 Voxy 成员之后，位于字节 96。
		long ptr = UploadStream.INSTANCE.upload(this.uniform, 96L, region.length * 4L);
		for (int i = 0; i < region.length; i++) {
			MemoryUtil.memPutFloat(ptr + i * 4L, region[i]);
		}
		UploadStream.INSTANCE.commit();
	}
}
