package dev.cubism.client.compat.iris;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import net.irisshaders.iris.mixinterface.ShadowRenderListAccess;
import net.irisshaders.iris.shadows.ShadowRenderingState;
import org.jspecify.annotations.Nullable;

public class Iris1117Compat implements IrisCompat {

    @Override
    public @Nullable GpuTextureView skyColor() {
        return null;
    }

    @Override
    public boolean shadowsActive() {
        return ShadowRenderingState.areShadowsCurrentlyBeingRendered();
    }

    @Override
    public void setShadowScope(RenderSectionManager[] managers, UniformBufferManager[] uniforms, boolean shadow) {
        for (int f = 0 ; f < managers.length ; f++) {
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
