package dev.cubism.mixin.structure;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.structure.StructureMargins;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 不能跨越棱的结构，其起点距棱至少有一段边距（见 {@link StructureMargins}）。单元格的起始
 * 区块被向其所在面的中心挤压，而单元格挑选的区块就是进行生成的区块，因此当某区块是
 * 其附近某个单元格的移动后区块时，它就是放置区块。
 */
@Mixin(RandomSpreadStructurePlacement.class)
public abstract class RandomSpreadStructurePlacementMixin {
	@ModifyReturnValue(method = "getPotentialStructureChunk", at = @At("RETURN"))
	private ChunkPos cubism$moveInward(ChunkPos chunk) {
		SeamLayout layout = SeamLayout.active();
		int margin = layout == null ? StructureMargins.NONE : StructureMargins.of((RandomSpreadStructurePlacement) (Object) this);
		return margin == StructureMargins.NONE ? chunk : StructureMargins.squeeze(layout, margin, chunk);
	}

	@WrapMethod(method = "isPlacementChunk")
	private boolean cubism$isMovedChunk(ChunkGeneratorStructureState state, int sourceX, int sourceZ, Operation<Boolean> original) {
		SeamLayout layout = StructureMargins.layout(state);
		return SeamLayout.withActive(layout, () -> this.cubism$isMovedChunk(layout, state, sourceX, sourceZ, original));
	}

	@Unique
	private boolean cubism$isMovedChunk(@Nullable SeamLayout layout, ChunkGeneratorStructureState state, int sourceX, int sourceZ, Operation<Boolean> original) {
		RandomSpreadStructurePlacement placement = (RandomSpreadStructurePlacement) (Object) this;
		int margin = layout == null ? StructureMargins.NONE : StructureMargins.of(placement);
		if (margin == StructureMargins.NONE) {
			return original.call(state, sourceX, sourceZ);
		}
		int spacing = placement.spacing();
		int cellX = Math.floorDiv(sourceX, spacing);
		int cellZ = Math.floorDiv(sourceZ, spacing);
		int reach = Math.ceilDiv(StructureMargins.maxSqueeze(layout, margin) / 16 + 2, spacing);
		for (int dx = -reach; dx <= reach; dx++) {
			for (int dz = -reach; dz <= reach; dz++) {
				ChunkPos chunk = placement.getPotentialStructureChunk(state.getLevelSeed(), (cellX + dx) * spacing, (cellZ + dz) * spacing);
				if (chunk.x() == sourceX && chunk.z() == sourceZ) {
					return true;
				}
			}
		}
		return false;
	}
}
