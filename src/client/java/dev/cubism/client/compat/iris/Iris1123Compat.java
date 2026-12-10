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

public class Iris1123Compat implements IrisCompat {
    @Override
    public @Nullable GpuTextureView skyColor() {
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

    @Override
    public boolean shadowsActive() {
        return ShadowRenderingState.areShadowsCurrentlyBeingRendered();
    }

    @Override
    public void setShadowScope(RenderSectionManager[] managers, UniformBufferManager[] uniforms, boolean shadow) {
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
