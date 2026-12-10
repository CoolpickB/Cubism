package dev.cubism.worldgen.structure;

import com.mojang.datafixers.util.Pair;
import dev.cubism.cube.SeamLayout;
import dev.cubism.cube.SeamPaths;
import dev.cubism.mixin.structure.ChunkGeneratorInvoker;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * 立方体表面上随机分布放置方式的最近结构，用于 /locate、地图和海豚。
 * <p>
 * 原版围绕存储坐标逐环搜索放置单元格，并在第一个含有结构的环处停止。在存储中各个面并排摆放，因此跨过面棱的结构显得很远而找不到，
 * 而存储中相邻区域里的结构（可能在立方体较远的面上）反而先被找到。这里每个面都围绕该面上离来源最近的点逐环搜索，找到的每个结构
 * 都按其沿表面的距离排序。当一个面的下一环不可能包含比当前最佳更近的结构时，该面停止搜索。
 */
public final class CubeStructureSearch {
	private CubeStructureSearch() {
	}

	/** 必须在布局激活时运行，以使放置方式像生成器那样压缩其区块。 */
	public static @Nullable Pair<BlockPos, Holder<Structure>> nearest(
		ServerLevel level, SeamLayout layout, long seed, Map<RandomSpreadStructurePlacement, Set<Holder<Structure>>> placements,
		BlockPos source, int maxRadius, boolean createReference
	) {
		Vec3 from = Vec3.atCenterOf(source);
		if (!layout.inRegion(source.getX(), source.getZ())) {
			// 从太空中时，取来源下方的面。
			from = layout.ownerStorage(from);
			if (!layout.inRegion(Mth.floor(from.x), Mth.floor(from.z))) {
				return null;
			}
		}
		int ownFace = layout.faceIndexAt(Mth.floor(from.x));
		// 沿表面的距离是在各面所在平面上的点之间测量的，见 SeamPaths.distance。因此边界从移到其面所在平面上的来源开始：
		// 若从其真实高度开始，位于地下或山上的来源会离其他面更近或更远，搜索可能在找到更近的结构之前就停止。
		Vec3 cube = layout.storageToCube(ownFace, from.x, layout.centerY + layout.radius + 0.5, from.z);
		int half = layout.spacing / 2;
		int faces = SeamLayout.FACES.length;
		int[] anchorX = new int[faces];
		int[] anchorZ = new int[faces];
		double[] below = new double[faces];
		int[] storage = new int[3];
		for (int face = 0; face < faces; face++) {
			// 在一个面的存储中，X 和 Z 位于其平面内，Y 是其上方的高度。该面上离来源最近的点就是去掉高度的来源，
			// 并限制在区域内。
			// storageToCube 的立方体坐标以立方体为中心，而 toStorage 的则以存储中心为中心。
			layout.toStorage(face, Mth.floor(cube.x), Mth.floor(cube.y) + layout.centerY, Mth.floor(cube.z), storage);
			int offset = layout.offsetX(face);
			anchorX[face] = offset + Math.clamp(storage[0] - offset, -half + 1, half - 1);
			anchorZ[face] = Math.clamp(storage[2], -half + 1, half - 1);
			below[face] = face == ownFace ? 0.0 : Math.max(0.0, layout.radius - (storage[1] - layout.centerY));
		}

		StructureManager structureManager = level.structureManager();
		Pair<BlockPos, Holder<Structure>> best = null;
		double bestDistance = Double.MAX_VALUE;
		for (int ring = 0; ring <= maxRadius; ring++) {
			boolean open = false;
			for (Map.Entry<RandomSpreadStructurePlacement, Set<Holder<Structure>>> entry : placements.entrySet()) {
				RandomSpreadStructurePlacement placement = entry.getKey();
				int spacing = placement.spacing();
				int margin = StructureMargins.of(placement);
				int squeeze = margin == StructureMargins.NONE ? 0 : StructureMargins.maxSqueeze(layout, margin);
				// 此环中的结构在其面所在平面上离锚点至少这么远。沿表面的距离不会比直线距离更近，
				// 而且这条直线还要跨过来源在平面上方的高度。
				double inPlane = Math.max(0.0, (ring - 1) * spacing * 16.0 - squeeze - 16.0);
				for (int face = 0; face < faces; face++) {
					if (Math.hypot(below[face], inPlane) >= bestDistance) {
						continue;
					}
					open = true;
					int cellX = Math.floorDiv(SectionPos.blockToSectionCoord(anchorX[face]), spacing);
					int cellZ = Math.floorDiv(SectionPos.blockToSectionCoord(anchorZ[face]), spacing);
					int offset = layout.offsetX(face);
					for (int dx = -ring; dx <= ring; dx++) {
						boolean edgeX = dx == -ring || dx == ring;
						for (int dz = -ring; dz <= ring; dz++) {
							if (!edgeX && dz != -ring && dz != ring) {
								continue;
							}
							int x = cellX + dx;
							int z = cellZ + dz;
							// 跳过此面区域之外的单元格：它们属于其他面或不属于任何面。
							if ((x + 1) * spacing * 16 <= offset - half || x * spacing * 16 >= offset + half
								|| (z + 1) * spacing * 16 <= -half || z * spacing * 16 >= half) {
								continue;
							}
							ChunkPos chunk = placement.getPotentialStructureChunk(seed, x * spacing, z * spacing);
							int middleX = chunk.getMiddleBlockX();
							if (!layout.inRegion(middleX, chunk.getMiddleBlockZ()) || layout.faceIndexAt(middleX) != face) {
								continue;
							}
							Pair<BlockPos, Holder<Structure>> found = ChunkGeneratorInvoker.cubism$structureGeneratingAt(
								entry.getValue(), level, structureManager, createReference, placement, chunk
							);
							if (found == null) {
								continue;
							}
							double distance = SeamPaths.distance(layout, from, Vec3.atCenterOf(found.getFirst()));
							if (distance >= 0.0 && distance < bestDistance) {
								bestDistance = distance;
								best = found;
							}
						}
					}
				}
			}
			if (!open) {
				break;
			}
		}
		return best;
	}
}
