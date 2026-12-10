package dev.cubism.client.compat.voxy.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.client.compat.voxy.VoxyFaces;
import me.cortex.voxy.client.core.AbstractRenderPipeline;
import me.cortex.voxy.client.core.IrisVoxyRenderPipeline;
import me.cortex.voxy.client.core.gl.GlBuffer;
import me.cortex.voxy.client.core.rendering.Viewport;
import me.cortex.voxy.client.core.rendering.hierachical.AsyncNodeManager;
import me.cortex.voxy.client.core.rendering.hierachical.NodeCleaner;
import me.cortex.voxy.client.core.rendering.section.backend.AbstractSectionRenderer;
import org.lwjgl.opengl.GL11C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import me.cortex.voxy.client.core.rendering.post.FullscreenBlit;

/**
 * 每个面根据 Voxy 任何面绘制之前的深度标记地形所在的位置，参见 {@link VoxyFaces#terrainDepth}。
 * 只有第一个面更新几何体，之后的面只绘制在它之后构建的列表，参见
 * {@link VoxyFaces#laterFace}。
 */
@Mixin(value = AbstractRenderPipeline.class, remap = false)
public abstract class VoxyPipelineMixin {
	@ModifyArg(
		method = "runPipeline",
		at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/AbstractRenderPipeline;setup(Lme/cortex/voxy/client/core/rendering/Viewport;III)I"),
		index = 1
	)
	private int cubism$terrainDepth(int sourceDepthTexture) {
		return VoxyFaces.terrainDepth(sourceDepthTexture);
	}

	@WrapOperation(
		method = "runPipeline",
		at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/rendering/section/backend/AbstractSectionRenderer;renderOpaque(Lme/cortex/voxy/client/core/rendering/Viewport;)V")
	)
	private void cubism$skipOldList(AbstractSectionRenderer renderer, Viewport viewport, Operation<Void> original) {
		if (!VoxyFaces.laterFace()) {
			original.call(renderer, viewport);
		}
	}

	@WrapOperation(
		method = "runPipeline",
		at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/rendering/section/backend/AbstractSectionRenderer;buildDrawCalls(Lme/cortex/voxy/client/core/rendering/Viewport;)V")
	)
	private void cubism$drawNewList(AbstractSectionRenderer renderer, Viewport viewport, Operation<Void> original) {
		if (VoxyFaces.waterPass()) {
			return;
		}
		original.call(renderer, viewport);
		if (VoxyFaces.laterFace()) {
			renderer.renderOpaque(viewport);
		}
	}

	/**
	 * 第二个通道只绘制每个面的水，参见 {@link VoxyFaces#holdWater}，绘制在第一个通道留下的
	 * 深度和模板之上。模板标记 Voxy 绘制的位置，与设置阶段留下的一致。
	 */
	@WrapOperation(
		method = "runPipeline",
		at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/AbstractRenderPipeline;setup(Lme/cortex/voxy/client/core/rendering/Viewport;III)I")
	)
	private int cubism$keepDepthForWater(AbstractRenderPipeline pipeline, Viewport viewport, int depth, int width, int height, Operation<Integer> original) {
		if (!VoxyFaces.waterPass()) {
			return original.call(pipeline, viewport, depth, width, height);
		}
		GL11C.glEnable(GL11C.GL_STENCIL_TEST);
		GL11C.glStencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_KEEP);
		GL11C.glStencilFunc(GL11C.GL_EQUAL, 1, 0xFF);
		GL11C.glStencilMask(0xFF);
		return 0;
	}

	@WrapOperation(
		method = "runPipeline",
		at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/AbstractRenderPipeline;innerPrimaryWork(Lme/cortex/voxy/client/core/rendering/Viewport;I)V")
	)
	private void cubism$noWorkForWater(AbstractRenderPipeline pipeline, Viewport viewport, int depth, Operation<Void> original) {
		if (!VoxyFaces.waterPass()) {
			original.call(pipeline, viewport, depth);
		}
	}

	@WrapOperation(
		method = "runPipeline",
		at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/AbstractRenderPipeline;postOpaquePreTranslucent(Lme/cortex/voxy/client/core/rendering/Viewport;I)V")
	)
	private void cubism$copyDepthOnce(AbstractRenderPipeline pipeline, Viewport viewport, int depth, Operation<Void> original) {
		if (!VoxyFaces.waterPass() || VoxyFaces.firstWater()) {
			original.call(pipeline, viewport, depth);
		}
	}

	@WrapOperation(
		method = "runPipeline",
		at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/rendering/section/backend/AbstractSectionRenderer;renderTranslucent(Lme/cortex/voxy/client/core/rendering/Viewport;)V")
	)
	private void cubism$holdWater(AbstractSectionRenderer renderer, Viewport viewport, Operation<Void> original) {
		if (!VoxyFaces.holdWater(this)) {
			original.call(renderer, viewport);
		}
	}

	/** 收尾阶段把半透明深度复制到帧的深度中，因此它要等待水。 */
	@WrapOperation(
		method = "runPipeline",
		at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/AbstractRenderPipeline;finish(Lme/cortex/voxy/client/core/rendering/Viewport;IIII)V")
	)
	private void cubism$finishAfterWater(AbstractRenderPipeline pipeline, Viewport viewport, int depth, int framebuffer, int width, int height,
		Operation<Void> original) {
		if (!VoxyFaces.holdWater(this)) {
			original.call(pipeline, viewport, depth, framebuffer, width, height);
		}
	}

	/** 新列表已经包含时间性通道所添加的内容。 */
	@WrapOperation(
		method = "runPipeline",
		at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/rendering/section/backend/AbstractSectionRenderer;renderTemporal(Lme/cortex/voxy/client/core/rendering/Viewport;)V")
	)
	private void cubism$skipTemporal(AbstractSectionRenderer renderer, Viewport viewport, Operation<Void> original) {
		if (!VoxyFaces.laterFace()) {
			original.call(renderer, viewport);
		}
	}

	/**
	 * 使用光影包时，Voxy 把其细节层级直接绘制到光影包的缓冲区中，并把它们的深度保存在
	 * 自己的缓冲区中，光影包在帧的稍后阶段读取它来找到它们。每次绘制都会清除该深度，因此光影包
	 * 只能找到最后一个面的细节层级，并在其他面上绘制天空。之后的面会保留先前各面的
	 * 深度。所有面共享屏幕和投影，因此它的深度与它们进行测试，就像各面在帧中
	 * 所做的那样。
	 */
	@WrapOperation(
		method = "initDepthStencil",
		at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL45;glClearNamedFramebufferfi(IIIFI)V")
	)
	private void cubism$keepEarlierFaces(int framebuffer, int buffer, int drawBuffer, float depth, int stencil, Operation<Void> original) {
		if (!(VoxyFaces.laterFace() && (Object) this instanceof IrisVoxyRenderPipeline)) {
			original.call(framebuffer, buffer, drawBuffer, depth, stencil);
		}
	}

	/** 其他面的地形只在位于前方时才遮挡细节层级，参见 {@link VoxyFaces#bindTerrainFace}。 */
	@WrapOperation(
		method = "initDepthStencil",
		at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/rendering/post/FullscreenBlit;blit()V")
	)
	private void cubism$otherFacesByDepth(FullscreenBlit blit, Operation<Void> original) {
		VoxyFaces.bindTerrainFace();
		original.call(blit);
	}

	@WrapOperation(
		method = "innerPrimaryWork",
		at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/rendering/hierachical/AsyncNodeManager;tick(Lme/cortex/voxy/client/core/gl/GlBuffer;Lme/cortex/voxy/client/core/rendering/hierachical/NodeCleaner;)V")
	)
	private void cubism$tickNodesOnce(AsyncNodeManager manager, GlBuffer nodes, NodeCleaner cleaner, Operation<Void> original) {
		if (!VoxyFaces.laterFace()) {
			original.call(manager, nodes, cleaner);
		}
	}

	@WrapOperation(
		method = "innerPrimaryWork",
		at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/rendering/hierachical/NodeCleaner;tick(Lme/cortex/voxy/client/core/gl/GlBuffer;)V")
	)
	private void cubism$tickCleanerOnce(NodeCleaner cleaner, GlBuffer nodes, Operation<Void> original) {
		if (!VoxyFaces.laterFace()) {
			original.call(cleaner, nodes);
		}
	}
}
