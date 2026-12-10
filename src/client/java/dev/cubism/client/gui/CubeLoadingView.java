package dev.cubism.client.gui;

import dev.cubism.client.mixin.gui.LevelLoadingScreenAccessor;
import dev.cubism.debug.LoadTrace;
import dev.cubism.worldgen.CubePregen;
import dev.cubism.worldgen.CubeSettings;
import dev.cubism.cube.SeamLayout;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.joml.Matrix3x2f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Arrays;

/**
 * 以原版加载地图的配色绘制立方体的预生成过程。整个立方体显示为从一个角看过去的立方体。正在生成的面位于右侧，
 * 完成后立方体会转动，把下一个面转到那里。最后立方体转回出生面朝上的姿态。仅有出生面时，显示为一个正方形，
 * 四周环绕着相邻各面的条带。
 *
 * <p>坐标以格为单位，x 向右，y 沿屏幕向下，z 朝向观察者。在立方体中，出生面是 z = h 的正方形，立方体位于其后方，
 * 中心在原点。
 */
public final class CubeLoadingView {
	/**
	 * 视图高度的一半，以 GUI 像素计，仅在屏幕过小时才更小。无论立方体尺寸和预生成设置如何，视图都是这个大小，
	 * 因此每种情况下一个区块列的大小都不同。
	 */
	private static final float HALF_HEIGHT = 80.0F;
	/** 立方体把下一个面转到右侧所需的时间。 */
	private static final long TURN_MS = 350L;
	/** 立方体在最后一次转动后在屏幕上停留这么久，然后游戏才开始。 */
	private static final long HOLD_MS = 500L;
	/** 当一个面完成到这个比例时，立方体就转到下一个面，以免少数缓慢的格子拖住转动。 */
	private static final float TURN_SHARE = 0.95F;
	/** 展开图中的各面：出生面，然后是其右、左、上、下各面，最后是位于下方面之下的对面。 */
	private static final int FACES = 6;
	/** 展开图中每个面的低角，以 h 为单位。 */
	private static final int[][] NET_CORNER = {{-1, -1}, {1, -1}, {-3, -1}, {-1, -3}, {-1, 1}, {-1, 3}};
	/** 从一个角看过去，出生面朝上。 */
	private static final Quaternionf CUBE_VIEW = new Quaternionf().rotateX((float) Math.acos(1.0 / Math.sqrt(3.0))).rotateZ(Mth.HALF_PI / 2.0F);

	/** 角视图中右下方那个面在屏幕上的外法线。 */
	private static final Vector3f RIGHT_SLOT = new Vector3f((float) Math.sqrt(0.5), (float) Math.sqrt(1.0 / 6.0), (float) Math.sqrt(1.0 / 3.0));

	private static CubePregen.Progress cachedFor;
	private static int[][] cells;
	/** 立方体视图中各面按生成顺序排列：出生面、按区域排列的相邻面、对面。 */
	private static int[] faceOrder;
	/** 位于右侧的面，作为 {@link #faceOrder} 的索引；最后转回时为 {@link #FACES}；第一个面之前为 -1。 */
	private static int turnedTo;
	private static Quaternionf turnFrom;
	private static Quaternionf turnTo;
	private static long turnStart;
	/** 最后转回开始的时间，开始前为 0。 */
	private static long finishStart;
	/** 最后转回的进度，从 0 到 1，供加载追踪使用。 */
	public static float lastFold;

	private CubeLoadingView() {
	}

	/** 以该点为中心绘制视图，上下各至多 {@code maxHalfHeight} 像素。返回半高。 */
	public static int draw(GuiGraphicsExtractor graphics, CubePregen.Progress progress, int xCenter, int yCenter, int maxHalfHeight) {
		int d = progress.layout.radius / 8;
		float h = d / 2.0F;
		if (cachedFor != progress) {
			cells = mapCells(progress, d);
			faceOrder = faceOrder(cells, d);
			cachedFor = progress;
			turnedTo = -1;
			finishStart = 0L;
		}
		boolean wholeCube = progress.settings.pregen() == CubeSettings.Pregen.WHOLE_CUBE;
		// 转动中的立方体最远可达其半对角线。
		float halfHeight = wholeCube ? (float) Math.sqrt(3.0) * h : h + CubePregen.SPAWN_FACE_MARGIN;
		float scale = Math.min(HALF_HEIGHT, Math.max(1, maxHalfHeight)) / halfHeight;
		Matrix4f base = new Matrix4f().translate(xCenter, yCenter, 0.0F).scale(scale);
		if (wholeCube) {
			base.rotate(turn(progress));
		}
		Object2IntMap<ChunkStatus> colors = LevelLoadingScreenAccessor.cubism$colors();
		for (int f = 0; f < (wholeCube ? FACES : FACES - 1); f++) {
			Matrix4f m = base.mul(wholeCube ? placed(f, h) : new Matrix4f().translate(NET_CORNER[f][0] * h, NET_CORNER[f][1] * h, h), new Matrix4f());
			// GUI 会剔除背向的四边形，而立方体的背面反正也是被遮挡的。
			if (m.m00() * m.m11() - m.m10() * m.m01() <= 0.0F) {
				continue;
			}
			graphics.pose().pushMatrix();
			graphics.pose().mul(new Matrix3x2f(m.m00(), m.m01(), m.m10(), m.m11(), m.m30(), m.m31()));
			int[] table = cells[f];
			for (int s = 0; s < d; s++) {
				for (int t = 0; t < d; t++) {
					int at = (s * d + t) * 3;
					if (table[at] >= 0) {
						graphics.fill(s, t, s + 1, t + 1, ARGB.opaque(colors.getInt(progress.get(table[at], table[at + 1], table[at + 2]))));
					}
				}
			}
			graphics.pose().popMatrix();
		}
		return Math.round(halfHeight * scale);
	}

	/**
	 * 本帧立方体的转动。正在生成的面位于右侧。完成后，立方体把下一个面转到那里：可见的面在屏幕上顺时针转，
	 * 背面的面则走较短的方向。全部完成后，转回出生面朝上的角视图。
	 */
	private static Quaternionf turn(CubePregen.Progress progress) {
		int target = progress.pregenFinished ? FACES : currentFace(progress);
		if (target != turnedTo) {
			long now = Util.getMillis();
			if (turnedTo >= 0 && turnedTo < FACES) {
				logLeftovers(progress, faceOrder[turnedTo], "leaves it");
			}
			if (target == FACES) {
				for (int f = 0; f < FACES; f++) {
					logLeftovers(progress, faceOrder[f], "finished");
				}
			}
			Quaternionf current = turnedTo < 0 ? new Quaternionf(CUBE_VIEW) : turnAt(now);
			Quaternionf next;
			if (target == FACES) {
				next = new Quaternionf(CUBE_VIEW);
				finishStart = now;
				LoadTrace.event("client: visualizer turns back");
			} else {
				Vector3f normal = current.transform(placed(faceOrder[target], 1.0F).transformDirection(new Vector3f(0.0F, 0.0F, 1.0F)));
				Quaternionf step;
				if (normal.z > 0.1F) {
					// 绕视线的转动。由于 y 沿屏幕向下，顺时针是绕 z 的正角度。
					float angle = (float) (Math.atan2(RIGHT_SLOT.y, RIGHT_SLOT.x) - Math.atan2(normal.y, normal.x));
					step = new Quaternionf().rotateZ(Mth.positiveModulo(angle, Mth.TWO_PI));
				} else {
					step = new Quaternionf().rotationTo(normal, RIGHT_SLOT);
				}
				next = step.mul(current);
			}
			// 第一个面立即就位。
			turnFrom = turnedTo < 0 ? next : current;
			turnTo = next;
			turnStart = now;
			turnedTo = target;
		}
		return turnAt(Util.getMillis());
	}

	private static Quaternionf turnAt(long millis) {
		float t = Mth.clamp((millis - turnStart) / (float) TURN_MS, 0.0F, 1.0F);
		lastFold = finishStart == 0L ? 0.0F : t;
		// 开始时快，然后缓入到位。
		float eased = 1.0F - (1.0F - t) * (1.0F - t) * (1.0F - t);
		return new Quaternionf(turnFrom).slerp(turnTo, eased);
	}

	/** {@link #faceOrder} 中第一个完成度低于 {@link #TURN_SHARE} 的面，或最后一个面。 */
	private static int currentFace(CubePregen.Progress progress) {
		for (int i = 0; i < FACES; i++) {
			int[] table = cells[faceOrder[i]];
			int drawn = 0;
			int full = 0;
			for (int at = 0; at < table.length; at += 3) {
				if (table[at] >= 0) {
					drawn++;
					if (progress.get(table[at], table[at + 1], table[at + 2]) == ChunkStatus.FULL) {
						full++;
					}
				}
			}
			if (full < drawn * TURN_SHARE) {
				return i;
			}
		}
		return FACES - 1;
	}

	/** 记录某个面中尚未完成的格子，使一直保持灰色或红色的格子能显示出其面、列和状态。 */
	private static void logLeftovers(CubePregen.Progress progress, int face, String when) {
		int[] table = cells[face];
		int left = 0;
		StringBuilder first = new StringBuilder();
		for (int at = 0; at < table.length; at += 3) {
			if (table[at] < 0) {
				continue;
			}
			ChunkStatus status = progress.get(table[at], table[at + 1], table[at + 2]);
			if (status != ChunkStatus.FULL) {
				if (left++ < 8) {
					first.append(" (face ").append(table[at]).append(" col ").append(table[at + 1]).append(',').append(table[at + 2])
						.append(' ').append(status == null ? "none" : status.getName().replace("minecraft:", "")).append(')');
				}
			}
		}
		if (left > 0) {
			LoadTrace.event("client: visualizer " + when + ", view face " + face + " has " + left + " cells not full:" + first);
		}
	}

	/** {@link CubePregen} 先生成出生面，再按区域顺序生成相邻面，最后生成对面。 */
	private static int[] faceOrder(int[][] tables, int d) {
		int middle = (d / 2 * d + d / 2) * 3;
		Integer[] neighbors = {1, 2, 3, 4};
		Arrays.sort(neighbors, (a, b) -> Integer.compare(tables[a][middle], tables[b][middle]));
		return new int[] {0, neighbors[0], neighbors[1], neighbors[2], neighbors[3], 5};
	}

	/** 展开图的第 {@code f} 个面，折叠到它在立方体上的位置。 */
	private static Matrix4f placed(int f, float h) {
		return fold(f, Mth.HALF_PI, h).translate(NET_CORNER[f][0] * h, NET_CORNER[f][1] * h, h);
	}

	/** 在立方体最后转回或停留期间为真，使加载界面为此保持打开。 */
	public static boolean isFolding(CubePregen.Progress progress) {
		return progress == cachedFor && finishStart != 0L && Util.getMillis() - finishStart < TURN_MS + HOLD_MS;
	}

	/**
	 * 已绘制格子中已完成的比例。出生面的预生成也涵盖视图中没有对应格子的列，因此它的列计数会领先于画面，
	 * 而进度条跟随画面。
	 */
	public static float fullShare(CubePregen.Progress progress) {
		if (cachedFor != progress) {
			return 0.0F;
		}
		int drawn = 0;
		int full = 0;
		for (int f = 0; f < FACES - 1; f++) {
			int[] table = cells[f];
			for (int at = 0; at < table.length; at += 3) {
				if (table[at] >= 0) {
					drawn++;
					if (progress.get(table[at], table[at + 1], table[at + 2]) == ChunkStatus.FULL) {
						full++;
					}
				}
			}
		}
		return drawn == 0 ? 0.0F : (float) full / drawn;
	}

	/** 各状态下绘制的格子数，格式与 {@link LoadTrace#histogram} 接收的一致。 */
	public static int[] shownCounts(CubePregen.Progress progress) {
		int[] counts = new int[ChunkStatus.getStatusList().size() + 1];
		if (cachedFor != progress) {
			return counts;
		}
		int faces = progress.settings.pregen() == CubeSettings.Pregen.WHOLE_CUBE ? FACES : FACES - 1;
		for (int f = 0; f < faces; f++) {
			int[] table = cells[f];
			for (int at = 0; at < table.length; at += 3) {
				if (table[at] >= 0) {
					ChunkStatus status = progress.get(table[at], table[at + 1], table[at + 2]);
					counts[status == null ? 0 : status.getIndex() + 1]++;
				}
			}
		}
		return counts;
	}

	/** 将展开图的第 {@code f} 个面绕其棱转动 {@code angle}。转到直角时，该面就位于它在立方体上的位置。 */
	private static Matrix4f fold(int f, float angle, float h) {
		return switch (f) {
			case 1 -> new Matrix4f().translate(h, 0.0F, h).rotateY(angle).translate(-h, 0.0F, -h);
			case 2 -> new Matrix4f().translate(-h, 0.0F, h).rotateY(-angle).translate(h, 0.0F, -h);
			case 3 -> new Matrix4f().translate(0.0F, -h, h).rotateX(angle).translate(0.0F, h, -h);
			case 4 -> new Matrix4f().translate(0.0F, h, h).rotateX(-angle).translate(0.0F, -h, -h);
			case 5 -> fold(4, angle, h).translate(0.0F, 3.0F * h, h).rotateX(-angle).translate(0.0F, -3.0F * h, -h);
			default -> new Matrix4f();
		};
	}

	/**
	 * 对每个面和每个格子，给出格子下方那一列的面区域和列偏移；视图略去的格子，其面为 -1。立方体的轴为 x = a、
	 * y = -b、z = n（出生面），其中 b = a x n。
	 */
	private static int[][] mapCells(CubePregen.Progress progress, int d) {
		SeamLayout layout = progress.layout;
		Vec3i n = progress.settings.spawnFace().getUnitVec3i();
		Vec3i[] axes = CubePregen.viewAxes(progress.settings.spawnFace());
		Vec3i a = axes[0];
		Vec3i b = axes[1];
		float h = d / 2.0F;
		boolean wholeCube = progress.settings.pregen() == CubeSettings.Pregen.WHOLE_CUBE;
		int[][] tables = new int[FACES][d * d * 3];
		int[] out = new int[3];
		for (int f = 0; f < FACES; f++) {
			Matrix4f folded = fold(f, Mth.HALF_PI, h).translate(NET_CORNER[f][0] * h, NET_CORNER[f][1] * h, h);
			Vector3f normal = folded.transformDirection(new Vector3f(0.0F, 0.0F, 1.0F));
			for (int s = 0; s < d; s++) {
				for (int t = 0; t < d; t++) {
					int at = (s * d + t) * 3;
					Vector3f p = folded.transformPosition(new Vector3f(s + 0.5F, t + 0.5F, 0.0F));
					if (!wholeCube && p.z < h - CubePregen.SPAWN_FACE_MARGIN) {
						tables[f][at] = -1;
						continue;
					}
					column(layout, cube(p.mul(16.0F), a, b, n), cube(normal, a, b, n), out);
					System.arraycopy(out, 0, tables[f], at, 3);
				}
			}
		}
		return tables;
	}

	/** 视图中的一点，以立方体坐标表示，取整到整方块。 */
	private static Vec3i cube(Vector3f p, Vec3i a, Vec3i b, Vec3i n) {
		int x = Math.round(p.x);
		int y = Math.round(p.y);
		int z = Math.round(p.z);
		return a.multiply(x).offset(b.multiply(-y)).offset(n.multiply(z));
	}

	/** 立方体表面上一点的面区域和列偏移，格式与 {@link CubePregen.Progress#get} 接收的一致。 */
	private static void column(SeamLayout layout, Vec3i cube, Vec3i normal, int[] out) {
		int face = Arrays.asList(SeamLayout.FACES).indexOf(Direction.getNearest(normal.getX(), normal.getY(), normal.getZ(), null));
		int[] storage = new int[3];
		layout.toStorage(face, cube.getX(), cube.getY() + layout.centerY, cube.getZ(), storage);
		out[0] = face;
		out[1] = Math.floorDiv(storage[0], 16) - Math.floorDiv(layout.offsetX(face) - layout.spacing / 2, 16);
		out[2] = Math.floorDiv(storage[2], 16) - Math.floorDiv(-layout.spacing / 2, 16);
	}
}
