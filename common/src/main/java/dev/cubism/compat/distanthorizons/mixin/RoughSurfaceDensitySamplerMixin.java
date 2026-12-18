package dev.cubism.compat.distanthorizons.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.seibel.distanthorizons.common.wrappers.worldGeneration.RoughSurfaceDensitySampler;
import dev.cubism.worldgen.SeamRandomState;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * The quick pass samples the terrain density inside a wrapper of DH's own, which keeps the cube rewrite of the level's
 * samplers from reaching the terrain in it. The quick pass read the vanilla terrain at the storage position, flat or
 * hilly where the cube had other ground. The terrain is now read on the cube before DH wraps it.
 */
@Mixin(value = RoughSurfaceDensitySampler.class, remap = false)
abstract class RoughSurfaceDensitySamplerMixin {
	@ModifyArg(method = "<init>", at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/common/wrappers/worldGeneration/RoughSurfaceDensitySampler$DhCacheRoot;<init>(Lnet/minecraft/world/level/levelgen/densityfunction/DensityFunction;)V"))
	private static DensityFunction cubism$terrainOnCube(DensityFunction terrain, @Local(argsOnly = true) RandomState random) {
		return ((SeamRandomState) (Object) random).cubism$onCube(terrain);
	}
}
