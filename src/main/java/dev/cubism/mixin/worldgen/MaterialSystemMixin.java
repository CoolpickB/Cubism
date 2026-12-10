package dev.cubism.mixin.worldgen;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.VanillaHeights;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.BlockColumn;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.material.MaterialSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 冰冻海洋的冰山和风蚀恶地的石柱会从某个高度向下填充一列的空气直到地面。
 * 楔形之外的空间在构建表面之前就被清空，因此在棱之外它们填充了那片空气，而
 * 对角线上方的部分立在天空中，下方没有地面。现在它们只在自己面的地面上生长，
 * 并且只在楔形之内。
 *
 * <p>它们的高度也会朝棱逐渐降为零。每个面都沿自己的上方让它们向上生长，因此
 * 延伸到棱的形状会在那里以平切口结束，而形状无法越过棱弯折：在立方体表面上读取的噪声
 * 会把高大的石柱拉伸成越过棱的一堵墙。有了渐缩，靠近棱的形状会向下倾斜，并完整地结束于
 * 自己的面上。
 */
@Mixin(MaterialSystem.class)
public abstract class MaterialSystemMixin {
	/** 从棱向内的方块数，冰山或石柱的高度在此范围内从零增长到其原版值。 */
	@Unique
	private static final double TAPER = 16.0;

	@WrapOperation(
		method = "buildSurface",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/material/MaterialSystem;erodedBadlandsExtension(Lnet/minecraft/world/level/chunk/BlockColumn;IIILnet/minecraft/world/level/LevelHeightAccessor;)V")
	)
	private void cubism$hoodoosOnOwnGround(
		MaterialSystem system, BlockColumn column, int x, int z, int height, LevelHeightAccessor heights, Operation<Void> original,
		@Local(argsOnly = true) WorldGenerationContext context
	) {
		cubism$inWedge(context, column, x, z, height, wedge -> original.call(system, wedge, x, z, height, heights));
	}

	@WrapOperation(
		method = "buildSurface",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/material/MaterialSystem;frozenOceanExtension(ILnet/minecraft/world/level/biome/Biome;Lnet/minecraft/world/level/chunk/BlockColumn;Lnet/minecraft/core/BlockPos$MutableBlockPos;III)V")
	)
	private void cubism$icebergsOnOwnGround(
		MaterialSystem system, int minSurface, Biome biome, BlockColumn column, BlockPos.MutableBlockPos pos, int x, int z, int height,
		Operation<Void> original, @Local(argsOnly = true) WorldGenerationContext context
	) {
		cubism$inWedge(context, column, x, z, height, wedge -> original.call(system, minSurface, biome, wedge, pos, x, z, height));
	}

	/** 每个扩展的第二个 Math.min 是形状的高度：石柱为 Y 64 之上的高度，冰山为海面之上的高度。 */
	@WrapOperation(method = "erodedBadlandsExtension", at = @At(value = "INVOKE", target = "Ljava/lang/Math;min(DD)D", ordinal = 1))
	private double cubism$taperHoodoo(
		double a, double b, Operation<Double> original,
		@Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int z
	) {
		return original.call(a, b) * cubism$taper(x, z);
	}

	@WrapOperation(method = "frozenOceanExtension", at = @At(value = "INVOKE", target = "Ljava/lang/Math;min(DD)D", ordinal = 1))
	private double cubism$taperIceberg(
		double a, double b, Operation<Double> original,
		@Local(argsOnly = true, ordinal = 1) int x, @Local(argsOnly = true, ordinal = 2) int z
	) {
		return original.call(a, b) * cubism$taper(x, z);
	}

	@Unique
	private static double cubism$taper(int x, int z) {
		SeamLayout layout = SeamLayout.active();
		if (layout == null || !layout.inRegion(x, z)) {
			return 1.0;
		}
		int distance = Math.max(Math.abs(x - layout.offsetX(layout.faceIndexAt(x))), Math.abs(z));
		return Math.clamp((layout.radius - distance) / TAPER, 0.0, 1.0);
	}

	/**
	 * 在列上运行扩展，忽略楔形之外的写入，并为渐缩激活布局。
	 * 当列的顶部方块（{@code height} 下方一格）不在楔形内时跳过。
	 */
	@Unique
	private static void cubism$inWedge(WorldGenerationContext context, BlockColumn column, int x, int z, int height, Consumer<BlockColumn> extension) {
		SeamLayout layout = ((VanillaHeights) context).cubism$layout();
		if (layout == null) {
			extension.accept(column);
			return;
		}
		if (!layout.insideWedge(x, height - 1, z)) {
			return;
		}
		BlockColumn wedge = new BlockColumn() {
			@Override
			public BlockState getBlock(int y) {
				return column.getBlock(y);
			}

			@Override
			public void setBlock(int y, BlockState state) {
				if (layout.insideWedge(x, y, z)) {
					column.setBlock(y, state);
				}
			}
		};
		SeamLayout.withActive(layout, () -> {
			extension.accept(wedge);
			return null;
		});
	}
}
