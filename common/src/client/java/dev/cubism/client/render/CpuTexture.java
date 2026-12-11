package dev.cubism.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import java.util.function.Supplier;
import net.minecraft.client.renderer.texture.TextureResources;

/** A texture filled on the CPU and uploaded whole, in place of the DynamicTexture that 26.4 removed. */
final class CpuTexture {
	private final NativeImage pixels;
	private final TextureResources resources;

	CpuTexture(Supplier<String> label, int width, int height) {
		this.pixels = new NativeImage(width, height, false);
		this.resources = TextureResources.from2dImage(label, this.pixels, RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST));
	}

	NativeImage getPixels() {
		return this.pixels;
	}

	void upload() {
		this.pixels.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), this.resources.texture());
	}

	TextureResources resources() {
		return this.resources;
	}
}
