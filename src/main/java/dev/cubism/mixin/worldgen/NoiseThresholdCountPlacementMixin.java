package dev.cubism.mixin.worldgen;

import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.placement.NoiseThresholdCountPlacement;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.RepeatingPlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.util.function.Consumer;

/** 花丛和草丛在区块上方的立方体表面点读取其噪声，与珊瑚礁相同。 */
@Mixin(NoiseThresholdCountPlacement.class)
public abstract class NoiseThresholdCountPlacementMixin implements RepeatingPlacement {
	/** 原版的噪声缩放。 */
	private static final double CUBISM$FACTOR = 200.0;

	@Shadow
	public abstract double noiseLevel();

	@Shadow
	public abstract int belowNoise();

	@Shadow
	public abstract int aboveNoise();

	@Override
	public void modify(PlacementContext context, RandomSource random, BlockPos origin, Consumer<BlockPos> output) {
		SeamLayout layout = SeamLayout.of(context.generator());
		int count = layout == null || !layout.inRegion(origin.getX(), origin.getZ()) ? this.count(random, origin) : this.cubism$count(layout, origin);
		for (int i = 0; i < count; i++) {
			output.accept(origin);
		}
	}

	private int cubism$count(SeamLayout layout, BlockPos origin) {
		double[] surface = new double[3];
		layout.surfacePoint(origin.getX(), origin.getZ(), surface);
		double noise = Biome.BIOME_INFO_NOISE.get(surface[0] / CUBISM$FACTOR, surface[1] / CUBISM$FACTOR, surface[2] / CUBISM$FACTOR);
		return noise < this.noiseLevel() ? this.belowNoise() : this.aboveNoise();
	}
}
