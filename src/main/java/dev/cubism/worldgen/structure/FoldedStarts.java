package dev.cubism.worldgen.structure;

import dev.cubism.cube.SeamLayout;
import dev.cubism.debug.StructureAudit;
import dev.cubism.mixin.structure.PoolElementStructurePieceAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * 让拼图结构（村庄、前哨站、远古城市）、废弃矿井或下界要塞跨过立方体的棱。结构在其面的平坦平面上布局。越过棱的部分作为起点的
 * 副本进入相邻面，沿棱折叠过去（见 {@link SeamFold}）。该副本是相邻面某个区块中的起点，因此原版的引用、地形适配和放置都会像对待
 * 其他起点一样找到它，并且它随该区块一起保存。
 */
public final class FoldedStarts {
	/** 结构从其起始区块延伸的最远距离：八个区块，即引用的范围。 */
	private static final int REACH = 8 * 16;
	private static final Set<StructurePieceType> MINESHAFT_PIECES = Set.of(
		StructurePieceType.MINE_SHAFT_CORRIDOR, StructurePieceType.MINE_SHAFT_CROSSING, StructurePieceType.MINE_SHAFT_ROOM, StructurePieceType.MINE_SHAFT_STAIRS
	);
	private static final Map<ChunkGeneratorStructureState, Map<Long, List<StructureStart>>> STARTS = Collections.synchronizedMap(new WeakHashMap<>());

	private FoldedStarts() {
	}

	/** 向一个区块添加其他面的起点的折叠副本，这些副本的折叠部分以该区块为中心。 */
	public static void addTo(
		ChunkGenerator generator, RegistryAccess registries, ChunkGeneratorStructureState state, StructureManager manager,
		ChunkAccess host, StructureTemplateManager templates, ResourceKey<Level> level
	) {
		SeamLayout layout = SeamLayout.of(generator);
		ChunkPos hostPos = host.getPos();
		if (layout == null || !layout.inRegion(hostPos.getMiddleBlockX(), hostPos.getMiddleBlockZ())) {
			return;
		}
		int face = layout.faceIndexAt(hostPos.getMiddleBlockX());
		BlockPos hostMiddle = new BlockPos(hostPos.getMiddleBlockX(), 0, hostPos.getMiddleBlockZ());
		for (int from = 0; from < SeamLayout.FACES.length; from++) {
			for (int edge = 0; edge < SeamFold.EDGES; edge++) {
				SeamFold.Fold fold = layout.fold.get(from, edge);
				if (fold.to != face) {
					continue;
				}
				BoundingBox strip = fold.strip(host.getMinY(), host.getMaxY());
				if (!strip.isInside(hostMiddle)) {
					continue;
				}
				BlockPos flat = fold.inverse(hostMiddle);
				addFrom(generator, registries, state, manager, host, templates, level, layout, fold, strip, flat);
			}
		}
	}

	private static void addFrom(
		ChunkGenerator generator, RegistryAccess registries, ChunkGeneratorStructureState state, StructureManager manager,
		ChunkAccess host, StructureTemplateManager templates, ResourceKey<Level> level, SeamLayout layout,
		SeamFold.Fold fold, BoundingBox strip, BlockPos flat
	) {
		// 下界要塞或堡垒遗迹的起点向外到达洞穴中部，超出地面的半径。
		int r = StructureMargins.faceReach(layout);
		int offset = layout.offsetX(fold.from);
		// 地下结构绕其深度处的铰链折叠（见 SeamFold.Fold#atDepth），因此此区块的平坦位置沿棱法线移动两倍深度。
		// 窗口覆盖直到立方体底部的所有深度，在下界则覆盖直到顶板的所有高度。
		int deepest = layout.nether ? -layout.openHeight : Math.min(r, layout.surfaceY - host.getMinY());
		BlockPos hostMiddle = new BlockPos(host.getPos().getMiddleBlockX(), 0, host.getPos().getMiddleBlockZ());
		BlockPos deepFlat = fold.atDepth(deepest).inverse(hostMiddle);
		int minChunkX = Math.floorDiv(Math.min(flat.getX(), deepFlat.getX()) - REACH, 16);
		int maxChunkX = Math.floorDiv(Math.max(flat.getX(), deepFlat.getX()) + REACH, 16);
		int minChunkZ = Math.floorDiv(Math.min(flat.getZ(), deepFlat.getZ()) - REACH, 16);
		int maxChunkZ = Math.floorDiv(Math.max(flat.getZ(), deepFlat.getZ()) + REACH, 16);
		for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
			for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
				// 拼图结构从其区块中 x 和 z 最小的角开始，该位置位于其面的正方形内。
				// 该角可能位于棱行上，而区块延伸到棱之外。
				int cornerX = chunkX * 16 - offset;
				int cornerZ = chunkZ * 16;
				if (cornerX < -r || cornerX >= r || cornerZ < -r || cornerZ >= r) {
					continue;
				}
				for (StructureStart source : startsOf(generator, registries, state, templates, level, host, chunkX, chunkZ)) {
					StructureStart copy = copy(source, layout, fold, strip, host.getPos(), registries, templates);
					if (copy != null && manager.getStartForStructure(source.getStructure(), host) == null) {
						manager.setStartForStructure(source.getStructure(), copy, host);
					}
				}
			}
		}
	}

	/** 沿棱折叠的起点副本；当没有结构部件到达该条带，或副本以另一个区块为中心时为 null。 */
	private static StructureStart copy(
		StructureStart source, SeamLayout layout, SeamFold.Fold edgeFold, BoundingBox strip, ChunkPos host, RegistryAccess registries,
		StructureTemplateManager templates
	) {
		SeamFold.Fold startFold = edgeFold.atDepth(layout.hingeDepth(source.getPieces().getFirst().getBoundingBox().getCenter().getY()));
		List<Integer> hinges = layout.nether ? crossingHinges(source, layout, edgeFold, strip) : List.of();
		List<StructurePiece> pieces = new ArrayList<>();
		BoundingBox visible = null;
		for (StructurePiece piece : source.getPieces()) {
			// 下界要塞会上下起伏数十格，因此在下界每个部件都绕其自身高度附近的对角线折叠。
			// 若所有部件共用一个铰链，远低于或远高于它的部件就会偏离下一个面。
			SeamFold.Fold fold = layout.nether ? edgeFold.atDepth(nearest(hinges, layout.hingeDepth(piece.getBoundingBox().getCenter().getY()))) : startFold;
			BoundingBox folded = fold.apply(piece.getBoundingBox());
			if (!folded.intersects(strip) || layout.nether && !reachesWedge(layout, folded)) {
				continue;
			}
			StructurePiece foldedPiece;
			if (piece instanceof PoolElementStructurePiece pool) {
				foldedPiece = copyOf(pool, fold, templates);
			} else if (MINESHAFT_PIECES.contains(piece.getType()) || source.getStructure().type() == StructureType.FORTRESS) {
				foldedPiece = taggedCopyOf(piece, folded, fold, registries, templates);
			} else {
				return null;
			}
			if (StructureAudit.ENABLED) {
				StructureAudit.copied(foldedPiece, piece, fold);
			}
			BoundingBox inside = intersection(folded, strip);
			visible = visible == null ? inside : BoundingBox.encapsulating(visible, inside);
			pieces.add(foldedPiece);
		}
		if (visible == null) {
			return null;
		}
		BlockPos center = visible.getCenter();
		if (ChunkPos.containing(center).x() != host.x() || ChunkPos.containing(center).z() != host.z()) {
			return null;
		}
		StructureStart copy = new StructureStart(source.getStructure(), host, 0, new PiecesContainer(pieces));
		((StartClip) (Object) copy).cubism$setClip(strip);
		return copy;
	}

	/** 彼此相距在这么多格以内的铰链属于要塞的同一层。 */
	private static final int FLOOR_GAP = 6;

	/**
	 * 下界起点跨过对角线处各层的铰链，每层一个。同一层的部件高度不同，房间与走廊相差几格，而铰链每移动一格，折叠后的部件就移动两格。
	 * 因此每个部件都取离其高度最近那一层的铰链，同一层的部件在下一个面上保持在一起。一层取其最低的跨越部件的铰链。
	 */
	private static List<Integer> crossingHinges(StructureStart source, SeamLayout layout, SeamFold.Fold edgeFold, BoundingBox strip) {
		List<Integer> crossing = new ArrayList<>();
		for (StructurePiece piece : source.getPieces()) {
			int hinge = layout.hingeDepth(piece.getBoundingBox().getCenter().getY());
			BoundingBox folded = edgeFold.atDepth(hinge).apply(piece.getBoundingBox());
			if (reachesWedge(layout, piece.getBoundingBox()) && folded.intersects(strip) && reachesWedge(layout, folded)) {
				crossing.add(hinge);
			}
		}
		// 下界中的铰链是负的高度，因此最大的铰链对应最低的部件。
		crossing.sort(Collections.reverseOrder());
		List<Integer> floors = new ArrayList<>();
		for (int hinge : crossing) {
			if (floors.isEmpty() || floors.getLast() - hinge > FLOOR_GAP) {
				floors.add(hinge);
			}
		}
		return floors;
	}

	/** {@code hinges} 中离 {@code own} 最近的铰链；没有时为 {@code own}。 */
	private static int nearest(List<Integer> hinges, int own) {
		int best = own;
		int bestDistance = Integer.MAX_VALUE;
		for (int hinge : hinges) {
			if (Math.abs(hinge - own) < bestDistance) {
				best = hinge;
				bestDistance = Math.abs(hinge - own);
			}
		}
		return best;
	}

	private static PoolElementStructurePiece copyOf(PoolElementStructurePiece piece, SeamFold.Fold fold, StructureTemplateManager templates) {
		PoolElementStructurePieceAccessor access = (PoolElementStructurePieceAccessor) piece;
		BlockPos position = fold.apply(piece.getPosition());
		var rotation = piece.getRotation().getRotated(fold.rotation());
		// 使用源部件的包围盒，而不是来自元素的包围盒：布局在生成包围盒之后会在 Y 方向移动部件。
		BoundingBox box = fold.apply(piece.getBoundingBox());
		PoolElementStructurePiece copy = new PoolElementStructurePiece(
			templates, piece.getElement(), position, piece.getGroundLevelDelta(), rotation, box, access.cubism$liquidSettings()
		);
		for (JigsawJunction junction : piece.getJunctions()) {
			BlockPos source = fold.apply(new BlockPos(junction.getSourceX(), 0, junction.getSourceZ()));
			copy.addJunction(new JigsawJunction(source.getX(), junction.getSourceGroundY(), source.getZ(), junction.getDeltaY(), junction.getDestProjection()));
		}
		return copy;
	}

	/**
	 * 废弃矿井或要塞部件在其保存标签中记录自己的位置和形状：包围盒、朝向，对于矿井交叉口还有其方向，对于矿井房间还有其入口的包围盒。
	 * 副本是从该标签加载、并将以上各项全部折叠后的部件。
	 */
	private static StructurePiece taggedCopyOf(
		StructurePiece piece, BoundingBox folded, SeamFold.Fold fold, RegistryAccess registries, StructureTemplateManager templates
	) {
		// 废弃矿井和要塞部件不从资源管理器读取。
		StructurePieceSerializationContext context = new StructurePieceSerializationContext(null, registries, templates);
		CompoundTag tag = piece.createTag(context);
		tag.store("BB", BoundingBox.CODEC, folded);
		int facing = tag.getIntOr("O", -1);
		if (facing != -1) {
			tag.putInt("O", fold.rotation().rotate(Direction.from2DDataValue(facing)).get2DDataValue());
		}
		tag.read("D", Direction.LEGACY_ID_CODEC_2D).ifPresent(direction -> tag.store("D", Direction.LEGACY_ID_CODEC_2D, fold.rotation().rotate(direction)));
		tag.read("Entrances", BoundingBox.CODEC.listOf()).ifPresent(entrances ->
			tag.store("Entrances", BoundingBox.CODEC.listOf(), entrances.stream().map(fold::apply).toList()));
		return piece.getType().load(context, tag);
	}

	/**
	 * 包围盒是否有一部分位于其所在区域对应面的楔形内。下界折叠的条带与洞穴一样深，因此要塞的大多数部件会在楔形之外折叠进去。
	 * 若保留它们，它们不会绘制任何东西，还会把副本的中心从实际绘制的部件处移开。
	 */
	private static boolean reachesWedge(SeamLayout layout, BoundingBox box) {
		int offset = layout.offsetX(layout.faceIndexAt((box.minX() + box.maxX()) / 2));
		int x = nearestToZero(box.minX() - offset, box.maxX() - offset);
		int z = nearestToZero(box.minZ(), box.maxZ());
		return Math.max(x, z) <= box.maxY() - layout.centerY;
	}

	private static int nearestToZero(int min, int max) {
		return min > 0 ? min : max < 0 ? -max : 0;
	}

	private static BoundingBox intersection(BoundingBox a, BoundingBox b) {
		return new BoundingBox(
			Math.max(a.minX(), b.minX()), Math.max(a.minY(), b.minY()), Math.max(a.minZ(), b.minZ()),
			Math.min(a.maxX(), b.maxX()), Math.min(a.maxY(), b.maxY()), Math.min(a.maxZ(), b.maxZ())
		);
	}

	/**
	 * 原版为一个区块生成的拼图起点，按 {@link ChunkGenerator#createStructures} 的方式选择。起点只取决于种子和位置，因此结果就是
	 * 该区块生成时会产生的起点。已保存的起点会保留，用于该区块相邻区块的折叠。
	 */
	private static List<StructureStart> startsOf(
		ChunkGenerator generator, RegistryAccess registries, ChunkGeneratorStructureState state, StructureTemplateManager templates,
		ResourceKey<Level> level, LevelHeightAccessor heights, int chunkX, int chunkZ
	) {
		Map<Long, List<StructureStart>> cache = STARTS.computeIfAbsent(state, key -> new ConcurrentHashMap<>());
		return cache.computeIfAbsent(ChunkPos.pack(chunkX, chunkZ), key -> {
			List<StructureStart> starts = new ArrayList<>();
			Climate.Sampler climate = state.randomState().createClimateSampler(SamplerContext.builder().enableCaches().build());
			for (Holder<StructureSet> set : state.possibleStructureSets()) {
				StructureStart start = startOf(set, generator, registries, state, templates, level, heights, climate, chunkX, chunkZ);
				if (start != null && (start.getStructure().type() == StructureType.JIGSAW || start.getStructure().type() == StructureType.MINESHAFT
					|| start.getStructure().type() == StructureType.FORTRESS)) {
					starts.add(start);
				}
			}
			return starts;
		});
	}

	/**
	 * 一个结构集在区块中生成的有效起点，按 {@link ChunkGenerator#createStructures} 的方式选择：按权重依次尝试各选项，直到有一个
	 * 生成成功。当该区块不是该结构集的放置区块，或没有选项生成成功时返回 null。
	 */
	public static @Nullable StructureStart startOf(
		Holder<StructureSet> set, ChunkGenerator generator, RegistryAccess registries, ChunkGeneratorStructureState state,
		StructureTemplateManager templates, ResourceKey<Level> level, LevelHeightAccessor heights, Climate.Sampler climate, int chunkX, int chunkZ
	) {
		if (!set.value().placement().isStructureChunk(state, chunkX, chunkZ)) {
			return null;
		}
		List<StructureSet.StructureSelectionEntry> options = new ArrayList<>(set.value().structures());
		WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(0L));
		random.setLargeFeatureSeed(state.getLevelSeed(), chunkX, chunkZ);
		int total = 0;
		for (StructureSet.StructureSelectionEntry option : options) {
			total += option.weight();
		}
		while (!options.isEmpty()) {
			int choice = options.size() == 1 ? 0 : random.nextInt(total);
			int index = 0;
			if (options.size() > 1) {
				for (StructureSet.StructureSelectionEntry option : options) {
					choice -= option.weight();
					if (choice < 0) {
						break;
					}
					index++;
				}
			}
			StructureSet.StructureSelectionEntry selected = options.get(index);
			Structure structure = selected.structure().value();
			Predicate<Holder<Biome>> validBiome = structure.biomes()::contains;
			StructureStart start = structure.generate(
				selected.structure(), level, registries, generator, generator.getBiomeSource(), climate, state.randomState(),
				templates, state.getLevelSeed(), new ChunkPos(chunkX, chunkZ), 0, heights, validBiome
			);
			if (start.isValid()) {
				return start;
			}
			options.remove(index);
			total -= selected.weight();
		}
		return null;
	}
}
