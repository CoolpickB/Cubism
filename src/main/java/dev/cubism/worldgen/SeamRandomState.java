package dev.cubism.worldgen;

import dev.cubism.cube.SeamLayout;
import dev.cubism.mixin.worldgen.RandomStateAccessor;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

/** 添加到 {@link net.minecraft.world.level.levelgen.RandomState} 上，使其采样器在接缝存储中工作。 */
public interface SeamRandomState {
	void cubism$enableSeams(SeamLayout layout);

	/**
	 * 在平坦立方体上，将立方体的平坦地面赋给 {@code finalDensity}（生成器设置的地形密度），使高度、出生点和结构
	 * 能找到平坦方块所填充的地面。
	 */
	void cubism$enableFlat(net.minecraft.world.level.levelgen.densityfunction.DensityFunction finalDensity);

	/**
	 * 为立方体设置随机状态和生物群系源：接缝、平坦地面、气候偏移和气候规则。请先设置棱的圆角。世界和自定义界面的
	 * 结构检查都使用它，使两者放置相同的结构。
	 */
	static void setUp(RandomState random, CubeSettings settings, SeamLayout layout, NoiseGeneratorSettings noise, BiomeSource biomes) {
		((SeamRandomState) (Object) random).cubism$enableSeams(layout);
		if (layout.flat() != null) {
			((SeamRandomState) (Object) random).cubism$enableFlat(noise.noiseRouter().finalDensity());
		}
		if (settings.shiftsClimate()) {
			RandomStateAccessor router = (RandomStateAccessor) (Object) random;
			router.cubism$setRouter(CubeDensityFunctions.withClimateShift(router.cubism$getRouter(), settings.temperature(), settings.humidity()));
		}
		if (biomes instanceof CubeClimate.Source source) {
			source.cubism$setClimate(CubeClimate.of(settings, source.cubism$parameters(), layout));
		}
	}
}
