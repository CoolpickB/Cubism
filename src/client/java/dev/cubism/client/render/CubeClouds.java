package dev.cubism.client.render;

import dev.cubism.client.mixin.sky.CloudRendererAccessor;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/**
 * 原版云层，每个面一层，在立方体的棱上折叠。每一层止于其所在面的楔形。相机所在面及其四个相邻面
 * 会被绘制，各自像接缝区块那样转入相机所在面的坐标系。
 *
 * <p>与原版一样，一种格子图案在天空中平移，形状始终不变。它像一条环绕立方体 X 轴的带子：用 X 恒定的平面
 * 切开云壳，在 UP、SOUTH、DOWN 和 NORTH 面上，截面是一个正方形环，云沿着它滑动。该图案就是展开后的带子：
 * 其行沿 X 方向，其列沿环方向并循环。带子在其四条棱上对齐。EAST 越过与 UP 共享的棱延续 UP 的图案，
 * WEST 延续 DOWN 的图案，因此二者向相反方向移动。每个面只在那一条棱上与带子对齐。
 * 在每个面上，格子网格随图案滑动，就像原版滑动其网格一样。
 *
 * <p>所有状态仅在渲染线程上使用。
 */
public final class CubeClouds {
	public record Placement(int face, Matrix4f rotation, Vector3f cameraInFace) {}

	private static final int CELL = 12;
	/** 一层纹理每边的格子数。位于云高度处的面约 54 个格子宽。 */
	private static final int SIZE = 64;
	/** 原版云每刻移动这么多个方块。 */
	private static final double SPEED = 0.03;
	/** 图案中属于云的部分，与原版云纹理相同。 */
	private static final double COVERAGE = 0.27;
	private static final long PATTERN_SEED = 0x636C6F7564L;
	private static final int WHITE = 0xFFFFFFFF;
	/**
	 * 各面像接缝变换那样，围绕局部方块 (0, 0, 0) 的中心而非其角点相互旋转。
	 * 这里的立方体坐标从该中心开始测量。
	 */
	private static final double CENTER = 0.5;
	/**
	 * 一个超过所有云距离选项的淡出距离。着色器在每个三角形上对其插值，同时还把它读作楔形处裁切的标志。
	 * Float.MAX_VALUE 在相机附近会溢出为无穷大或 NaN，从而在那里关闭了裁切，
	 * 因此当相机位于某层云内部时，该层会在其所在面之外显示。
	 */
	private static final float NO_FADE = 1.0E6F;
	/** 原版把云放在距相机沿 Z 方向这么远的位置。 */
	private static final double VANILLA_Z_OFFSET = 3.96;

	private static final CloudRenderer[] LAYERS = new CloudRenderer[SeamLayout.FACES.length];
	private static final @Nullable Placement[] PLACEMENTS = new Placement[SeamLayout.FACES.length];
	/** 每层纹理所显示的内容，仅在其变化时才重建纹理。 */
	private static final long[] TEXTURE_KEYS = new long[SeamLayout.FACES.length];
	private static final List<CloudRenderer> SHOWN = new ArrayList<>();

	/** 展开带子上的云格子：行从 {@link #firstRow} 开始沿 X 方向，列沿环方向。 */
	private static boolean @Nullable [][] pattern;
	private static int firstRow;

	static {
		Arrays.fill(TEXTURE_KEYS, Long.MIN_VALUE);
	}

	private CubeClouds() {}

	/** 当立方体绘制自己的各层以取代原版的单一云层时为 true。 */
	public static boolean active() {
		return !SHOWN.isEmpty();
	}

	public static @Nullable Placement placement(Object renderer) {
		for (int face = 0; face < LAYERS.length; face++) {
			if (LAYERS[face] == renderer) {
				return PLACEMENTS[face];
			}
		}
		return null;
	}

	/**
	 * 立方体各云层的淡出距离。每一层都只按云距离选项淡出，因此跨越时不会有云层突然出现或消失。
	 * 在大型立方体上，远处的云层位于该距离之外，因此它们永远不会透过未加载的地面显示出来。
	 */
	public static float fadeEnd() {
		return NO_FADE;
	}

	/** 在 OIT 通道中，只有第一层复制主深度。 */
	public static boolean copiesDepth(Object renderer) {
		return SHOWN.isEmpty() || SHOWN.getFirst() == renderer;
	}

	/**
	 * 为当前帧准备各云层。在立方体之外返回 false，此时绘制原版云层。参数与
	 * {@link CloudRenderer#prepare} 的参数相同。
	 */
	public static boolean prepare(
		@Nullable SeamLayout layout, int color, CloudStatus status, float bottomY, int range, Vec3 cameraPos, long gameTime, float partialTicks
	) {
		SHOWN.clear();
		if (layout == null) {
			return false;
		}
		// 云高度处的环长度必须是整数个格子，这样图案才能首尾相接。
		// 这要求高度相对中心以 1.5 个方块为步长。
		double height = Math.round((bottomY - layout.centerY - CENTER) / 1.5) * 1.5;
		int loopCells = (int) Math.round(8.0 * height / CELL);
		// EAST 和 WEST 将行延续到带子之外，最远可达高度的三倍。
		int rows = 2 * Mth.ceil(3.0 * height / CELL) + 2;
		boolean[][] cells = pattern;
		if (cells == null || cells.length != rows || cells[0].length != loopCells) {
			cells = buildPattern(rows, loopCells);
			pattern = cells;
			firstRow = -rows / 2;
			Arrays.fill(TEXTURE_KEYS, Long.MIN_VALUE);
		}
		int cameraFace = layout.regionOfX(Mth.floor(cameraPos.x));
		long loopTicks = Math.round(8.0 * height / SPEED);
		double drift = (Math.floorMod(gameTime, loopTicks) + partialTicks) * SPEED;
		float layerY = (float) (layout.centerY + CENTER + height);

		for (int face = 0; face < LAYERS.length; face++) {
			int[] toCamera = layout.motion(face, cameraFace);
			PLACEMENTS[face] = null;
			CloudRenderer layer = LAYERS[face];
			if (layer == null) {
				layer = new CloudRenderer();
				LAYERS[face] = layer;
			}
			Vec3 camera = SeamInteraction.move(layout.motion(cameraFace, face), cameraPos);
			double localX = camera.x - layout.offsetX(face);
			double localZ = camera.z;
			int[] m = layout.rotation(face);
			// 每条局部轴都沿一条图案轴延伸。网格会偏移，使其格子边界落在图案的格子边界上，
			// 而图案的格子边界随沿环方向的漂移而滑动。
			double[] origin = patternAt(m, height, 0.0, 0.0);
			double[] alongX = patternAt(m, height, 1.0, 0.0);
			double[] alongZ = patternAt(m, height, 0.0, 1.0);
			double shiftX = gridShift(origin, alongX, drift);
			double shiftZ = gridShift(origin, alongZ, drift);
			int firstX = Mth.floor((-height - CELL - shiftX) / CELL);
			int firstZ = Mth.floor((-height - CELL - shiftZ) / CELL);
			long key = ((long) firstX << 32) ^ (firstZ & 0xFFFFFFFFL);
			CloudRendererAccessor access = (CloudRendererAccessor) layer;
			if (TEXTURE_KEYS[face] != key || access.cubism$texture() == null) {
				TEXTURE_KEYS[face] = key;
				access.cubism$setTexture(buildTexture(m, height, drift, shiftX, shiftZ, firstX, firstZ, cells));
				layer.markForRebuild();
			}

			Matrix4f rotation = new Matrix4f(
				toCamera[0], toCamera[3], toCamera[6], 0,
				toCamera[1], toCamera[4], toCamera[7], 0,
				toCamera[2], toCamera[5], toCamera[8], 0,
				0, 0, 0, 1
			);
			PLACEMENTS[face] = new Placement(face, rotation, new Vector3f((float) (localX - CENTER), (float) (camera.y - layout.centerY - CENTER), (float) (localZ - CENTER)));
			// 原版根据它得到的相机位置来求某点所在的云格子，因此这个位置会按偏移量移动网格。
			// 原版会根据游戏时间加上自己的漂移，因此时间为零；并且它会在 Z 上加一个
			// 偏移。
			Vec3 cellOrigin = new Vec3(localX - shiftX - partialTicks * SPEED, camera.y, localZ - shiftZ - VANILLA_Z_OFFSET);
			layer.prepare(color, status, layerY, range, cellOrigin, 0L, partialTicks);
			SHOWN.add(layer);
		}
		return true;
	}

	/**
	 * 某个面云层上一点的图案位置，由其局部 X 和 Z 求得：先是行坐标，然后是沿环的距离。
	 * 在带子上，行坐标是立方体 X，沿环距离在 UP 的中心处为零，并沿 X 叉乘面法线的方向每经过一个面增加两倍高度。
	 * 端面越过与其带面共享的棱延续该带面的行，沿环距离相同。
	 */
	private static double[] patternAt(int[] m, double height, double localX, double localZ) {
		double x = localX - CENTER;
		double z = localZ - CENTER;
		double cubeX = m[0] * x + m[1] * height + m[2] * z;
		double cubeY = m[3] * x + m[4] * height + m[5] * z;
		double cubeZ = m[6] * x + m[7] * height + m[8] * z;
		if (m[1] == 1) {
			return new double[] {2.0 * height - cubeY, cubeZ};
		}
		if (m[1] == -1) {
			return new double[] {-2.0 * height - cubeY, 4.0 * height - cubeZ};
		}
		double loopCenter = m[4] == 1 ? 0.0 : m[7] == 1 ? 2.0 * height : m[4] == -1 ? 4.0 * height : 6.0 * height;
		return new double[] {cubeX, loopCenter - m[7] * cubeY + m[4] * cubeZ};
	}

	/** 网格沿一条局部轴的偏移，该轴沿图案的行或环方向延伸。 */
	private static double gridShift(double[] origin, double[] step, double drift) {
		double loop = step[1] - origin[1];
		return loop != 0.0 ? loop * (drift - origin[1]) : -(step[0] - origin[0]) * origin[0];
	}

	/**
	 * 面的格子 (a, b) 在局部 X 上跨越 12a + shiftX 起的范围，在局部 Z 上跨越 12b + shiftZ 起的范围。
	 * 偏移使格子边界落在图案边界上，因此网格滑动时，每个网格格子对应的图案格子保持不变。
	 */
	private static CloudRenderer.TextureData buildTexture(
		int[] m, double height, double drift, double shiftX, double shiftZ, int firstX, int firstZ, boolean[][] cells
	) {
		boolean[] cloud = new boolean[SIZE * SIZE];
		for (int b = firstZ; b < firstZ + SIZE; b++) {
			for (int a = firstX; a < firstX + SIZE; a++) {
				double[] center = patternAt(m, height, a * CELL + CELL / 2.0 + shiftX, b * CELL + CELL / 2.0 + shiftZ);
				cloud[index(a, b)] = cell(cells, Mth.floor(center[0] / CELL), Mth.floor((center[1] - drift) / CELL));
			}
		}
		return texture(cloud, firstX, firstZ);
	}

	private static boolean cell(boolean[][] cells, int row, int column) {
		int i = row - firstRow;
		return i >= 0 && i < cells.length && cells[i][Math.floorMod(column, cells[i].length)];
	}

	private static CloudRenderer.TextureData texture(boolean[] cloud, int firstX, int firstZ) {
		long[] packed = new long[SIZE * SIZE];
		for (int z = firstZ; z < firstZ + SIZE; z++) {
			for (int x = firstX; x < firstX + SIZE; x++) {
				if (cloud[index(x, z)]) {
					packed[index(x, z)] = CloudRendererAccessor.cubism$packCell(
						WHITE, !cloud[index(x, z - 1)], !cloud[index(x + 1, z)], !cloud[index(x, z + 1)], !cloud[index(x - 1, z)]
					);
				}
			}
		}
		return new CloudRenderer.TextureData(packed, SIZE, SIZE);
	}

	private static int index(int x, int z) {
		return Math.floorMod(x, SIZE) + Math.floorMod(z, SIZE) * SIZE;
	}

	/**
	 * 由短条组成的团块，沿环方向比横向更长，就像原版纹理中的云一样，
	 * 后者沿其运动方向更长。
	 */
	private static boolean[][] buildPattern(int rows, int columns) {
		RandomSource random = RandomSource.create(PATTERN_SEED);
		boolean[][] cells = new boolean[rows][columns];
		int filled = 0;
		int target = (int) (COVERAGE * rows * columns);
		while (filled < target) {
			int centerRow = random.nextInt(rows);
			int centerColumn = random.nextInt(columns);
			double spreadRow = 0.7 + random.nextDouble() * 1.5;
			double spreadColumn = spreadRow * (1.8 + random.nextDouble() * 0.8);
			int bars = 4 + random.nextInt(13);
			for (int bar = 0; bar < bars; bar++) {
				int row0 = (int) Math.round(centerRow + random.nextGaussian() * spreadRow);
				int column0 = (int) Math.round(centerColumn + random.nextGaussian() * spreadColumn);
				int thickness = 2 + random.nextInt(2);
				int length = 3 + random.nextInt(5);
				for (int row = row0; row < row0 + thickness; row++) {
					if (row < 0 || row >= rows) {
						continue;
					}
					for (int column = column0 - length / 2; column < column0 - length / 2 + length; column++) {
						int wrapped = Math.floorMod(column, columns);
						if (!cells[row][wrapped]) {
							cells[row][wrapped] = true;
							filled++;
						}
					}
				}
			}
		}
		return cells;
	}

	/** 为当前帧的每一层运行一次绘制。 */
	public static void forEachShown(Consumer<CloudRenderer> draw) {
		SHOWN.forEach(draw);
	}

	public static void endFrame() {
		for (CloudRenderer layer : LAYERS) {
			if (layer != null) {
				layer.endFrame();
			}
		}
	}

	public static void close() {
		for (int face = 0; face < LAYERS.length; face++) {
			if (LAYERS[face] != null) {
				LAYERS[face].close();
				LAYERS[face] = null;
			}
		}
		Arrays.fill(TEXTURE_KEYS, Long.MIN_VALUE);
		SHOWN.clear();
	}
}
