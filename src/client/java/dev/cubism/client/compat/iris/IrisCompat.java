package dev.cubism.client.compat.iris;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import org.jspecify.annotations.Nullable;

public interface IrisCompat {

    @Nullable GpuTextureView skyColor();

    boolean shadowsActive();

    void setShadowScope(RenderSectionManager[] managers, UniformBufferManager[] uniforms, boolean shadow);
}
