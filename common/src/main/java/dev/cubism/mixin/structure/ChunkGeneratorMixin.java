package dev.cubism.mixin.structure;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cubism.CubismMod;
import java.util.concurrent.CompletableFuture;
import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.CubeSettings;
import dev.cubism.worldgen.SeamRandomState;
import dev.cubism.worldgen.VanillaHeights;
import dev.cubism.worldgen.structure.FoldedStarts;
import dev.cubism.worldgen.structure.StructureMargins;
import net.minecraft.core.HolderGetter;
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

/** {@link net.minecraft.server.level.ChunkMap} calls this right after it makes the RandomState of a level. */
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
			// The server makes the overworld first. A cube Nether beside a world without a cube gets the smallest cube.
			SeamLayout overworld = SeamLayout.ofServerLevel(Level.OVERWORLD);
			SeamLayout layout = SeamLayout.nether(overworld != null ? overworld : new SeamLayout(CubeSettings.DEFAULT.diameterChunks()));
			((CubeSettings.Holder) (Object) generator).cubism$setLayout(layout);
			((SeamRandomState) (Object) randomState).cubism$enableSeams(layout);
		} else if ((Object) this instanceof NoiseBasedChunkGenerator generator && generator.generatorSettings().is(CubismMod.SEAM_SETTINGS)) {
			CubeSettings settings = CubeSettings.of(generator);
			SeamLayout layout = SeamLayout.of(settings);
			((CubeSettings.Holder) (Object) generator).cubism$setLayout(layout);
			// The RandomState made its heights before the generator had a layout. The Nether keeps the vanilla heights.
			((VanillaHeights) (Object) randomState.verticalAnchors()).cubism$setLayout(layout);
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

	/** After the starts of a chunk, the starts of other faces that fold over an edge into it. */
	@ModifyReturnValue(method = "createStructures", at = @At("RETURN"))
	private CompletableFuture<ChunkAccess> cubism$foldStarts(
		CompletableFuture<ChunkAccess> starts,
		HolderGetter.Provider registries,
		ChunkGeneratorStructureState state,
		StructureManager structureManager,
		ChunkAccess centerChunk,
		StructureTemplateManager templates,
		ResourceKey<Level> level
	) {
		// The only caller passes the registries of the level, which the copies need to save and load their pieces.
		if ((Object) this instanceof NoiseBasedChunkGenerator generator && SeamLayout.isSeam(generator) && registries instanceof RegistryAccess access) {
			return starts.thenApply(chunk -> {
				FoldedStarts.addTo(generator, access, state, structureManager, chunk, templates, level);
				return chunk;
			});
		}
		return starts;
	}
}
