package dev.cubism.mixin.system;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.system.PlanetPlace;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Each planet of a solar system has its own seed, so two planets with the same settings still differ. The chunk map
 * makes the noise and the structure placement of its level from this seed. Features keep the seed of the world.
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapSeedMixin {
	@WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getSeed()J"))
	private long cubism$planetSeed(ServerLevel level, Operation<Long> original, @Local(argsOnly = true) ChunkGenerator generator) {
		return PlanetPlace.seedOf(generator, original.call(level));
	}
}
