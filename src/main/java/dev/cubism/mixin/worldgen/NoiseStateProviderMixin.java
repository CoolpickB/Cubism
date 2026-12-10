package dev.cubism.mixin.worldgen;

import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.feature.stateproviders.DualNoiseProvider;
import net.minecraft.world.level.levelgen.feature.stateproviders.NoiseProvider;
import net.minecraft.world.level.levelgen.feature.stateproviders.NoiseThresholdProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * 噪声提供器按方块处的 3D 噪声挑选花朵，它们在立方体坐标处读取该噪声。存储
 * 坐标在每条棱处跳变，因此两个面上的花丛无法衔接。这些提供器仅将该位置
 * 用于其噪声。
 */
@Mixin({NoiseProvider.class, NoiseThresholdProvider.class, DualNoiseProvider.class})
public abstract class NoiseStateProviderMixin {
	@ModifyVariable(method = "getState", at = @At("HEAD"), argsOnly = true)
	private BlockPos cubism$cubePosition(BlockPos pos, @Local(argsOnly = true) LevelAccessor level) {
		SeamLayout layout = level instanceof WorldGenLevel region ? SeamLayout.of(region.getLevel()) : null;
		if (layout == null || !layout.inRegion(pos.getX(), pos.getZ())) {
			return pos;
		}
		int[] cube = new int[3];
		layout.toCube(layout.faceIndexAt(pos.getX()), pos.getX(), pos.getY(), pos.getZ(), cube);
		return new BlockPos(cube[0], cube[1], cube[2]);
	}
}
