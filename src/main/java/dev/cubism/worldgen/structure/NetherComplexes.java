package dev.cubism.worldgen.structure;

import dev.cubism.cube.SeamLayout;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.AbstractSpreadingStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.function.Predicate;

/**
 * 立方体下界的要塞和堡垒遗迹。按原版的分布，小立方体下界总共只有一两个，而且常常没有要塞，而有限的世界不能缺少它。这里每种都像
 * 要塞那样放置：在由种子决定的面上每面一个，数量与小立方体上的要塞数相同，且没有面同时拥有两种。比这更大的立方体保留这些，
 * 同时也采用原版分布，在那里会给出多得多的数量。
 */
public final class NetherComplexes {
	private static final int FORTRESS_SALT = 30084232;
	private static final int BASTION_SALT = 30084233;
	/** 原版测试堡垒遗迹起点生物群系时所用的高度。要塞可以在任何下界生物群系中开始。 */
	private static final int BIOME_Y = 33;
	private static final int[][] BIOME_SAMPLES = {{0, 0}, {24, 24}, {24, -24}, {-24, 24}, {-24, -24}};

	private NetherComplexes() {
	}

	/**
	 * 原版的要塞和堡垒遗迹结构集，拆分为各自一个结构集。具有固定位置的结构集是同心环结构集，由 {@link #positions} 给出位置以代替环。
	 */
	public static List<Holder<StructureSet>> split(List<Holder<StructureSet>> sets, boolean keepVanilla) {
		List<Holder<StructureSet>> result = new ArrayList<>(sets.size() + 2);
		for (Holder<StructureSet> set : sets) {
			if (!set.is(BuiltinStructureSets.NETHER_COMPLEXES) || keepVanilla) {
				result.add(set);
			}
			if (!set.is(BuiltinStructureSets.NETHER_COMPLEXES)) {
				continue;
			}
			for (StructureSet.StructureSelectionEntry entry : set.value().structures()) {
				int salt = entry.structure().is(BuiltinStructures.FORTRESS) ? FORTRESS_SALT : BASTION_SALT;
				// 数量为 0 可阻止原版搜索那些反正会被替换的环位置。
				ConcentricRingsStructurePlacement placement = new ConcentricRingsStructurePlacement(
					Vec3i.ZERO, AbstractSpreadingStructurePlacement.FrequencyReductionMethod.DEFAULT, 1.0F, salt, Optional.empty(), 0, 0, 0, HolderSet.empty()
				);
				result.add(Holder.direct(new StructureSet(entry.structure(), placement)));
			}
		}
		return result;
	}

	/** 对于由 {@link #split} 生成的结构集为 true。 */
	public static boolean isComplex(StructureSet set) {
		// 原版从不按环放置要塞或堡垒遗迹。
		return set.structures().size() == 1 && set.placement() instanceof ConcentricRingsStructurePlacement
			&& (set.structures().get(0).structure().is(BuiltinStructures.FORTRESS) || set.structures().get(0).structure().is(BuiltinStructures.BASTION_REMNANT));
	}

	/**
	 * 拆分后结构集的起始区块。位于结构无法使用的生物群系中的起点（例如玄武岩三角洲中的堡垒遗迹）会移到其面上最近的合适区块，
	 * 然后移到两种结构都没有的面上。有些种子没有这样的区块，因此立方体下界的堡垒遗迹可在任何生物群系中生成（见 StructureMixin）。
	 */
	public static List<ChunkPos> positions(SeamLayout nether, long seed, StructureSet set, BiomeResolver biomes) {
		Random random = new Random(seed * 0x9E3779B97F4A7C15L + 0x4E37);
		List<Integer> faces = new ArrayList<>();
		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			faces.add(face);
		}
		Collections.shuffle(faces, random);
		int count = StrongholdPositions.smallCount(nether.overworldRadius() / 8);
		Holder<Structure> structure = set.structures().get(0).structure();
		boolean fortress = structure.is(BuiltinStructures.FORTRESS);
		Predicate<ChunkPos> valid = chunk -> {
			// 原版在起始部件的中间测试生物群系，该点距离区块的角最多约 20 格，方向由部件的旋转决定。
			for (int[] offset : BIOME_SAMPLES) {
				int x = chunk.getMinBlockX() + offset[0];
				int z = chunk.getMinBlockZ() + offset[1];
				if (!structure.value().biomes().contains(biomes.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(BIOME_Y), QuartPos.fromBlock(z)))) {
					return false;
				}
			}
			return true;
		};
		// 堡垒遗迹从 Y 33 开始，此处楔形比面的范围窄。其起始部件距起始区块最多约 24 格，
		// 而楔形之外的起点不会生成。
		int reach = fortress ? StructureMargins.faceReach(nether) : Math.min(StructureMargins.faceReach(nether), nether.radius + BIOME_Y - BIOME_SAMPLES[1][0]);
		List<ChunkPos> positions = new ArrayList<>();
		for (int i = 0; i < 2 * count; i++) {
			// 两种结构都抽取每个位置，因此一种结构所在的面不会随另一种的数量而变化。
			int x = Math.floorDiv(nether.offsetX(faces.get(i)) + towardCenter(random, reach), 16);
			int z = Math.floorDiv(towardCenter(random, reach), 16);
			if (i < count == fortress) {
				ChunkPos found = nearestValid(nether, new ChunkPos(x, z), faces.get(i), reach, valid);
				for (int spare = 2 * count; found == null && spare < faces.size(); spare++) {
					found = nearestValid(nether, new ChunkPos(Math.floorDiv(nether.offsetX(faces.get(spare)), 16), 0), faces.get(spare), reach, valid);
				}
				positions.add(found == null ? new ChunkPos(x, z) : found);
			}
		}
		return positions;
	}

	/**
	 * [-reach, reach] 内的偏移量。位于 reach 处的起点立在其面的边缘、洞穴半高处，并跨过对角线，越过对角线的部分折叠到下一个面上。
	 * 两次均匀抽取之和使靠近中间的偏移比靠近边缘的更可能出现，从而减少跨棱的结构，又不需要把它们全部限制在大面中间的边界。
	 */
	private static int towardCenter(Random random, int reach) {
		return (int) Math.round((random.nextDouble() + random.nextDouble() - 1) * reach);
	}

	/**
	 * 在距面中心 {@code reach} 范围内、离 {@code start} 最近且通过 {@code valid} 的区块，或 null。它从起点向外按正方形环搜索，
	 * 并在第一个比当前最佳区块更远的环处停止：对一个大下界面做完整扫描曾需要将近一分钟。
	 */
	private static @Nullable ChunkPos nearestValid(SeamLayout nether, ChunkPos start, int face, int reach, Predicate<ChunkPos> valid) {
		int faceChunk = nether.offsetX(face) / 16;
		int minX = faceChunk + Math.floorDiv(-reach, 16);
		int maxX = faceChunk + Math.floorDiv(reach - 1, 16);
		int minZ = Math.floorDiv(-reach, 16);
		int maxZ = Math.floorDiv(reach - 1, 16);
		int maxRing = Math.max(Math.max(start.x() - minX, maxX - start.x()), Math.max(start.z() - minZ, maxZ - start.z()));
		ChunkPos best = null;
		long bestDistance = Long.MAX_VALUE;
		for (int ring = 0; ring <= maxRing && (long) ring * ring <= bestDistance; ring++) {
			for (int dx = -ring; dx <= ring; dx++) {
				int x = start.x() + dx;
				if (x < minX || x > maxX) {
					continue;
				}
				// 环两端的行是完整的。中间各行只有两端的区块位于环上。
				int step = Math.abs(dx) == ring ? 1 : Math.max(1, 2 * ring);
				for (int dz = -ring; dz <= ring; dz += step) {
					int z = start.z() + dz;
					if (z < minZ || z > maxZ) {
						continue;
					}
					long distance = (long) dx * dx + (long) dz * dz;
					// 距离相同时取 x 最小，再取 z 最小，与旧的完整扫描一致，以便旧世界保持原来的位置。
					boolean earlier = best != null && (x < best.x() || x == best.x() && z < best.z());
					if (distance < bestDistance || distance == bestDistance && earlier) {
						ChunkPos chunk = new ChunkPos(x, z);
						if (valid.test(chunk)) {
							best = chunk;
							bestDistance = distance;
						}
					}
				}
			}
		}
		return best;
	}
}
