package dev.cubism.mixin.structure;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import dev.cubism.debug.StructureAudit;
import dev.cubism.worldgen.structure.StructureMargins;
import dev.cubism.worldgen.structure.WholeRooms;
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
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.StructureType;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * 面区域比其楔形更宽。起点位于区域中楔形之外部分的结构在那里找不到地面，
 * 会生成在不属于任何面的空间中，因此不会生成。
 */
@Mixin(Structure.class)
public abstract class StructureMixin {
	@Unique
	private static final int FORTRESS_TRIES = 16;
	/** 起点越过其所在面正方形的结构的最大移动距离，以方块为单位。 */
	@Unique
	private static final int MAX_SHIFT = 16;

	/**
	 * 将起点以最短的步长移动，使其整体位于其所在面的正方形之内，并在新位置重新测量其高度。
	 * 若它太宽无法做到，或步长超过 {@link #MAX_SHIFT}，则为 null。
	 */
	@Unique
	private static @Nullable StructureStart cubism$shiftOntoFace(
		SeamLayout layout, int offset, Structure structure, StructureStart start, ChunkGenerator generator, LevelHeightAccessor heights, RandomState randomState
	) {
		// 起点的包围盒为周围地形留有边距，因此测量的是各部件的包围盒。
		BoundingBox box = BoundingBox.encapsulatingBoxes(start.getPieces().stream().map(StructurePiece::getBoundingBox).toList()).orElseThrow();
		int dx = cubism$stepInside(box.minX() - offset, box.maxX() - offset, layout.radius);
		int dz = cubism$stepInside(box.minZ(), box.maxZ(), layout.radius);
		if (Math.abs(dx) > MAX_SHIFT || Math.abs(dz) > MAX_SHIFT) {
			return null;
		}
		int dy = 0;
		Optional<Heightmap.Types> heightmap = structure instanceof JigsawStructureAccessor jigsaw ? jigsaw.cubism$projectStartToHeightmap() : Optional.empty();
		if (heightmap.isPresent()) {
			// 起始部件立于其自身中心处的地面上，与 JigsawPlacement 的测量方式一致。
			BoundingBox first = start.getPieces().getFirst().getBoundingBox();
			int x = (first.minX() + first.maxX()) / 2;
			int z = (first.minZ() + first.maxZ()) / 2;
			dy = generator.getFirstFreeHeight(x + dx, z + dz, heightmap.get(), heights, randomState)
				- generator.getFirstFreeHeight(x, z, heightmap.get(), heights, randomState);
		}
		int moveY = dy;
		List<StructurePiece> pieces = start.getPieces();
		pieces.forEach(piece -> piece.move(dx, moveY, dz));
		return new StructureStart(structure, start.getChunkPos(), start.getReferences(), new PiecesContainer(pieces));
	}

	/**
	 * 沿一个轴的移动量，使 {@code min} 到 {@code max} 位于正方形之内且不在其边缘行上；当跨度
	 * 太宽无法做到时为 {@link Integer#MAX_VALUE}。
	 */
	@Unique
	private static int cubism$stepInside(int min, int max, int r) {
		int inner = r - 1;
		if (max - min > 2 * inner) {
			return Integer.MAX_VALUE;
		}
		return max > inner ? inner - max : min < -inner ? -inner - min : 0;
	}

	@ModifyReturnValue(method = "findValidGenerationPoint", at = @At("RETURN"))
	private Optional<Structure.GenerationStub> cubism$startInsideWedge(Optional<Structure.GenerationStub> stub, Structure.GenerationContext context) {
		SeamLayout layout = SeamLayout.of(context.chunkGenerator());
		if (stub.isEmpty() || layout == null) {
			return stub;
		}
		BlockPos start = stub.get().position();
		// 废弃矿井和要塞在生成时被移入其楔形（见 StructureMargins.settle）。
		// 要塞以 Y 0 作为其位置，对于小于 Tiny 的立方体，这个位置位于中心之下。
		StructureType<?> type = ((Structure) (Object) this).type();
		if (type == StructureType.MINESHAFT || type == StructureType.STRONGHOLD) {
			return stub;
		}
		return layout.insideWedge(start.getX(), start.getY(), start.getZ()) ? stub : Optional.empty();
	}

	/**
	 * 起始区块被向内挤压一段边距（见 {@link StructureMargins}），这是最后一道检查：不适合
	 * 其面和楔形的结构会向内再尝试至多 {@link StructureMargins#MAX_INWARD} 个区块，
	 * 若没有任何一次尝试合适则不生成。中心不完整位于其楔形内的远古城市不会
	 * 生成。废弃矿井会被抬升进其楔形。
	 */
	@WrapMethod(method = "generate")
	private StructureStart cubism$startFits(
		Holder<Structure> selected, ResourceKey<Level> dimension, RegistryAccess registryAccess, ChunkGenerator chunkGenerator,
		BiomeSource biomeSource, Climate.Sampler climateSampler, RandomState randomState, StructureTemplateManager templates, long seed,
		ChunkPos chunk, int references, LevelHeightAccessor heightAccessor, Predicate<Holder<Biome>> validBiome, Operation<StructureStart> original
	) {
		SeamLayout layout = SeamLayout.of(chunkGenerator);
		if (layout != null && layout.nether && selected.is(BuiltinStructures.BASTION_REMNANT)) {
			// 有限下界的堡垒遗迹是必定存在的，而某些种子的各个面全是玄武岩三角洲。
			validBiome = biome -> true;
		}
		StructureStart start = original.call(
			selected, dimension, registryAccess, chunkGenerator, biomeSource, climateSampler, randomState, templates, seed, chunk, references, heightAccessor, validBiome);
		if (!start.isValid() || layout == null) {
			return start;
		}
		boolean jigsaw = !layout.nether && selected.value().type() == StructureType.JIGSAW && !selected.is(BuiltinStructures.ANCIENT_CITY);
		if (jigsaw) {
			// 拼图放置没有边距，因此起点可能位于其面的正方形之外。只有正方形内的起点才会
			// 折叠到下一个面上（见 FoldedStarts），因此这样的结构只显示为位于其自身
			// 楔形中的那一片。小型结构向内移动刚好足够的距离，以完整立于其面上。较大的结构
			// 则从向内的一个区块重新生成，最远到正方形为止。两者都保留在其放置区块中。
			int offset = layout.offsetX(layout.faceIndexAt(chunk.getMiddleBlockX()));
			int cornerX = chunk.getMinBlockX() - offset;
			int cornerZ = chunk.getMinBlockZ();
			int dx = cornerX >= layout.radius ? -1 : cornerX < -layout.radius ? 1 : 0;
			int dz = cornerZ >= layout.radius ? -1 : cornerZ < -layout.radius ? 1 : 0;
			if (dx != 0 || dz != 0) {
				StructureStart shifted = cubism$shiftOntoFace(layout, offset, selected.value(), start, chunkGenerator, heightAccessor, randomState);
				if (shifted != null) {
					return cubism$audit(selected, shifted);
				}
				for (int steps = 1; steps <= StructureMargins.MAX_INWARD; steps++) {
					ChunkPos moved = new ChunkPos(chunk.x() + dx * steps, chunk.z() + dz * steps);
					int x = moved.getMinBlockX() - offset;
					int z = moved.getMinBlockZ();
					if (x >= layout.radius || x < -layout.radius || z >= layout.radius || z < -layout.radius) {
						continue;
					}
					StructureStart retry = original.call(
						selected, dimension, registryAccess, chunkGenerator, biomeSource, climateSampler, randomState, templates, seed, moved, references, heightAccessor, validBiome);
					if (retry.isValid()) {
						return cubism$audit(selected, new StructureStart(selected.value(), chunk, references, new PiecesContainer(WholeRooms.offEdge(layout, retry).getPieces())));
					}
				}
				return cubism$audit(selected, StructureStart.INVALID_START);
			}
		}
		StructureStart settled = StructureMargins.settle(layout, selected, start);
		if (settled != null && jigsaw) {
			settled = WholeRooms.offEdge(layout, settled);
		}
		if (settled != null) {
			return cubism$audit(selected, settled);
		}
		if (layout.nether && selected.is(BuiltinStructures.FORTRESS)) {
			// 原版可能生成没有烈焰人刷怪笼房间的下界要塞。有限下界不能缺少它，因此
			// 该要塞会根据附近区块的种子重新生成，并移回其放置区块。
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
				// 起点保留在其放置区块中，原版会在那里寻找它。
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
