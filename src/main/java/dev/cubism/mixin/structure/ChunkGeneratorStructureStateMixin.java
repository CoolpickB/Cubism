package dev.cubism.mixin.structure;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.worldgen.structure.NetherComplexes;
import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.structure.StrongholdPositions;
import dev.cubism.worldgen.structure.StructureMargins;
import net.minecraft.core.Holder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * 立方体世界的要塞分布在少数几个面上，每个面一个（见 {@link StrongholdPositions}）。末影之眼读取
 * 相同的位置。立方体下界的下界要塞和堡垒遗迹也按同样方式放置。
 */
@Mixin(ChunkGeneratorStructureState.class)
public abstract class ChunkGeneratorStructureStateMixin {
	/** 只创建一次，使每个拆分后的集合保留一个放置方式，该放置方式是其环位置的键。 */
	@Shadow
	@Final
	private BiomeSource biomeSource;

	@Unique
	private volatile @Nullable List<Holder<StructureSet>> cubism$netherSets;

	@ModifyReturnValue(method = "generateRingPositions", at = @At("RETURN"))
	private CompletableFuture<List<ChunkPos>> cubism$onePerFace(
		CompletableFuture<List<ChunkPos>> rings, @Local(argsOnly = true) Holder<StructureSet> structureSet
	) {
		ChunkGeneratorStructureState state = (ChunkGeneratorStructureState) (Object) this;
		SeamLayout layout = StructureMargins.layout(state);
		if (layout != null && layout.nether && NetherComplexes.isComplex(structureSet.value())) {
			return CompletableFuture.completedFuture(
				NetherComplexes.positions(layout, state.getLevelSeed(), structureSet.value(), this.biomeSource.createResolver(
					state.randomState().createClimateSampler(SamplerContext.builder().enableCaches().build()))));
		}
		if (layout == null || !structureSet.is(BuiltinStructureSets.STRONGHOLDS)) {
			return rings;
		}
		return CompletableFuture.completedFuture(StrongholdPositions.positions(layout, state.getLevelSeed()));
	}

	/** 立方体下界的结构集合，其中下界要塞和堡垒遗迹按面放置，见 {@link NetherComplexes}。 */
	@ModifyReturnValue(method = "possibleStructureSets", at = @At("RETURN"))
	private List<Holder<StructureSet>> cubism$netherComplexes(List<Holder<StructureSet>> sets) {
		List<Holder<StructureSet>> split = this.cubism$netherSets;
		if (split == null) {
			SeamLayout layout = StructureMargins.layout((ChunkGeneratorStructureState) (Object) this);
			if (layout == null || !layout.nether) {
				return sets;
			}
			split = NetherComplexes.split(sets, StrongholdPositions.count(layout.overworldRadius() / 8) > StrongholdPositions.smallCount(layout.overworldRadius() / 8));
			this.cubism$netherSets = split;
		}
		return split;
	}
}
