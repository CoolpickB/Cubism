package dev.cubism.core;

import com.mojang.serialization.MapCodec;
import dev.cubism.cube.SeamLayout;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BuddingAmethystBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

/**
 * 内部基岩立方体的面。地形的洞穴向下延伸到这里（见 {@code CubeCoreFloorFunction}），此地物只负责修饰该立方体。
 * 它的面被设为普通基岩，使原版基岩噪声不会使其变得粗糙，外壳之下的内部被设为空气。立方体角和棱上的几个位置
 * （每个面都相同）是萌发基岩，如果附近有接触空气或静止水的方块，就沿棱移动到该方块。它旁边的一些方块一开始就
 * 已长出沉重核心。每个立方体坐标由拥有它的面写入，空气则在该面的坐标系中读取，因此棱方块的所有者看不到对角线
 * 另一侧的空气。
 *
 * <p>在下界中，核心是地面之下的下界岩立方体，其面是存储 Y 0 处的基岩地面。该核心并未存储，因此只会清除地面
 * 之上松散的基岩，并在其棱和角上放置萌发基岩。
 */
public record CoreCavern() implements Feature {
	public static final MapCodec<CoreCavern> CODEC = MapCodec.unit(CoreCavern::new);

	/**
	 * 立方体的面是原版基岩带的第二个方块，原版规则会将基岩带的其余部分散布在其上方，由此地物清除
	 * （见 {@link #LOOSE_BEDROCK}）。核心最深时，基岩带的底部就是存储的底部，因此面不能再低，否则其下方无法
	 * 保留外壳。
	 */
	public static final int BEDROCK_TOP = 1;
	/** 核心上方的熔岩海高出其面这么多个方块。 */
	public static final int LAVA_SEA_HEIGHT = 8;
	/** 熔岩海沿面方向与核心的每条棱都保持这么远的距离。 */
	public static final int LAVA_SEA_EDGE_MARGIN = 40;
	/**
	 * 核心的实心基岩。原版有 1 个实心方块，但厚度为 1 的外壳会使空腔位于萌发基岩之下，沉重核心就会长进空腔。
	 * 内部为空气，一直到中心。
	 */
	private static final int SHELL = 2;
	/**
	 * 萌发基岩按每个核心计数，而不是按每个方块给定概率：小核心外壳上的方块太少，概率高到足以让它有一些时，
	 * 运气好的核心会得到几十个。没有熔岩海的核心在 2 或 3 个角上有萌发基岩，有熔岩海的核心在全部 8 个角上都有，
	 * 这样到达大核心某个角的玩家就知道能在那里找到它。核心宽度每增加这么多方块，棱上就多 1 个位置。
	 */
	private static final int BUDDING_CORNERS = 2;
	private static final int WIDTH_PER_EDGE_SPOT = 8;
	/**
	 * 大核心的棱需要很久才能到达，若按小核心的比率，其位置相距太远难以找到。该比率随核心宽度除以此值的平方根
	 * 增长，最多增长到这么多倍。
	 */
	private static final int EDGE_RATE_BASE_WIDTH = 129;
	private static final double EDGE_RATE_MAX_SCALE = 3.0;
	/**
	 * 一个位置沿棱寻找开阔空间的距离。它可以移动到其面上的下一个区块（在地物的可达范围内），但不能更远，
	 * 这样它在方块周围读取的空间也在可达范围内。
	 */
	private static final int SPOT_REACH = 15;
	/** 一个位置寻找开阔空间的顺序。距离相等时，第一个胜出。 */
	private static final Direction[] ALONG = {Direction.EAST, Direction.WEST, Direction.UP, Direction.DOWN, Direction.SOUTH, Direction.NORTH};
	private static final double PREGROWN_CHANCE = 1.0 / 3.0;
	private static final int NO_SPOT = 0;
	private static final int SPOT = 1;
	/**
	 * 小核心一半的角位置（向上取整）以及大核心的每个角一开始就带有一个沉重核心，这样不穿 Heavy Boots 挖到几个角的
	 * 玩家能找到一个。其余的交给概率，就像晶洞中的母岩方块一样。
	 */
	private static final int SURE_SPOT = 2;
	/** 原版的基岩地面延伸到核心之上这么多个方块，见 AboveBottomAnchorMixin。 */
	private static final int LOOSE_BEDROCK = 5;

	@Override
	public MapCodec<CoreCavern> codec() {
		return CODEC;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
		SeamLayout layout = SeamLayout.of(level.getLevel());
		if (layout == null || !layout.inRegion(origin.getX(), origin.getZ())) {
			return false;
		}
		int x0 = origin.getX() & ~15;
		int z0 = origin.getZ() & ~15;
		int face = layout.faceIndexAt(x0);
		int baseA = layout.nether ? layout.radius : layout.innerBedrockRadius + BEDROCK_TOP;
		int y0 = layout.centerY + baseA - 1;
		long seed = level.getSeed();
		// 外壳之上松散的基岩会变为深板岩（在下界中为下界岩），这样挖向萌发基岩的路
		// 不会是迷宫。它位于外壳之外，从洞穴中永远看不到。
		int top = y0 + 1 + LOOSE_BEDROCK;
		BlockState loose = layout.nether ? Blocks.NETHERRACK.defaultBlockState() : Blocks.DEEPSLATE.defaultBlockState();

		BlockState bedrock = Blocks.BEDROCK.defaultBlockState();
		BlockState air = Blocks.AIR.defaultBlockState();
		BlockState budding = CoreBlocks.BUDDING_BEDROCK.defaultBlockState();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		boolean placed = false;
		List<int[]> spots = new ArrayList<>();
		int[] cube = new int[3];

		for (int dx = 0; dx < 16; dx++) {
			for (int dz = 0; dz < 16; dz++) {
				int sx = x0 + dx;
				int sz = z0 + dz;
				int from = columnFrom(layout, level, face, sx, sz);
				for (int sy = from; sy <= top; sy++) {
					layout.toCube(face, sx, sy, sz, cube);
					if (layout.ownerFace(cube[0], cube[1], cube[2]) != face) {
						continue;
					}
					int cy = cube[1] - layout.centerY;
					int a = shell(cube[0], cy, cube[2]);
					pos.set(sx, sy, sz);
					if (a > baseA) {
						if (a <= baseA + LOOSE_BEDROCK && level.getBlockState(pos).is(Blocks.BEDROCK)) {
							level.setBlock(pos, loose, 2);
							placed = true;
						}
						continue;
					}
					BlockState state = a <= baseA - SHELL ? air : bedrock;
					int kind = a == baseA ? spotKind(seed, baseA, cube[0], cy, cube[2]) : NO_SPOT;
					if (kind != NO_SPOT) {
						spots.add(new int[] {cube[0], cy, cube[2], kind});
					}
					if (layout.nether) {
						continue;
					}
					BlockState current = level.getBlockState(pos);
					// 与本区块相邻的区块中的某个位置可能已经移动到这里。
					if (current != state && !current.is(CoreBlocks.BUDDING_BEDROCK)) {
						level.setBlock(pos, state, 2);
						placed = true;
					}
				}
			}
		}

		// 先写入外壳，这样位置寻找开阔空间时，其旁边的开阔空间已是最终状态。
		List<int[]> buddingPositions = new ArrayList<>();
		int[] at = new int[3];
		for (int[] spot : spots) {
			int[] chosen = null;
			for (int d = 0; d <= SPOT_REACH && chosen == null; d++) {
				for (int k = 0; k < (d == 0 ? 1 : 6) && chosen == null; k++) {
					Direction step = ALONG[k];
					int cx = spot[0] + step.getStepX() * d;
					int cy = spot[1] + step.getStepY() * d;
					int cz = spot[2] + step.getStepZ() * d;
					if (!onEdge(baseA, cx, cy, cz) || layout.ownerFace(cx, cy + layout.centerY, cz) != face) {
						continue;
					}
					layout.toStorage(face, cx, cy + layout.centerY, cz, at);
					if (at[0] > x0 - 16 && at[0] < x0 + 31 && at[2] > z0 - 16 && at[2] < z0 + 31 && touchesOpen(layout, level, pos, face, baseA, at[0], at[1], at[2])) {
						chosen = new int[] {at[0], at[1], at[2], spot[3]};
					}
				}
			}
			if (chosen == null) {
				layout.toStorage(face, spot[0], spot[1] + layout.centerY, spot[2], at);
				chosen = new int[] {at[0], at[1], at[2], spot[3]};
			}
			level.setBlock(pos.set(chosen[0], chosen[1], chosen[2]), budding, 2);
			buddingPositions.add(chosen);
			placed = true;
		}

		// 与晶洞一样，萌发方块一开始就已长出一些核心，确定位置至少长出一个。只写入本
		// 面和外壳之外的空间，这样与本区块相邻的区块的外壳在稍后被修饰时，
		// 不会把核心收回。
		for (int[] b : buddingPositions) {
			if (!pregrow(layout, level, pos, face, baseA, seed, b, false) && b[3] == SURE_SPOT) {
				pregrow(layout, level, pos, face, baseA, seed, b, true);
			}
		}
		return placed;
	}

	/** 在萌发方块旁边长出沉重核心，除非确定生长，否则每个的概率为 {@link #PREGROWN_CHANCE}。若有长出则返回 true。 */
	private static boolean pregrow(SeamLayout layout, WorldGenLevel level, BlockPos.MutableBlockPos pos, int face, int baseA, long seed, int[] b, boolean sure) {
		int[] cube = new int[3];
		boolean grew = false;
		for (Direction step : Direction.values()) {
			pos.set(b[0], b[1], b[2]).move(step);
			layout.toCube(face, pos.getX(), pos.getY(), pos.getZ(), cube);
			if (shell(cube[0], cube[1] - layout.centerY, cube[2]) <= baseA || layout.ownerFace(cube[0], cube[1], cube[2]) != face
				|| !sure && unit(seed + 37L, cube[0], cube[1], cube[2]) >= PREGROWN_CHANCE) {
				continue;
			}
			BlockState there = level.getBlockState(pos);
			if (BuddingBedrockBlock.canGrowInto(there)) {
				level.setBlock(pos, BuddingBedrockBlock.grown(there), 2);
				grew = true;
			}
		}
		return grew;
	}

	/**
	 * 外壳上的方块属于哪种萌发基岩位置（如果有的话），使用围绕中心的立方体坐标。这些位置只根据种子计算，因此每个
	 * 区块和面对它们的结果一致。棱上的位置依次分布到各条棱上，并分布在每条棱的均匀分段中，避免聚集在一起。
	 */
	private static int spotKind(long seed, int baseA, int x, int y, int z) {
		int sides = (Math.abs(x) == baseA ? 1 : 0) + (Math.abs(y) == baseA ? 1 : 0) + (Math.abs(z) == baseA ? 1 : 0);
		if (sides == 3 && baseA > LAVA_SEA_EDGE_MARGIN) {
			return SURE_SPOT;
		}
		if (sides == 3) {
			int corners = BUDDING_CORNERS + (unit(seed + 43L, 0, 0, 0) < 0.5 ? 1 : 0);
			// 角按索引进行哈希：unit 会给 (x, y, z) 和 (x, -y, -z) 相同的值，相对的角
			// 会在排名上打平，导致得到 4 个角。
			int rank = rank(seed + 41L, (x > 0 ? 1 : 0) | (y > 0 ? 2 : 0) | (z > 0 ? 4 : 0), 8);
			return rank < (corners + 1) / 2 ? SURE_SPOT : rank < corners ? SPOT : NO_SPOT;
		}
		if (sides != 2) {
			return NO_SPOT;
		}
		int axis = Math.abs(x) != baseA ? 0 : Math.abs(y) != baseA ? 1 : 2;
		int first = axis == 0 ? y : x;
		int second = axis == 2 ? y : z;
		int edge = axis * 4 + (first > 0 ? 1 : 0) + (second > 0 ? 2 : 0);
		long width = 2L * baseA + 1;
		double rate = Math.clamp(Math.sqrt((double) width / EDGE_RATE_BASE_WIDTH), 1.0, EDGE_RATE_MAX_SCALE);
		long total = (long) (rate * (1 + (width + (long) (unit(seed + 45L, 0, 0, 0) * WIDTH_PER_EDGE_SPOT)) / WIDTH_PER_EDGE_SPOT));
		long count = total / 12 + (rank(seed + 47L, edge, 12) < total % 12 ? 1 : 0);
		long length = 2L * baseA - 1;
		long i = (axis == 0 ? x : axis == 1 ? y : z) + baseA - 1;
		if (count == 0 || length <= 0) {
			return NO_SPOT;
		}
		// 分段 s 从 s * length / count（向下取整）开始，到下一段的起点为止；这是起点在 i 或之前的最后一段。
		long stretch = ((i + 1) * count - 1) / length;
		long start = stretch * length / count;
		long end = (stretch + 1) * length / count;
		return i == start + (long) (unit(seed + 53L, edge, (int) stretch, 0) * (end - start)) ? SPOT : NO_SPOT;
	}

	/** 围绕中心的立方体坐标是否位于外壳的棱或角上。 */
	private static boolean onEdge(int baseA, int x, int y, int z) {
		return shell(x, y, z) == baseA && (Math.abs(x) == baseA ? 1 : 0) + (Math.abs(y) == baseA ? 1 : 0) + (Math.abs(z) == baseA ? 1 : 0) >= 2;
	}

	/** 围绕中心的立方体坐标沿其最大分量所在轴到中心的距离。 */
	private static int shell(int x, int y, int z) {
		return Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z)));
	}

	/** 第 {@code index} 项在按哈希排序的 {@code count} 项中的位置。 */
	private static int rank(long seed, int index, int count) {
		double own = unit(seed, index, 0, 0);
		int rank = 0;
		for (int i = 0; i < count; i++) {
			if (unit(seed, i, 0, 0) < own) {
				rank++;
			}
		}
		return rank;
	}

	/** 跳过楔形之外的相邻方块：读取它会被视为被拒绝的方块，并撤销整个地物。 */
	private static boolean touchesOpen(SeamLayout layout, WorldGenLevel level, BlockPos.MutableBlockPos pos, int face, int baseA, int sx, int sy, int sz) {
		int[] cube = new int[3];
		for (Direction step : Direction.values()) {
			pos.set(sx, sy, sz).move(step);
			if (!layout.insideWedge(pos.getX(), pos.getY(), pos.getZ())) {
				continue;
			}
			// 尚未修饰的区块的外壳可能仍是开阔的，但它会变成基岩。
			layout.toCube(face, pos.getX(), pos.getY(), pos.getZ(), cube);
			if (shell(cube[0], cube[1] - layout.centerY, cube[2]) > baseA && BuddingAmethystBlock.canClusterGrowAtState(level.getBlockState(pos))) {
				return true;
			}
		}
		return false;
	}

	/** 一列中属于该面楔形的最低存储 Y；若没有，则位于工作区域之上。 */
	private static int columnFrom(SeamLayout layout, WorldGenLevel level, int face, int sx, int sz) {
		int lx = sx - layout.offsetX(face);
		return Math.max(level.getMinY(), layout.centerY + Math.max(Math.abs(lx), Math.abs(sz)));
	}

	private static double unit(long seed, int x, int y, int z) {
		long h = seed ^ (x * 341873128712L) ^ (y * 132897987541L) ^ (z * 42317861L);
		h = (h ^ (h >>> 33)) * 0xff51afd7ed558ccdL;
		h = (h ^ (h >>> 33)) * 0xc4ceb9fe1a85ec53L;
		h ^= h >>> 33;
		return (h >>> 11) * 0x1.0p-53;
	}
}
