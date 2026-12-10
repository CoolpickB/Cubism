package dev.cubism.worldgen;

import dev.cubism.cube.SeamLayout;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

/** 平坦立方体的地形密度：立方体表面以下的深度，所以地面一直到表面都是实心的。 */
public record FlatDensitySampler(SeamLayout layout) implements DensitySampler {
	@Override
	public float sampleValue(SamplerContext context, int x, int y, int z) {
		return this.layout.inRegion(x, z) ? (float) this.layout.depthAt(x, y, z) : -1.0F;
	}

	@Override
	public void sampleVolume(SamplerContext context, DensityBuffer buffer, DensityVolume volume) {
		DensitySampler.sampleVolumeNaive(context, buffer, volume, this);
	}
}
