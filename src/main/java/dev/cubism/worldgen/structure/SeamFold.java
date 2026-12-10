package dev.cubism.worldgen.structure;

import dev.cubism.cube.SeamLayout;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * 面的平坦平面，沿其一条棱折叠到相邻面上。结构在其面的平坦平面上布局，因此越过棱的部分在自己的区域中没有地面。折叠将这部分
 * 沿相邻面弯折下去：越过棱 {@code d} 格的方块会移到相邻面上越过棱 {@code d} 格的方块（棱行是共享的），并保持其在地表上方的
 * 高度。由于向上方向保持向上，折叠是在水平面内保持 Y 不变的移动，方块状态只需绕竖直轴旋转。
 *
 * <p>折叠覆盖棱外的条带，宽度与面相同。越过两条棱的角落空间在此平面中没有相邻面，不会被折叠。
 */
public final class SeamFold {
	/** 面在其局部轴中的各条棱：+X、-X、+Z、-Z。 */
	public static final int EDGES = 4;

	private final SeamLayout layout;
	private final Fold[][] folds = new Fold[SeamLayout.FACES.length][EDGES];

	public SeamFold(SeamLayout layout) {
		this.layout = layout;
		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			for (int edge = 0; edge < EDGES; edge++) {
				this.folds[face][edge] = this.build(face, edge);
			}
		}
	}

	public Fold get(int face, int edge) {
		return this.folds[face][edge];
	}

	/**
	 * {@code from} 的平坦平面沿一条棱的折叠。{@code from} 区域中的存储坐标 {@code (x, z)} 会移到 {@code to} 区域中的
	 * {@code (a x + b z + tx, c x + d z + tz)}。
	 */
	public static final class Fold {
		public final int from;
		public final int edge;
		public final int to;
		private final int a;
		private final int b;
		private final int c;
		private final int d;
		private final int tx;
		private final int tz;
		private final int upX;
		private final int upZ;
		private final BoundingBox strip;

		private Fold(int from, int edge, int to, int[] map, int upX, int upZ, BoundingBox strip) {
			this.from = from;
			this.edge = edge;
			this.to = to;
			this.a = map[0];
			this.b = map[1];
			this.c = map[2];
			this.d = map[3];
			this.tx = map[4];
			this.tz = map[5];
			this.upX = upX;
			this.upZ = upZ;
			this.strip = strip;
		}

		/**
		 * 绕地表下方 {@code depth} 格处的铰链、而不是绕棱行转动的折叠。在棱下方，面的楔形止于对角线，对角线在每一侧都距棱行
		 * {@code depth} 行，因此绕棱行转动会留下两倍宽度的死带。铰链位于对角线上：越过它的部分以相同深度沿相邻面向下，
		 * 并保持其高度。
		 */
		public Fold atDepth(int depth) {
			if (depth == 0) {
				return this;
			}
			return new Fold(this.from, this.edge, this.to, new int[] {this.a, this.b, this.c, this.d, this.tx - 2 * depth * this.upX, this.tz - 2 * depth * this.upZ}, this.upX, this.upZ, this.strip);
		}

		public int x(int x, int z) {
			return this.a * x + this.b * z + this.tx;
		}

		public int z(int x, int z) {
			return this.c * x + this.d * z + this.tz;
		}

		public BlockPos apply(BlockPos pos) {
			return new BlockPos(this.x(pos.getX(), pos.getZ()), pos.getY(), this.z(pos.getX(), pos.getZ()));
		}

		/** 折叠放到目标面某个存储坐标上的、第一个面平坦平面中的单元格。 */
		public BlockPos inverse(BlockPos pos) {
			int x = pos.getX() - this.tx;
			int z = pos.getZ() - this.tz;
			return new BlockPos(this.a * x + this.c * z, pos.getY(), this.b * x + this.d * z);
		}

		/** 折叠由一个包围盒得到的包围盒。 */
		public BoundingBox apply(BoundingBox box) {
			int x0 = this.x(box.minX(), box.minZ());
			int x1 = this.x(box.maxX(), box.maxZ());
			int z0 = this.z(box.minX(), box.minZ());
			int z1 = this.z(box.maxX(), box.maxZ());
			return new BoundingBox(Math.min(x0, x1), box.minY(), Math.min(z0, z1), Math.max(x0, x1), box.maxY(), Math.max(z0, z1));
		}

		/** 折叠移动结构时结构绕竖直轴的旋转。 */
		public Rotation rotation() {
			if (this.a == 1) {
				return Rotation.NONE;
			}
			if (this.a == -1) {
				return Rotation.CLOCKWISE_180;
			}
			return this.c == 1 ? Rotation.CLOCKWISE_90 : Rotation.COUNTERCLOCKWISE_90;
		}

		/** 此折叠填充的目标面单元格：从棱行向内的各行，在面的宽度范围内。 */
		public BoundingBox strip(int minY, int maxY) {
			return new BoundingBox(this.strip.minX(), minY, this.strip.minZ(), this.strip.maxX(), maxY, this.strip.maxZ());
		}
	}

	private Fold build(int from, int edge) {
		int[] base = this.raw(from, edge, this.layout.offsetX(from), 0);
		int[] px = this.raw(from, edge, this.layout.offsetX(from) + 1, 0);
		int[] pz = this.raw(from, edge, this.layout.offsetX(from), 1);
		int ox = this.layout.offsetX(from);
		int a = px[0] - base[0];
		int c = px[1] - base[1];
		int b = pz[0] - base[0];
		int d = pz[1] - base[1];
		int tx = base[0] - a * ox;
		int tz = base[1] - c * ox;
		int to = this.target(from, edge);
		int r = this.layout.radius;
		// 目标面中距共享棱行至少一行的单元格，以目标面的轴表示。
		int[] m = this.layout.rotation(to);
		int[] f = this.layout.rotation(from);
		int[] up = {f[1], f[4], f[7]};
		int off = this.layout.offsetX(to);
		// 在下界，结构绕其高度处的对角线折叠，该对角线位于地面边缘之外。
		int reach = this.layout.nether ? this.layout.openHeight : 0;
		int[] xr = this.range(up, m[0], m[3], m[6], r, reach);
		int[] zr = this.range(up, m[2], m[5], m[8], r, reach);
		BoundingBox strip = new BoundingBox(off + xr[0], 0, zr[0], off + xr[1], 0, zr[1]);
		int[] gx = {m[0], m[3], m[6]};
		int[] gz = {m[2], m[5], m[8]};
		return new Fold(from, edge, to, new int[] {a, b, c, d, tx, tz}, dot(up, gx), dot(up, gz), strip);
	}

	/**
	 * 目标面的一个局部轴在条带上的范围：从棱行起一行到远端的棱，以及沿棱方向的面宽。在下界，面沿棱方向也随高度变宽，
	 * 因此越过地面侧边的要塞仍会折叠。
	 */
	private int[] range(int[] up, int ax, int ay, int az, int r, int reach) {
		int alongUp = up[0] * ax + up[1] * ay + up[2] * az;
		if (alongUp == 0) {
			return new int[] {-r - reach, r + reach};
		}
		return alongUp > 0 ? new int[] {-r, r - 1 + reach} : new int[] {-(r - 1) - reach, r};
	}

	private int[] edgeDirection(int[] f, int edge) {
		return switch (edge) {
			case 0 -> new int[] {f[0], f[3], f[6]};
			case 1 -> new int[] {-f[0], -f[3], -f[6]};
			case 2 -> new int[] {f[2], f[5], f[8]};
			default -> new int[] {-f[2], -f[5], -f[8]};
		};
	}

	private int target(int from, int edge) {
		int[] direction = this.edgeDirection(this.layout.rotation(from), edge);
		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			int[] m = this.layout.rotation(face);
			if (m[1] == direction[0] && m[4] == direction[1] && m[7] == direction[2]) {
				return face;
			}
		}
		throw new IllegalStateException("No face over edge " + edge + " of face " + from);
	}

	/** 由立方体向量计算的、面的存储坐标 (x, z) 在目标面区域中的位置。 */
	private int[] raw(int from, int edge, int x, int z) {
		int r = this.layout.radius;
		int[] f = this.layout.rotation(from);
		int to = this.target(from, edge);
		int[] g = this.layout.rotation(to);
		int lx = x - this.layout.offsetX(from);
		int[] up = {f[1], f[4], f[7]};
		int[] cf;
		int along;
		int lateral;
		if (edge < 2) {
			along = edge == 0 ? lx : -lx;
			cf = new int[] {f[2], f[5], f[8]};
			lateral = z;
		} else {
			along = edge == 2 ? z : -z;
			cf = new int[] {f[0], f[3], f[6]};
			lateral = lx;
		}
		int n = 2 * r - along;
		int[] gx = {g[0], g[3], g[6]};
		int[] gz = {g[2], g[5], g[8]};
		int nx = n * dot(up, gx) + lateral * dot(cf, gx);
		int nz = n * dot(up, gz) + lateral * dot(cf, gz);
		return new int[] {this.layout.offsetX(to) + nx, nz};
	}

	private static int dot(int[] p, int[] q) {
		return p[0] * q[0] + p[1] * q[1] + p[2] * q[2];
	}
}
