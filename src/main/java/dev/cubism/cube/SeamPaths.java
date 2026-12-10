package dev.cubism.cube;

import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * 立方体表面上的方向和距离。存储坐标只在一个面的区域内有意义，因此另一个面上的目标会被展开到观察者所站的面所在的平面上：
 * 相邻面越过一条棱展开，对面越过两条棱展开。该平面上的一条直线就是越过棱的路径。
 */
public final class SeamPaths {
	private SeamPaths() {
	}

	/**
	 * 目标在观察者眼中的位置，以观察者所在面的区域中的存储坐标表示。对于观察者所在面上的目标，就是目标本身。对于另一个面，
	 * 它位于通往该面方向上的棱之外（通常在楔形之外，这对于角度或距离来说没有问题）。高度为目标的高度。
	 * 任一坐标不在任何区域中时，原样返回目标。
	 */
	public static Vec3 aim(SeamLayout layout, Vec3 from, Vec3 target) {
		Vec3 flat = unfold(layout, from, target, false);
		return flat == null ? target : flat;
	}

	/**
	 * 同 {@link #aim}，但用于地图平面。另一个面上的目标永远不会显示在地图所在的面上：它停留在棱线上或棱线之外。
	 * 在地图所在的面显示出棱线之外的对角线的地方，两侧在那里无跳变地衔接。在对角线处的圆角地面显示在棱线以内的地方，
	 * 目标越过时标记会向外跳到棱线上。{@code target} 的 {@code y} 必须是真实高度。
	 */
	public static Vec3 aimOnMap(SeamLayout layout, Vec3 from, Vec3 target) {
		Vec3 flat = unfold(layout, from, target, true);
		return flat == null ? target : flat;
	}

	/**
	 * 位于 {@code target} 处的事物的朝向 {@code yaw}，在 {@code from} 所在面的地图上看到的样子。展开会将一个面旋转
	 * 90 度的整数倍，因此朝向也随之旋转。
	 */
	public static float aimYaw(SeamLayout layout, Vec3 from, Vec3 target, float yaw) {
		double radians = Math.toRadians(yaw);
		Vec3 ahead = target.add(-Math.sin(radians), 0.0, Math.cos(radians));
		Vec3 flat = aim(layout, from, target);
		Vec3 flatAhead = aim(layout, from, ahead);
		return (float) Math.toDegrees(Math.atan2(-(flatAhead.x - flat.x), flatAhead.z - flat.z));
	}

	/** 表面上的距离，即展开平面中直线的长度；在区域之外时为 -1。 */
	public static double distance(SeamLayout layout, Vec3 from, Vec3 target) {
		Vec3 flat = unfold(layout, from, target, false);
		return flat == null ? -1.0 : Math.hypot(flat.x - from.x, flat.z - from.z);
	}

	/**
	 * {@link #aim} 的逆运算：{@code from} 所在面的平面上的一个位置所代表的存储坐标。越过一条棱的位置向下折到相邻面，
	 * 再越过下一条棱则折到对面。高度保持不变。对于 {@link #aim} 不会给出的位置返回 null：越过角点、超出对面，
	 * 或在对面上但另一条越过棱的路径更短。这样表面上的每个地方在平面中只有一个位置。
	 */
	public static @Nullable Vec3 fold(SeamLayout layout, Vec3 from, Vec3 flat) {
		int fromBlockX = Mth.floor(from.x);
		if (!layout.inRegion(fromBlockX, Mth.floor(from.z))) {
			return null;
		}
		int face = layout.faceIndexAt(fromBlockX);
		double r = layout.radius;
		double[] q = onPlane(centered(layout.storageToCube(face, flat.x, flat.y, flat.z)), normal(face), r);
		for (int folds = 0; ; folds++) {
			int past = -1;
			for (int other = 0; other < SeamLayout.FACES.length; other++) {
				if (SeamLayout.FACES[other].getAxis() != SeamLayout.FACES[face].getAxis() && dot(q, normal(other)) > r) {
					if (past >= 0) {
						return null;
					}
					past = other;
				}
			}
			if (past < 0) {
				break;
			}
			if (folds == 2) {
				return null;
			}
			// unfold 的逆运算：越过棱的部分沿下一个面向下。
			double[] n = normal(face);
			double[] next = normal(past);
			double over = dot(q, next) - r;
			for (int i = 0; i < 3; i++) {
				q[i] -= over * (n[i] + next[i]);
			}
			face = past;
		}
		int[] m = layout.rotation(face);
		Vec3 target = new Vec3(
			m[0] * q[0] + m[3] * q[1] + m[6] * q[2] + layout.offsetX(face) + 0.5,
			flat.y,
			m[2] * q[0] + m[5] * q[1] + m[8] * q[2] + 0.5
		);
		Vec3 back = aim(layout, from, target);
		return Math.abs(back.x - flat.x) < 0.5 && Math.abs(back.z - flat.z) < 0.5 ? target : null;
	}

	private static @Nullable Vec3 unfold(SeamLayout layout, Vec3 from, Vec3 target, boolean onMap) {
		int fromBlockX = Mth.floor(from.x);
		int targetBlockX = Mth.floor(target.x);
		if (!layout.inRegion(fromBlockX, Mth.floor(from.z)) || !layout.inRegion(targetBlockX, Mth.floor(target.z))) {
			return null;
		}
		int a = layout.faceIndexAt(fromBlockX);
		int b = layout.faceIndexAt(targetBlockX);
		if (onMap) {
			// 实体只有越过对角线一段距离后才算越过，因此它仍可能存储在它刚离开的面的区域中。
			// 两个区域对它的定位不同，标记会在越过时跳变。
			Vec3 cube = layout.storageToCube(b, target.x, target.y, target.z);
			target = layout.cubeToStorage(cube.x, cube.y, cube.z);
			b = layout.faceIndexAt(Mth.floor(target.x));
		}
		if (a == b) {
			return target;
		}
		Vec3 viewer = layout.storageToCube(a, from.x, from.y, from.z);
		Vec3 goal = layout.storageToCube(b, target.x, target.y, target.z);
		double r = layout.radius;
		double[] nA = normal(a);
		double[] nB = normal(b);
		double[] p = onPlane(centered(viewer), nA, r);
		double[] q = onPlane(centered(goal), nB, r);
		double[] best;
		if (dot(nA, nB) == 0.0) {
			// 相邻面：越过那一条共享的棱。
			best = unfold(nA, nB, q, r);
			if (onMap) {
				// 沿 nB 方向，普通展开将目标放在 r - overA 处，而面这一侧在 r + overB 处显示对角线。
				// 平移 2 overB 使两侧在那里衔接，并在距对角线一个圆角的范围内逐渐消失。
				// 高于 A 平面的地面位于棱线之外，普通展开会把它折回地图所在的面上。
				// 因此另一个面的标记永远不会比棱线更近。
				double rounding = layout.edgeRounding();
				double overA = dot(centered(goal), nA) - r;
				double overB = dot(centered(goal), nB) - r;
				double fade = Math.clamp(1.0 - (overB - overA) / rounding, 0.0, 1.0);
				double shift = Math.max(r, r - overA + 2.0 * overB * fade) - (r - overA);
				for (int i = 0; i < 3; i++) {
					best[i] += shift * nB[i];
				}
			}
		} else {
			// 对面：先越过目标所在面通往一个侧面的棱，再越过该侧面通往观察者的棱。四条路径中最短的胜出。
			best = null;
			double bestLength = Double.MAX_VALUE;
			for (int c = 0; c < SeamLayout.FACES.length; c++) {
				double[] nC = normal(c);
				if (dot(nA, nC) != 0.0) {
					continue;
				}
				double[] unfolded = unfold(nA, nC, unfold(nC, nB, q, r), r);
				double length = Math.hypot(unfolded[0] - p[0], Math.hypot(unfolded[1] - p[1], unfolded[2] - p[2]));
				if (length < bestLength) {
					bestLength = length;
					best = unfolded;
				}
			}
		}
		// 该向量位于观察者所在面的平面中，因此在该面的局部坐标轴中它没有竖直分量。
		int[] m = layout.rotation(a);
		double vx = best[0] - p[0];
		double vy = best[1] - p[1];
		double vz = best[2] - p[2];
		double localX = m[0] * vx + m[3] * vy + m[6] * vz;
		double localZ = m[2] * vx + m[5] * vy + m[8] * vz;
		return new Vec3(from.x + localX, target.y, from.z + localZ);
	}

	/** 相邻面平面上的一个点，展开到 {@code face} 的平面中。点 {@code x} 位于 {@code next} 的平面上。 */
	private static double[] unfold(double[] face, double[] next, double[] x, double r) {
		double alongFace = dot(x, face);
		double[] result = new double[3];
		for (int i = 0; i < 3; i++) {
			// 保留的部分：沿共享棱的分量。
			double edge = x[i] - alongFace * face[i] - r * next[i];
			result[i] = edge + r * face[i] + (2.0 * r - alongFace) * next[i];
		}
		return result;
	}

	private static double[] centered(Vec3 cube) {
		return new double[] {cube.x - 0.5, cube.y - 0.5, cube.z - 0.5};
	}

	/** 沿法线移动到该面表面所在平面上的点。 */
	private static double[] onPlane(double[] u, double[] normal, double r) {
		double along = dot(u, normal);
		return new double[] {u[0] + (r - along) * normal[0], u[1] + (r - along) * normal[1], u[2] + (r - along) * normal[2]};
	}

	private static double[] normal(int face) {
		Direction direction = SeamLayout.FACES[face];
		return new double[] {direction.getStepX(), direction.getStepY(), direction.getStepZ()};
	}

	private static double dot(double[] p, double[] q) {
		return p[0] * q[0] + p[1] * q[1] + p[2] * q[2];
	}
}
