package dev.cubism.mixin.mob;

import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.chunk.ChunkGenerator;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ServerLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在楔形之外，面区域只有被清空的空气，但服务端在那里读取所有者面的水和地面。生物曾在那片空气中生成，
 * 并在下一刻被移到所有者面。客户端在那一刻把它们显示在被清空的空气中，也就是棱之外的天空。所有者面会生成它自己的生物。
 */
@Mixin(NaturalSpawner.class)
public abstract class NaturalSpawnerMixin {
	@Inject(method = "isValidSpawnPostitionForType", at = @At("HEAD"), cancellable = true)
	private static void cubism$onlyInsideWedge(
		ServerLevel level, MobCategory category, StructureManager structures, ChunkGenerator generator, MobSpawnSettings.SpawnerData data,
		BlockPos.MutableBlockPos pos, double nearestPlayerDistanceSqr, CallbackInfoReturnable<Boolean> cir
	) {
		SeamLayout layout = SeamLayout.of(level);
		if (layout != null && layout.inRegion(pos.getX(), pos.getZ()) && !layout.insideWedge(pos.getX(), pos.getY(), pos.getZ())) {
			cir.setReturnValue(false);
		}
	}

	/** 区块生成时放置的生物也遵循相同的规则。 */
	@WrapOperation(method = "spawnMobsForChunkGeneration", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/SpawnPlacements;isSpawnPositionOk(Lnet/minecraft/world/entity/EntityType;Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;)Z"))
	private static boolean cubism$generatedOnlyInsideWedge(EntityType<?> type, LevelReader reader, BlockPos pos, Operation<Boolean> original, @Local(argsOnly = true) ServerLevelAccessor level) {
		SeamLayout layout = SeamLayout.of(level.getLevel());
		if (layout != null && layout.inRegion(pos.getX(), pos.getZ()) && !layout.insideWedge(pos.getX(), pos.getY(), pos.getZ())) {
			return false;
		}
		return original.call(type, reader, pos);
	}
}
