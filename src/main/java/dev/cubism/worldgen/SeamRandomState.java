package dev.cubism.worldgen;

import dev.cubism.cube.SeamLayout;

/** Added to {@link net.minecraft.world.level.levelgen.RandomState} so that its samplers work in seam storage. */
public interface SeamRandomState {
	void cubism$enableSeams(SeamLayout layout);

	/**
	 * On a flat cube, gives {@code finalDensity}, the terrain density of the generator settings, the flat ground of the
	 * cube, so that heights, spawn and structures find the ground that the flat blocks fill.
	 */
	void cubism$enableFlat(net.minecraft.world.level.levelgen.densityfunction.DensityFunction finalDensity);
}
