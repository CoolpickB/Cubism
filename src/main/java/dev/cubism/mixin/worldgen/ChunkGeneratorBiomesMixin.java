package dev.cubism.mixin.worldgen;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ChunkGenerator.class)
public abstract class ChunkGeneratorBiomesMixin {
	/**
	 * 区块从其 {@link SeamLayout#generationFloor} 开始采样生物群系，其下方被清空的部分采用
	 * 最低采样行的生物群系。在面的平面正方形之外，列的每个高度都读取另一个表面点的
	 * 气候，而地面以下的气候曾占宽面区域生物群系计算的大部分工作量。
	 */
	@WrapOperation(
		method = "doCreateBiomes",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/biome/BiomeSource;createResolverForChunk(Lnet/minecraft/world/level/biome/Climate$Sampler;IIIIII)Lnet/minecraft/world/level/biome/BiomeResolver;")
	)
	private BiomeResolver cubism$biomesFromGenerationFloor(
		BiomeSource source, Climate.Sampler sampler, int minQuartX, int minQuartY, int minQuartZ, int sizeX, int sizeY, int sizeZ,
		Operation<BiomeResolver> original, @Local(argsOnly = true) ChunkAccess chunk
	) {
		SeamLayout layout = SeamLayout.of((ChunkGenerator) (Object) this);
		int floor = layout == null ? Integer.MIN_VALUE : layout.generationFloor(chunk.getPos());
		if (floor == Integer.MIN_VALUE || QuartPos.fromBlock(floor) <= minQuartY) {
			return original.call(source, sampler, minQuartX, minQuartY, minQuartZ, sizeX, sizeY, sizeZ);
		}
		int top = minQuartY + sizeY;
		int from = Math.min(QuartPos.fromBlock(floor), top - 1);
		BiomeResolver resolver = original.call(source, sampler, minQuartX, from, minQuartZ, sizeX, top - from, sizeZ);
		return (x, y, z) -> resolver.getNoiseBiome(x, Math.max(y, from), z);
	}
}
