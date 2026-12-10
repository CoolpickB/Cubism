package dev.cubism.mixin.worldgen;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.worldgen.structure.FeatureTransaction;
import dev.cubism.core.CoreCavern;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.SnowAndFreezeFeature;
import net.minecraft.world.level.levelgen.placement.FeaturePlacer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FeaturePlacer.class)
public abstract class FeaturePlacerMixin {
	@WrapOperation(
		method = "place(Lnet/minecraft/world/level/levelgen/placement/PlacedFeature;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;Z)Z",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/feature/Feature;place(Lnet/minecraft/world/level/WorldGenLevel;Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;)Z")
	)
	private boolean cubism$wholeOrNothing(
		Feature feature, WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin, Operation<Boolean> original
	) {
		SeamLayout layout = SeamLayout.of(level.getLevel());
		// 雪和冰覆盖整个区块，每列一个方块：它们不会有任何部分悬空。
		// 平坦立方体没有地物，与原版超平坦一样。寒冷的生物群系仍会结冰和积雪，核心仍保留其洞穴。
		if (layout != null && layout.flat() != null && !(feature instanceof SnowAndFreezeFeature) && !(feature instanceof CoreCavern)) {
			return false;
		}
		if (layout == null || feature instanceof SnowAndFreezeFeature) {
			return original.call(feature, level, generator, random, origin);
		}
		return FeatureTransaction.place(layout, origin, () -> original.call(feature, level, generator, random, origin), level);
	}
}
