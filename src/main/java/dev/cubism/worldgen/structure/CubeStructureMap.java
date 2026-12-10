package dev.cubism.worldgen.structure;

import dev.cubism.cube.SeamLayout;
import dev.cubism.mixin.structure.SpreadingPlacementAccessor;
import dev.cubism.worldgen.CubeBiomeMap;
import dev.cubism.worldgen.CubeSettings;

import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 在不生成地形的情况下，估计一个种子可能拥有哪些结构，供"自定义"界面使用。当某个面的一个区块按生成器的算法是该结构集的放置区块，
 * 且那里的地表生物群系是该结构允许的生物群系时，该结构即被计入。地形规则（例如海底神殿所需的水深）不会被检查，因此这里列出的
 * 结构仍可能生成失败。要塞不是候选：每个世界都有要塞，位置见 {@link #strongholdPositions}。
 */
public final class CubeStructureMap {
	private CubeStructureMap() {
	}

	/** 立方体世界可以拥有的结构集，按注册表顺序排列。 */
	public static List<Holder<StructureSet>> candidates(HolderLookup<StructureSet> sets, MultiNoiseBiomeSource biomes) {
		Set<Holder<Biome>> possible = biomes.possibleBiomes();
		return sets.listElements()
			.filter(set -> set.value().placement() instanceof RandomSpreadStructurePlacement)
			.filter(set -> set.value().structures().stream().anyMatch(entry -> entry.structure().value().biomes().stream().anyMatch(possible::contains)))
			.map(set -> (Holder<StructureSet>) set)
			.toList();
	}

	/**
	 * 该种子拥有的候选结构集的键。给定 {@code wanted} 时，一旦找到所有想要的结构集，扫描就会结束，结果只包含到那时为止扫描找到的内容。
	 * 给定 {@code verifier} 时，只有生成器确实在某处生成了结构，该位置才被计入。当 {@code stop} 变为 true 时扫描也会结束。
	 *
	 * <p>扫描无法到达 {@link #SCAN_RADIUS} 之外，因此给定 {@code map} 时，如果立方体的其余部分能为某个结构集提供足够多处于合适
	 * 生物群系中的位置，该结构集也会被计入，见 {@link #likelyBeyondScan}。
	 */
	public static Set<ResourceKey<StructureSet>> find(
		CubeBiomeMap.Sampler sampler,
		CubeSettings cube,
		HolderLookup<StructureSet> sets,
		MultiNoiseBiomeSource biomes,
		List<Holder<StructureSet>> candidates,
		@Nullable Set<ResourceKey<StructureSet>> wanted,
		@Nullable StructureVerifier verifier,
		@Nullable CubeBiomeMap map,
		BooleanSupplier stop
	) {
		Set<ResourceKey<StructureSet>> found = new HashSet<>();
		List<Holder<StructureSet>> open = candidates.stream().filter(set -> wanted == null || set.unwrapKey().map(wanted::contains).orElse(false)).toList();
		scan(sampler, cube, sets, biomes, open, verifier, false, stop, (set, point) -> {
			set.unwrapKey().ifPresent(found::add);
			return true;
		});
		if (map != null) {
			SeamLayout layout = SeamLayout.of(cube);
			for (Holder<StructureSet> set : open) {
				if (set.unwrapKey().filter(found::contains).isEmpty() && likelyBeyondScan(set, layout, map)) {
					set.unwrapKey().ifPresent(found::add);
				}
			}
		}
		return found;
	}

	/** 扫描范围之外的立方体部分必须为一个结构集提供的、处于合适生物群系中的位置数，以使遗漏它的情况很少见。 */
	private static final double EXPECTED_PLACES = 5.0;
	/** 假定一个洞穴生物群系所占洞穴层的比例。地图只统计洞穴生物群系，而不统计其面积。 */
	private static final double CAVE_SHARE = 0.05;

	/**
	 * 某个结构集是否几乎必然在扫描范围之外的立方体部分上拥有结构。其放置方式的每个分布单元格容纳一个位置，每个位置按地表中具有
	 * 合适生物群系的比例计入。期望位置数为 {@link #EXPECTED_PLACES} 时，完全没有位置的概率低于 1%。
	 */
	private static boolean likelyBeyondScan(Holder<StructureSet> set, SeamLayout layout, CubeBiomeMap map) {
		if (layout.radius <= SCAN_RADIUS || !(set.value().placement() instanceof RandomSpreadStructurePlacement spread)) {
			return false;
		}
		double side = 2.0 * layout.radius;
		double scanned = 2.0 * SCAN_RADIUS;
		double cellBlocks = 16.0 * spread.spacing();
		double places = SeamLayout.FACES.length * (side * side - scanned * scanned) / (cellBlocks * cellBlocks) * ((SpreadingPlacementAccessor) spread).cubism$frequency();
		int cells = 0;
		int fitting = 0;
		Map<Holder<Biome>, Boolean> fit = new HashMap<>();
		for (Holder<Biome>[] face : map.surface) {
			for (Holder<Biome> biome : face) {
				if (biome != null) {
					cells++;
					if (fit.computeIfAbsent(biome, b -> fits(set, List.of(b)))) {
						fitting++;
					}
				}
			}
		}
		double share = cells == 0 ? 0.0 : (double) fitting / cells;
		if (share == 0.0 && fits(set, caveOnly(List.copyOf(map.present)))) {
			share = CAVE_SHARE;
		}
		return places * share >= EXPECTED_PLACES;
	}

	/**
	 * 一个结构集在立方体表面上的位置，表示为一个半径为 1、中心位于原点的立方体上的点。这些位置覆盖整个立方体。如果一个面的位置多于
	 * {@link #PIN_PLACES} 个，或单元格多于 {@link #PIN_CHECKS} 个，则给出其中的一个样本，分布在整个面上，以使扫描保持简短，
	 * 立方体也不会被位置填满。扫描每找到一个位置，就将其交给 {@code place}。
	 */
	public static void positions(
		CubeBiomeMap.Sampler sampler, CubeSettings cube, HolderLookup<StructureSet> sets, MultiNoiseBiomeSource biomes, Holder<StructureSet> set,
		@Nullable StructureVerifier verifier, BooleanSupplier stop, Consumer<Vector3f> place
	) {
		SeamLayout layout = SeamLayout.of(cube);
		scan(sampler, cube, sets, biomes, List.of(set), verifier, true, stop, (hit, point) -> {
			// 该位置是维度中的方块坐标：立方体中心位于中心高度。
			place.accept(new Vector3f(point[0], point[1] - layout.centerY, point[2]).div(layout.radius));
			return false;
		});
	}

	/** 要塞的位置，形式与 {@link #positions} 给出的相同。 */
	public static List<Vector3f> strongholdPositions(CubeSettings cube, long seed) {
		SeamLayout layout = SeamLayout.of(cube);
		List<Vector3f> points = new ArrayList<>();
		int[] point = new int[3];
		for (ChunkPos chunk : StrongholdPositions.positions(layout, seed)) {
			int x = chunk.getMiddleBlockX();
			layout.toCube(layout.faceIndexAt(x), x, layout.centerY + layout.radius, chunk.getMiddleBlockZ(), point);
			points.add(new Vector3f(point[0], point[1] - layout.centerY, point[2]).div(layout.radius));
		}
		return points;
	}

	/** 当该结构集中的每个结构都是从正方形之外移到其面上的拼图结构时为 true。 */
	private static boolean movesOntoFace(Holder<StructureSet> set) {
		return set.value().structures().stream().allMatch(entry -> entry.structure().value().type() == StructureType.JIGSAW && !entry.structure().is(BuiltinStructures.ANCIENT_CITY));
	}

	private static boolean fits(Holder<StructureSet> set, List<Holder<Biome>> biomes) {
		return set.value().structures().stream().anyMatch(entry -> biomes.stream().anyMatch(biome -> entry.structure().value().biomes().contains(biome)));
	}

	private static List<Holder<Biome>> caveOnly(List<Holder<Biome>> biomes) {
		return biomes.stream().filter(biome -> biome.is(Biomes.DEEP_DARK) || biome.is(Biomes.LUSH_CAVES) || biome.is(Biomes.DRIPSTONE_CAVES)).toList();
	}

	/**
	 * 搜索所扫描的、每个面中央正方形的半宽：即 Huge 立方体的整个面。更大的面拥有数十亿个区块，而且合适生物群系中的每种结构
	 * 反正都会在其上某处出现。
	 */
	private static final int SCAN_RADIUS = 1024;
	/** 从立方体顶部往下的各个面，即一个结构的标记点出现的顺序。 */
	private static final int[] SCAN_ORDER = {
		SeamLayout.indexOf(Direction.UP), SeamLayout.indexOf(Direction.EAST), SeamLayout.indexOf(Direction.WEST),
		SeamLayout.indexOf(Direction.SOUTH), SeamLayout.indexOf(Direction.NORTH), SeamLayout.indexOf(Direction.DOWN)
	};
	/** {@link #positions} 为一个面给出的最多位置数。 */
	private static final int PIN_PLACES = 100;
	/**
	 * {@link #positions} 为一个面检查的最多单元格数。一个单元格的开销是一个随机数，当放置方式允许在其中生成结构时还要加上一次
	 * 生物群系查询。只有位置才会让生成器付出开销。
	 */
	private static final int PIN_CHECKS = 100_000;

	/** 对某个结构集可以放置结构的区块调用。当该结构集不再需要更多区块时返回 true。 */
	private interface Hit {
		boolean accept(Holder<StructureSet> set, int[] cubePoint);
	}

	/** 对面的一个单元格调用。当该面的扫描结束时返回 true。 */
	private interface Cell {
		boolean visit(int x, int z);
	}

	/**
	 * 从粗到细访问一个矩形的单元格：先是步长较宽的网格，然后是将步长减半的单元格，直到每个单元格。无论访问在哪里结束，已访问的
	 * 单元格都分布在整个矩形上。当 {@code cell} 结束了访问时返回 true。
	 */
	private static boolean coarseToFine(int minX, int maxX, int minZ, int maxZ, Cell cell) {
		int top = Integer.highestOneBit(Math.max(maxX - minX, maxZ - minZ) + 1);
		for (int stride = top; stride >= 1; stride /= 2) {
			for (int x = minX; x <= maxX; x += stride) {
				for (int z = minZ; z <= maxZ; z += stride) {
					// 位于两倍步长网格上的单元格已在上一轮中访问过。
					if (stride < top && (x - minX) % (2 * stride) == 0 && (z - minZ) % (2 * stride) == 0) {
						continue;
					}
					if (cell.visit(x, z)) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static void scan(
		CubeBiomeMap.Sampler sampler, CubeSettings cube, HolderLookup<StructureSet> sets, MultiNoiseBiomeSource biomes,
		List<Holder<StructureSet>> open, @Nullable StructureVerifier verifier, boolean wholeCube, BooleanSupplier stop, Hit hit
	) {
		ChunkGeneratorStructureState state = ChunkGeneratorStructureState.createForNormal(sampler.randomState(), sampler.seed(), ChunkPos.ZERO, biomes, sets);
		SeamLayout layout = SeamLayout.of(cube);
		StructureMargins.register(state, layout);
		SeamLayout.withActive(layout, () -> {
			scan(sampler, layout, state, open, verifier, wholeCube, stop, hit);
			return null;
		});
	}

	private static void scan(
		CubeBiomeMap.Sampler sampler, SeamLayout layout, ChunkGeneratorStructureState state, List<Holder<StructureSet>> open,
		@Nullable StructureVerifier verifier, boolean wholeCube, BooleanSupplier stop, Hit hit
	) {
		Set<Holder<StructureSet>> remaining = new HashSet<>(open);
		int r = wholeCube ? layout.radius : Math.min(layout.radius, SCAN_RADIUS);
		// 放置在正方形之外的拼图结构会移到正方形上（见 StructureMixin），因此当扫描覆盖整个面时，会扫描到
		// 正方形之外的那么远处。
		int reach = r == layout.radius ? StructureMargins.MAX_INWARD * 16 : 0;
		Set<Holder<StructureSet>> movers = new HashSet<>();
		open.stream().filter(CubeStructureMap::movesOntoFace).forEach(movers::add);
		int[] cube3 = new int[3];
		for (int face : SCAN_ORDER) {
			if (remaining.isEmpty()) {
				break;
			}
			int center = layout.offsetX(face);
			int minChunkX = Math.floorDiv(center - r - reach, 16);
			int maxChunkX = Math.floorDiv(center + r + reach, 16);
			int minChunkZ = Math.floorDiv(-r - reach, 16);
			int maxChunkZ = Math.floorDiv(r + reach, 16);
			for (Holder<StructureSet> set : remaining.toArray(new Holder[0])) {
				if (stop.getAsBoolean()) {
					return;
				}
				boolean mover = movers.contains(set);
				int[] checks = {0};
				int[] places = {0};
				// 当该面的扫描结束时返回 true：搜索时在找到第一个位置时结束，标记点则在检查 PIN_CHECKS 个区块或
				// 找到 PIN_PLACES 个位置时结束。
				Cell chunk = (chunkX, chunkZ) -> {
					if (stop.getAsBoolean() || wholeCube && ++checks[0] > PIN_CHECKS) {
						return true;
					}
					// 拼图结构的起点：区块中 x 和 z 最小的那个角。
					int x = chunkX * 16;
					int z = chunkZ * 16;
					boolean past = Math.abs(x - center) > r || Math.abs(z) > r;
					if (past && (!mover || Math.abs(x - center) > r + reach || Math.abs(z) > r + reach || layout.faceIndexAt(x + 8) != face)
						|| !set.value().placement().isStructureChunk(state, chunkX, chunkZ)) {
						return false;
					}
					layout.toCube(face, Math.clamp(x, center - r, center + r), layout.centerY + layout.radius, Math.clamp(z, -r, r), cube3);
					Holder<Biome> here = sampler.surfaceBiomeAt(cube3[0], cube3[1], cube3[2]);
					// 洞穴生物群系的结构（如远古城市）没有适合它的地表生物群系。只有洞穴生物群系才计入：大多数地点的地下
					// 与地表是同一个普通生物群系，这会让该生物群系的所有结构在地表生物群系不合适的地方也通过。
					return (fits(set, List.of(here)) || fits(set, caveOnly(sampler.caveBiomesBelow(cube3, SeamLayout.FACES[face].getUnitVec3i()))))
						&& (verifier == null || verifier.generates(set, chunkX, chunkZ))
						&& (hit.accept(set, cube3) || wholeCube && ++places[0] >= PIN_PLACES);
				};
				boolean done;
				if (set.value().placement() instanceof RandomSpreadStructurePlacement spread) {
					// 每个单元格一个潜在区块：访问单元格比询问面上的每个区块便宜得多。
					int spacing = spread.spacing();
					int margin = StructureMargins.of(spread);
					int moved = margin == StructureMargins.NONE ? 0 : Math.ceilDiv(StructureMargins.maxSqueeze(layout, margin) / 16 + 2, spacing);
					Set<Long> tried = new HashSet<>();
					done = coarseToFine(
						Math.floorDiv(minChunkX, spacing) - moved, Math.floorDiv(maxChunkX, spacing) + moved,
						Math.floorDiv(minChunkZ, spacing) - moved, Math.floorDiv(maxChunkZ, spacing) + moved,
						(cellX, cellZ) -> {
							ChunkPos potential = spread.getPotentialStructureChunk(state.getLevelSeed(), cellX * spacing, cellZ * spacing);
							return potential.x() >= minChunkX && potential.x() <= maxChunkX && potential.z() >= minChunkZ && potential.z() <= maxChunkZ
								&& tried.add((long) potential.x() << 32 | (potential.z() & 0xFFFFFFFFL))
								&& chunk.visit(potential.x(), potential.z());
						}
					);
				} else {
					done = coarseToFine(minChunkX, maxChunkX, minChunkZ, maxChunkZ, chunk);
				}
				if (stop.getAsBoolean()) {
					return;
				}
				// 标记点继续到下一个面。搜索已找到该结构。
				if (done && !wholeCube) {
					remaining.remove(set);
				}
			}
		}
	}
}
