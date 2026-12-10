package dev.cubism.worldgen.structure;

import dev.cubism.cube.SeamLayout;

import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * 立方体世界中要塞的起点位置。原版把它们放在围绕世界原点的环上，而立方体世界的原点是某个面上的一个点。这里要塞均匀分配到各个面，
 * 面由种子决定。数量随立方体大小增长：最小尺寸时为一个，边长 128 个区块时为三个，超过后按原版第一环中容纳一个要塞的面积每份
 * 一个，最多为原版的 128 个。拥有多个要塞的面被划分为网格，每个单元格一个。起点远离面的棱，使整个要塞在其深度处都能放入该面的楔形中。
 */
public final class StrongholdPositions {
	private static final int MIN_DIAMETER_CHUNKS = 24;
	private static final int MAX_DIAMETER_CHUNKS = 128;
	private static final int SMALL_MAX = 3;
	private static final int MAX_STRONGHOLDS = 128;
	/** 原版第一环在距原点 2816 格内容纳 3 个要塞，约为每这么多平方格 1 个。 */
	private static final double AREA_PER_STRONGHOLD = 6.0 * 2048 * 2048 / SMALL_MAX;
	/** 在网格单元格中，起点在每一侧保留单元格的这一比例为空，以免两个单元格的要塞紧挨在一起。 */
	private static final double CELL_MARGIN = 0.2;
	/** 要塞从其起点延伸的最大距离（以格为单位），以及原版给予它的最小深度。 */
	private static final int REACH = 64;
	private static final int LEAST_DEPTH = 11;

	private StrongholdPositions() {
	}

	/** 边长不超过 49 个区块时为 1，不超过 101 时为 2，再往上为 3。下界按此数量放置其要塞和堡垒遗迹。 */
	public static int smallCount(int diameterChunks) {
		double step = (double) (diameterChunks - MIN_DIAMETER_CHUNKS) / (MAX_DIAMETER_CHUNKS - MIN_DIAMETER_CHUNKS);
		return Math.max(1, Math.min(SMALL_MAX, (int) Math.round(1 + (SMALL_MAX - 1) * step)));
	}

	/** 要塞数量：{@link #smallCount}，边长超过 128 个区块后，按表面积每份一个。 */
	public static int count(int diameterChunks) {
		double width = diameterChunks * 16.0;
		int byArea = (int) Math.min(MAX_STRONGHOLDS, Math.round(6.0 * width * width / AREA_PER_STRONGHOLD));
		return Math.max(smallCount(diameterChunks), byArea);
	}

	public static List<ChunkPos> positions(SeamLayout layout, long seed) {
		Random random = new Random(seed * 0x9E3779B97F4A7C15L + 0x5712);
		List<Integer> faces = new ArrayList<>();
		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			faces.add(face);
		}
		Collections.shuffle(faces, random);
		// 这么靠外的起点在地表下 REACH + LEAST_DEPTH 深度以内都能把整个范围保持在楔形中。更深的会由
		// StructureMargins#settle 抬升。小立方体保留中间三分之一，为抬升留出空间。
		int r = layout.radius;
		int spread = Math.max(0, Math.max(Math.min(r / 3, r - LEAST_DEPTH - REACH), r - LEAST_DEPTH - 2 * REACH));
		List<ChunkPos> positions = new ArrayList<>();
		int count = count(layout.radius / 8);
		int faceCount = faces.size();
		for (int i = 0; i < count; i++) {
			int onFace = count / faceCount + (i % faceCount < count % faceCount ? 1 : 0);
			int grid = (int) Math.ceil(Math.sqrt(onFace));
			int slot = i / faceCount;
			double cell = 2.0 * spread / grid;
			double margin = grid > 1 ? CELL_MARGIN : 0.0;
			double u = -spread + (slot % grid + margin + (1 - 2 * margin) * random.nextDouble()) * cell;
			double v = -spread + (slot / grid + margin + (1 - 2 * margin) * random.nextDouble()) * cell;
			int centerX = layout.offsetX(faces.get(i % faceCount));
			positions.add(new ChunkPos(Math.floorDiv(centerX + (int) Math.round(u), 16), Math.floorDiv((int) Math.round(v), 16)));
		}
		return positions;
	}
}
