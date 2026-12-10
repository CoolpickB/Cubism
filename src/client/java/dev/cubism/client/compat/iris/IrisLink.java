package dev.cubism.client.compat.iris;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.mixinterface.ShadowRenderListAccess;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ExtendedShader;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.shadows.ShadowRenderingState;
import net.irisshaders.iris.targets.WorldRenderTargets;
import org.jspecify.annotations.Nullable;

/**
 * Iris 在渲染阴影时，会把 Sodium 持有的管理器的渲染列表和 uniform 缓冲区换成一套阴影用的。
 * 其他面的管理器也需要同样的交换，否则阴影通道会覆盖它们的列表。
 * 仅在 Iris 存在时加载此类。
 */
public final class IrisLink {
	private IrisLink() {}

	/**
	 * 光影包的天空程序写入的颜色缓冲区；没有光影包绘制世界时为 null。Iris 1.12 只用光影包的程序
	 * 在世界中绘制管线，而该程序既不能放置也不能着色行星，因此行星用自己的程序在单独的通道中
	 * 绘制到此缓冲区。
	 */
	public static @Nullable GpuTextureView skyColor() {
		if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline iris) || !iris.shouldOverrideShaders()) {
			return null;
		}
		ExtendedShader sky = iris.getShaderMap().getShader(ShaderKey.SKY_BASIC_COLOR);
		if (sky == null) {
			return null;
		}
		WorldRenderTargets targets = iris.getWorldTargets();
		int index = targets.getAttachmentPlan(WorldRenderTargets.Phase.OPAQUE, sky.getName()).program(sky.getName()).attachment(0);
		return index < 0 ? null : targets.getFramebuffer(WorldRenderTargets.Phase.OPAQUE, sky.getName()).getColorViews().get(index);
	}

	public static boolean shadowsActive() {
		return ShadowRenderingState.areShadowsCurrentlyBeingRendered();
	}

	/** 当管理器已处于所需状态时，Iris 的这两个调用都不做任何事。 */
	public static void setShadowScope(RenderSectionManager[] managers, UniformBufferManager[] uniforms, boolean shadow) {
		for (int f = 0; f < managers.length; f++) {
			if (managers[f] == null) {
				continue;
			}
			ShadowRenderListAccess lists = (ShadowRenderListAccess) managers[f];
			ShadowRenderListAccess buffer = (ShadowRenderListAccess) uniforms[f];
			if (shadow) {
				lists.iris$beginShadowRenderListScope();
				buffer.iris$beginShadowRenderListScope();
			} else {
				lists.iris$endShadowRenderListScope();
				buffer.iris$endShadowRenderListScope();
			}
		}
	}
}
