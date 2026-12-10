package dev.cubism.mixin.structure;

import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.CubeSettings;
import dev.cubism.worldgen.SeamRandomState;
import dev.cubism.worldgen.structure.FoldedStarts;
import dev.cubism.worldgen.structure.StructureMargins;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** {@link net.minecraft.server.level.ChunkMap} 在创建某个 level 的 RandomState 之后立即调用此方法。 */
@Mixin(ChunkGenerator.class)
public abstract class ChunkGeneratorMixin {
	@Inject(method = "createState", at = @At("HEAD"))
	private void cubism$enableSeams(
		HolderLookup<StructureSet> structureSets,
		RandomState randomState,
		long legacyLevelSeed,
		CallbackInfoReturnable<ChunkGeneratorStructureState> cir
	) {
		if ((Object) this instanceof NoiseBasedChunkGenerator generator && SeamLayout.isNether(generator)) {
			// 服务器首先创建主世界。位于无立方体世界旁的立方体下界会得到最小的立方体。
			SeamLayout overworld = SeamLayout.ofServerLevel(Level.OVERWORLD);
			SeamLayout layout = SeamLayout.nether(overworld != null ? overworld : new SeamLayout(CubeSettings.DEFAULT.diameterChunks()));
			((CubeSettings.Holder) (Object) generator).cubism$setLayout(layout);
			((SeamRandomState) (Object) randomState).cubism$enableSeams(layout);
		} else if ((Object) this instanceof NoiseBasedChunkGenerator generator && generator.generatorSettings().is(CubismMod.SEAM_SETTINGS)) {
			CubeSettings settings = CubeSettings.of(generator);
			SeamLayout layout = SeamLayout.of(settings);
			((CubeSettings.Holder) (Object) generator).cubism$setLayout(layout);
			SeamRandomState.setUp(randomState, settings, layout, generator.generatorSettings().value(), generator.getBiomeSource());
		}
	}

	@Inject(method = "createState", at = @At("RETURN"))
	private void cubism$registerMargins(
		HolderLookup<StructureSet> structureSets,
		RandomState randomState,
		long legacyLevelSeed,
		CallbackInfoReturnable<ChunkGeneratorStructureState> cir
	) {
		if ((Object) this instanceof NoiseBasedChunkGenerator generator && SeamLayout.isSeam(generator)) {
			StructureMargins.register(cir.getReturnValue(), SeamLayout.of(generator));
		}
	}

	/** 在某区块的结构起点之后，加上其他面中越过棱折叠进该区块的结构起点。 */
	@Inject(method = "createStructures", at = @At("TAIL"))
	private void cubism$foldStarts(
		RegistryAccess registries,
		ChunkGeneratorStructureState state,
		StructureManager structureManager,
		ChunkAccess centerChunk,
		StructureTemplateManager templates,
		ResourceKey<Level> level,
		CallbackInfo ci
	) {
		if ((Object) this instanceof NoiseBasedChunkGenerator generator && SeamLayout.isSeam(generator)) {
			FoldedStarts.addTo(generator, registries, state, structureManager, centerChunk, templates, level);
		}
	}
}
