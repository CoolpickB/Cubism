package dev.cubism.cube;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * 立方体周围的重力引力。在面上方的空中，它沿带圆角棱的嵌套盒子的内法线方向。在存储顶部之上，它逐渐变圆为球形，
 * 越过外逸层后逐渐消失。
 */
public final class CubeGravity {
	private final SeamLayout layout;

	CubeGravity(SeamLayout layout) {
		this.layout = layout;
	}

	/** 存储顶部的盒子角点与外逸层之间的方块数，使球体包含整个盒子。 */
	private static final double EXOSPHERE_CORNER_GAP = 20.0;
	/** 越过外逸层后引力以 smoothstep 逐渐消失所经过的方块数，使失重缓慢到来。 */
	private static final double EXOSPHERE_FADE = 120.0;
	/** 越过棱的转向的最小半径，使尖锐的棱仍能平滑地转动引力和视角。 */
	public static final int MIN_TURN_RADIUS = 12;

	/** 在每个高度上引力越过棱的转向半径：即棱的圆化半径，但至少为 {@link #MIN_TURN_RADIUS}。 */
	public int turnRadius() {
		return Math.max(MIN_TURN_RADIUS, this.layout.edgeRounding());
	}

	/** 在创造和旁观飞行中，离地面每高一个方块，引力转向变宽的量。 */
	private static final double FLIGHT_RADIUS_RATE = 0.5;

	/**
	 * 创造和旁观飞行时某一层级（位置相对于立方体中心的盒范数）的引力转向半径。它随离地高度增长，与圆角立方体的
	 * 各层级一样，因此在高处引力越过棱时转向缓慢，并与太空的球形引力无阶跃地衔接。行走和鞘翅在所有高度上都保持
	 * {@link #turnRadius}。
	 */
	public double flightRadius(double level) {
		return this.turnRadius() + FLIGHT_RADIUS_RATE * Math.max(0.0, level - this.layout.radius);
	}

	/** 使用引力转向半径 {@link #turnRadius} 的 {@link #airGravity(double, double, double, double)}。 */
	public @Nullable Vec3 airGravity(double x, double y, double z) {
		return this.airGravity(x, y, z, this.turnRadius());
	}

	/**
	 * 在连续存储坐标处空中的重力方向，若为竖直向下则为 null。它是经过该位置的层级的内法线，这些层级是一族带圆角棱
	 * 的嵌套盒子，因此该场处处连续，跨越对角线时也是如此，从棱上跳下会以弧线落到下一个面上。在接缝上，它位于两个面
	 * 的正中间；在角上方，它指向该角。
	 *
	 * <p>每个层级都有相同的圆化半径，即给定的半径，因此越过棱的转向在所有高度上一样宽：在天空中、地表和地下都是如此。
	 * 小于该半径的层级是圆的，因此在立方体中心附近，转向会收窄到中心，在那里引力从各个方向都指向中心。
	 *
	 * <p>圆化曲线是 2.5 次幂范数的曲线，介于圆（2）和立方范数（3）之间。圆从一开始就以全速转向，大约每方块 7 度，
	 * 因此视角会从水平突然转入转向。立方范数以 0 速率开始，但在对角线上又显得太突然（半径为 8 时每方块 9 度）。
	 * 这条曲线以 0 速率开始，在对角线上最快，大约每方块 56 / radius 度（在最小半径 12 时为 4.7）。
	 */
	public @Nullable Vec3 airGravity(double x, double y, double z, double radius) {
		int bx = Mth.floor(x);
		if (!this.layout.inRegion(bx, Mth.floor(z))) {
			return null;
		}
		double cx = x - this.layout.offsetX(this.layout.faceIndexAt(bx)) - 0.5;
		double cy = y - this.layout.centerY - 0.5;
		double cz = z - 0.5;
		double core = levelCore(Math.abs(cx), Math.abs(cy), Math.abs(cz), radius);
		double dx = cx - Math.clamp(cx, -core, core);
		double dy = cy - Math.clamp(cy, -core, core);
		double dz = cz - Math.clamp(cz, -core, core);
		// 接近竖直向下就视为竖直向下，这样调用方在楔形的大部分区域都无需计算转向。
		if (dy > 0.0 && dx * dx + dz * dz < 1.0E-6 * dy * dy) {
			return null;
		}
		return levelNormal(dx, dy, dz);
	}

	/** 经过距其盒子偏移量为 {@code d} 处的层级的内法线：偏移量范数的梯度。 */
	private static @Nullable Vec3 levelNormal(double dx, double dy, double dz) {
		double nx = dx * Math.sqrt(Math.abs(dx));
		double ny = dy * Math.sqrt(Math.abs(dy));
		double nz = dz * Math.sqrt(Math.abs(dz));
		double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
		return length < 1.0E-12 ? null : new Vec3(-nx / length, -ny / length, -nz / length);
	}

	/** 在相对于立方体中心的位置（见 {@link SeamLayout#cubeOffset}）处盒子层级的引力，使用立方体坐标系。 */
	private @Nullable Vec3 boxPull(double cx, double cy, double cz, double radius) {
		double core = levelCore(Math.abs(cx), Math.abs(cy), Math.abs(cz), radius);
		return levelNormal(cx - Math.clamp(cx, -core, core), cy - Math.clamp(cy, -core, core), cz - Math.clamp(cz, -core, core));
	}

	/** 外逸层的半径：围绕存储顶部盒子的球体，超出其角点 {@link #EXOSPHERE_CORNER_GAP}。 */
	public double exosphereRadius() {
		return Math.sqrt(3.0) * this.layout.stratosphereTop() + EXOSPHERE_CORNER_GAP;
	}

	/**
	 * 太空中相对于立方体中心某位置的引力，使用立方体坐标系，这也是太空区域的坐标系。其长度为完整引力的比例，从 1
	 * 降到 0；完全没有引力时为 null。直到平流层顶部，它都是盒子层级的引力，与面上方一样。在其之上，方向在向外通往
	 * 外逸层的途中从盒子法线转向立方体中心，因此各层级逐渐变圆为球形，越过外逸层后引力逐渐消失。
	 */
	public @Nullable Vec3 spacePull(double cx, double cy, double cz) {
		return this.spacePull(cx, cy, cz, this.turnRadius());
	}

	/** 使用盒子部分转向半径的 {@link #spacePull(double, double, double)}，见 {@link #flightRadius}。 */
	public @Nullable Vec3 spacePull(double cx, double cy, double cz, double radius) {
		double level = Math.max(Math.abs(cx), Math.max(Math.abs(cy), Math.abs(cz)));
		double top = this.layout.stratosphereTop();
		Vec3 box = this.boxPull(cx, cy, cz, radius);
		if (level <= top) {
			return box;
		}
		double distance = Math.sqrt(cx * cx + cy * cy + cz * cz);
		Vec3 radial = new Vec3(-cx / distance, -cy / distance, -cz / distance);
		double exosphere = this.exosphereRadius();
		if (distance >= exosphere) {
			double x = Mth.clamp((distance - exosphere) / EXOSPHERE_FADE, 0.0, 1.0);
			double share = 1.0 - x * x * (3.0 - 2.0 * x);
			return share <= 0.0 ? null : radial.scale(share);
		}
		// 沿从中心出发的射线，从顶部盒子到球体之间所走过的比例。
		double t = (level - top) / (exosphere * level / distance - top);
		return box == null ? radial : box.scale(1.0 - t).add(radial.scale(t)).normalize();
	}

	/**
	 * 面或太空中连续存储坐标处的引力方向，使用其区域的坐标系；若为竖直向下则为 null。在面上它是
	 * {@link #airGravity}。在太空中它是 {@link #spacePull}，而越过外逸层、引力消失后，则是指向立方体中心的方向。
	 */
	public @Nullable Vec3 pullAt(double x, double y, double z, double radius) {
		if (!this.layout.inSpace(Mth.floor(x), Mth.floor(z))) {
			int region = this.layout.hasSpace() ? this.layout.regionAt(Mth.floor(x), Mth.floor(z)) : -1;
			if (region >= 0) {
				// 在平流层顶部之上，该场就是太空的场，在仍存储该实体的面上也是如此：
				// 因此在高出 24 个方块处移交给太空区域时，视角完全不会转动。
				Vec3 up = this.layout.cubeOffset(region, x, y, z);
				if (Math.max(Math.abs(up.x), Math.max(Math.abs(up.y), Math.abs(up.z))) > this.layout.stratosphereTop()) {
					Vec3 pull = this.spacePull(up.x, up.y, up.z, radius);
					Vec3 cube = pull == null || pull.lengthSqr() < 1.0E-6 ? up.reverse() : pull;
					if (cube.lengthSqr() < 1.0E-12) {
						return null;
					}
					cube = cube.normalize();
					int[] m = this.layout.rotation(region);
					return new Vec3(
						m[0] * cube.x + m[3] * cube.y + m[6] * cube.z,
						m[1] * cube.x + m[4] * cube.y + m[7] * cube.z,
						m[2] * cube.x + m[5] * cube.y + m[8] * cube.z
					);
				}
			}
			return this.airGravity(x, y, z, radius);
		}
		Vec3 p = this.layout.cubeOffset(SeamLayout.SPACE, x, y, z);
		Vec3 pull = this.spacePull(p.x, p.y, p.z, radius);
		Vec3 direction = pull == null || pull.lengthSqr() < 1.0E-6 ? p.reverse() : pull;
		return direction.lengthSqr() < 1.0E-12 ? null : direction.normalize();
	}

	/**
	 * 经过正卦限中一点的层级所围绕圆化的盒子的半尺寸：即与该点的范数距离等于半径的盒子。没有半径时，各层级是普通
	 * 立方体，略小一点的盒子给出最大分量所在轴的方向。
	 */
	private static double levelCore(double ax, double ay, double az, double radius) {
		double max = Math.max(ax, Math.max(ay, az));
		if (radius <= 0.0) {
			return max - 1.0E-6;
		}
		double mid = Math.max(Math.min(ax, ay), Math.min(Math.max(ax, ay), az));
		// 在层级的平坦部分上方，盒子位于该点下方半径距离处。
		if (mid <= max - radius) {
			return max - radius;
		}
		if (power(ax) + power(ay) + power(az) <= power(radius)) {
			return 0.0;
		}
		// 随着盒子增大，到盒子的距离减小：在低端至少为半径，在高端为 0。
		double low = Math.max(0.0, max - radius);
		double high = max;
		for (int i = 0; i < 40; i++) {
			double half = (low + high) * 0.5;
			if (boxPower(ax, ay, az, half) > power(radius)) {
				low = half;
			} else {
				high = half;
			}
		}
		return (low + high) * 0.5;
	}

	/** 从一点到盒子的范数距离的 2.5 次幂。 */
	private static double boxPower(double ax, double ay, double az, double half) {
		return power(Math.max(ax - half, 0.0)) + power(Math.max(ay - half, 0.0)) + power(Math.max(az - half, 0.0));
	}

	/** 一个不小于 0 的值的 2.5 次幂，不付出 {@link Math#pow} 的开销：每个方块的着色都要计算转向。 */
	private static double power(double value) {
		return value * value * Math.sqrt(value);
	}
}
