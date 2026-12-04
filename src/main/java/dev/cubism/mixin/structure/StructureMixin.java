package dev.cubism.mixin.structure;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import dev.cubism.debug.StructureAudit;
import dev.cubism.worldgen.structure.StructureMargins;
import net.minecraft.core.Holder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.StructureType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Optional;
import java.util.function.Predicate;

/**
 * A face region is wider than its wedge. A structure that starts in the region outside the wedge finds no ground
 * there and would generate in space that belongs to no face, so it does not generate.
 */
@Mixin(Structure.class)
public abstract class StructureMixin {
	@Unique
	private static final int FORTRESS_TRIES = 16;

	@ModifyReturnValue(method = "findValidGenerationPoint", at = @At("RETURN"))
	private Optional<Structure.GenerationStub> cubism$startInsideWedge(Optional<Structure.GenerationStub> stub, Structure.GenerationContext context) {
		SeamLayout layout = SeamLayout.of(context.chunkGenerator());
		if (stub.isEmpty() || layout == null) {
			return stub;
		}
		BlockPos start = stub.get().position();
		// A mineshaft and a stronghold are moved into their wedge when they are generated (see StructureMargins.settle).
		// A stronghold names Y 0 as its position, which is under the center of a cube smaller than Tiny.
		StructureType<?> type = ((Structure) (Object) this).type();
		if (type == StructureType.MINESHAFT || type == StructureType.STRONGHOLD) {
			return stub;
		}
		return layout.insideWedge(start.getX(), start.getY(), start.getZ()) ? stub : Optional.empty();
	}

	/**
	 * The start chunk is squeezed inward by a margin (see {@link StructureMargins}), and this is the last check: a
	 * structure that does not fit its face and wedge tries again up to {@link StructureMargins#MAX_INWARD} chunks further
	 * inward, and does not generate when no try fits. An ancient city whose center is not whole in its wedge does not
	 * generate. A mineshaft is lifted into its wedge.
	 */
	@WrapMethod(method = "generate")
	private StructureStart cubism$startFits(
		Holder<Structure> selected, ResourceKey<Level> dimension, RegistryAccess registryAccess, ChunkGenerator chunkGenerator,
		BiomeSource biomeSource, Climate.Sampler climateSampler, RandomState randomState, StructureTemplateManager templates, long seed,
		ChunkPos chunk, int references, LevelHeightAccessor heightAccessor, Predicate<Holder<Biome>> validBiome, Operation<StructureStart> original
	) {
		SeamLayout layout = SeamLayout.of(chunkGenerator);
		if (layout != null && layout.nether && selected.is(BuiltinStructures.BASTION_REMNANT)) {
			// The bastions of a finite Nether are guaranteed, and the faces of some seeds are all basalt deltas.
			validBiome = biome -> true;
		}
		StructureStart start = original.call(
			selected, dimension, registryAccess, chunkGenerator, biomeSource, climateSampler, randomState, templates, seed, chunk, references, heightAccessor, validBiome);
		if (!start.isValid() || layout == null) {
			return start;
		}
		StructureStart settled = StructureMargins.settle(layout, selected, start);
		if (settled != null) {
			return cubism$audit(selected, settled);
		}
		if (layout.nether && selected.is(BuiltinStructures.FORTRESS)) {
			// Vanilla can make a fortress without a blaze spawner room. A finite Nether cannot do without one, so the
			// fortress is generated again from the seeds of nearby chunks, and moved back to the chunk of its placement.
			for (int tries = 1; tries <= FORTRESS_TRIES; tries++) {
				ChunkPos other = new ChunkPos(chunk.x() + tries, chunk.z());
				StructureStart retry = original.call(
					selected, dimension, registryAccess, chunkGenerator, biomeSource, climateSampler, randomState, templates, seed, other, references, heightAccessor, validBiome);
				if (!retry.isValid()) {
					continue;
				}
				retry.getPieces().forEach(piece -> piece.move(-16 * (other.x() - chunk.x()), 0, 0));
				StructureStart moved = new StructureStart(selected.value(), chunk, references, new PiecesContainer(retry.getPieces()));
				if (StructureMargins.settle(layout, selected, moved) != null) {
					return cubism$audit(selected, moved);
				}
			}
		}
		if (StructureMargins.of(selected) == StructureMargins.NONE) {
			return cubism$audit(selected, StructureStart.INVALID_START);
		}
		BoundingBox box = start.getBoundingBox();
		for (int steps = 1; steps <= StructureMargins.MAX_INWARD; steps++) {
			ChunkPos moved = StructureMargins.inward(layout, box, chunk, steps);
			if (moved.equals(chunk)) {
				break;
			}
			StructureStart retry = original.call(
				selected, dimension, registryAccess, chunkGenerator, biomeSource, climateSampler, randomState, templates, seed, moved, references, heightAccessor, validBiome);
			StructureStart settledRetry = retry.isValid() ? StructureMargins.settle(layout, selected, retry) : null;
			if (settledRetry != null) {
				// The start stays in the chunk of its placement, which is where vanilla looks for it.
				return cubism$audit(selected, new StructureStart(selected.value(), chunk, references, new PiecesContainer(settledRetry.getPieces())));
			}
		}
		return cubism$audit(selected, StructureStart.INVALID_START);
	}

	private static StructureStart cubism$audit(Holder<Structure> structure, StructureStart result) {
		if (StructureAudit.ENABLED) {
			StructureAudit.start(structure.unwrapKey().map(key -> key.identifier().toString()).orElse("?"), !result.isValid());
		}
		return result;
	}
}
