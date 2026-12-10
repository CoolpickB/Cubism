package dev.cubism.worldgen;

import dev.cubism.cube.SeamLayout;
import dev.cubism.mixin.worldgen.TrapezoidHeightAccessor;
import dev.cubism.mixin.worldgen.UniformHeightAccessor;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import org.jspecify.annotations.Nullable;

/**
 * 主世界立方体的高度。原版数据为从 -64 到 319 的一列放置矿石、雕刻器和结构，并使用锚点。在立方体上，每个锚点都直接解析为
 * 存储坐标：底部往上一格的锚点从核心顶部开始计数，其他锚点则将其原版 Y 经过 {@link SeamLayout#storageY}，后者把石头层和
 * 深板岩层拉伸到立方体的各层上。
 */
public interface VanillaHeights {
	int MIN_Y = -64;
	int TOP_Y = 319;
	int SEA_LEVEL = 63;

	/** 在 {@link WorldGenerationContext} 上实现：其生成器的主世界立方体，或 null。 */
	@Nullable SeamLayout cubism$layout();

	void cubism$setLayout(@Nullable SeamLayout layout);

	static int toStorage(WorldGenerationContext context, int vanillaY) {
		SeamLayout layout = ((VanillaHeights) context).cubism$layout();
		return layout == null ? vanillaY : layout.storageY(vanillaY);
	}

	/**
	 * 在高度提供器的范围内，每一个原版方块对应的存储方块数：不在立方体上时，以及对于不是两个锚点之间范围的提供器，为 1。
	 */
	static float stretch(HeightProvider provider, WorldGenerationContext context) {
		if (((VanillaHeights) context).cubism$layout() == null) {
			return 1.0F;
		}
		VerticalAnchor min;
		VerticalAnchor max;
		if (provider instanceof UniformHeightAccessor uniform) {
			min = uniform.cubism$min();
			max = uniform.cubism$max();
		} else if (provider instanceof TrapezoidHeightAccessor trapezoid) {
			min = trapezoid.cubism$min();
			max = trapezoid.cubism$max();
		} else {
			return 1.0F;
		}
		Integer vanillaMin = vanillaY(min);
		Integer vanillaMax = vanillaY(max);
		if (vanillaMin == null || vanillaMax == null || vanillaMax <= vanillaMin) {
			return 1.0F;
		}
		int span = max.resolveY(context) - min.resolveY(context);
		return span <= 0 ? 1.0F : (float) span / (vanillaMax - vanillaMin);
	}

	/** 锚点在原版主世界中的 Y，对于模组添加的锚点则为 null。 */
	private static @Nullable Integer vanillaY(VerticalAnchor anchor) {
		return switch (anchor) {
			case VerticalAnchor.Absolute(int y) -> y;
			case VerticalAnchor.AboveBottom(int offset) -> MIN_Y + offset;
			case VerticalAnchor.BelowTop(int offset) -> TOP_Y - offset;
			case VerticalAnchor.RelativeToSeaLevel(int offset) -> SEA_LEVEL + offset;
			default -> null;
		};
	}
}
