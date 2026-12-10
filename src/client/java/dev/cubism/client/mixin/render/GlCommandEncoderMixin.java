package dev.cubism.client.mixin.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.backend.opengl.DirectStateAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 原版的纹理到纹理复制把宽度和高度交给 OpenGL，而 OpenGL 需要的是远端角点，因此不从角点开始的
 * 复制会翻转、拉伸并落在错误位置。原版只从角点复制到角点，这种情况保持不变；
 * 各面的光照贴图上下依次复制，参见 FaceLightmaps#rendered。
 */
@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlCommandEncoder")
public abstract class GlCommandEncoderMixin {
	@WrapOperation(
		method = "copyTextureToTexture",
		at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/backend/opengl/DirectStateAccess;blitFrameBuffers(IIIIIIIIIIII)V")
	)
	private void cubism$farCorners(DirectStateAccess access, int source, int dest, int srcX0, int srcY0, int width, int height,
		int dstX0, int dstY0, int dstWidth, int dstHeight, int mask, int filter, Operation<Void> original) {
		original.call(access, source, dest, srcX0, srcY0, srcX0 + width, srcY0 + height, dstX0, dstY0, dstX0 + dstWidth, dstY0 + dstHeight, mask, filter);
	}
}
