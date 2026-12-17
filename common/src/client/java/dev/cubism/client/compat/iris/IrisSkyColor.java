package dev.cubism.client.compat.iris;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.compat.dh.DHCompatInternal;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ExtendedShader;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.targets.RenderFramebuffer;
import net.irisshaders.iris.targets.WorldRenderTargets;
import org.jspecify.annotations.Nullable;

/** See {@link IrisLink#skyColor}. A class of its own, as the targets of Iris that it reads are new in 1.12. */
final class IrisSkyColor {
	private IrisSkyColor() {}

	static @Nullable GpuTextureView get() {
		return view(false);
	}

	/** The depth that the opaque terrain of the pack drew into. */
	static @Nullable GpuTextureView depth() {
		return view(true);
	}

	/** Only call this with Distant Horizons present, as the class of Iris that it reads loads classes of it. */
	static @Nullable GpuTextureView dhDepth() {
		DHCompatInternal dh = DHCompatInternal.current();
		return dh == null || !DHCompatInternal.hasRenderingEnabled() ? null : dh.getDepthTexture(false);
	}

	private static @Nullable GpuTextureView view(boolean depth) {
		if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline iris) || !iris.shouldOverrideShaders()) {
			return null;
		}
		ExtendedShader sky = iris.getShaderMap().getShader(ShaderKey.SKY_BASIC_COLOR);
		if (sky == null) {
			return null;
		}
		WorldRenderTargets targets = iris.getWorldTargets();
		RenderFramebuffer framebuffer = targets.getFramebuffer(WorldRenderTargets.Phase.OPAQUE, sky.getName());
		if (depth) {
			return framebuffer.hasDepthAttachment() ? framebuffer.getDepthView() : null;
		}
		int index = targets.getAttachmentPlan(WorldRenderTargets.Phase.OPAQUE, sky.getName()).program(sky.getName()).attachment(0);
		return index < 0 ? null : framebuffer.getColorViews().get(index);
	}
}
