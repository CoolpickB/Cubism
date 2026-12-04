package dev.cubism.test;

import dev.cubism.cube.SeamLayout;
import net.minecraft.world.phys.Vec3;

/** Independent volume quadrature of Newton's law; no production gravity or storage-force helpers. */
final class GravityOracle {
	private static final int ORDER = 24;
	private static final double[] POINTS = new double[ORDER];
	private static final double[] WEIGHTS = new double[ORDER];
	/** Analytic attraction at the center of a unit cube's face, with G*density = 1. */
	private static final double FACE_PULL = 5.19379315651673;

	static {
		for (int i = 0; i < (ORDER + 1) / 2; i++) {
			double x = Math.cos(Math.PI * (i + 0.75) / (ORDER + 0.5));
			double derivative = 0;
			for (int iteration = 0; iteration < 20; iteration++) {
				double previous = 0;
				double value = 1;
				for (int degree = 1; degree <= ORDER; degree++) {
					double next = ((2 * degree - 1) * x * value - (degree - 1) * previous) / degree;
					previous = value;
					value = next;
				}
				derivative = ORDER * (x * value - previous) / (x * x - 1);
				double step = value / derivative;
				x -= step;
				if (Math.abs(step) < 1.0E-15) {
					break;
				}
			}
			POINTS[i] = -x;
			POINTS[ORDER - 1 - i] = x;
			WEIGHTS[i] = WEIGHTS[ORDER - 1 - i] = 2 / ((1 - x * x) * derivative * derivative);
		}
	}

	private GravityOracle() {}

	/** Ground-normal force with independently integrated strength, in cube axes. */
	static Vec3 motionAt(SeamLayout layout, int face, Vec3 center) {
		double strength = at(layout, center).length();
		if (face == SeamLayout.SPACE) {
			double x = Math.abs(center.x);
			double y = Math.abs(center.y);
			double z = Math.abs(center.z);
			face = y >= x && y >= z ? (center.y >= 0 ? 0 : 2)
				: x >= z ? (center.x >= 0 ? 1 : 3) : (center.z >= 0 ? 4 : 5);
		}
		return switch (face) {
			case 0 -> new Vec3(0, -strength, 0);
			case 1 -> new Vec3(-strength, 0, 0);
			case 2 -> new Vec3(0, strength, 0);
			case 3 -> new Vec3(strength, 0, 0);
			case 4 -> new Vec3(0, 0, -strength);
			case 5 -> new Vec3(0, 0, strength);
			default -> throw new AssertionError("Invalid oracle face: " + face);
		};
	}

	/** A position and the returned acceleration are both in cube-centered coordinates. */
	static Vec3 at(SeamLayout layout, Vec3 center) {
		Vec3 position = center.scale(1.0 / layout.radius);
		double x = 0;
		double y = 0;
		double z = 0;
		for (int i = 0; i < ORDER; i++) {
			double dx = POINTS[i] - position.x;
			for (int j = 0; j < ORDER; j++) {
				double dy = POINTS[j] - position.y;
				for (int k = 0; k < ORDER; k++) {
					double dz = POINTS[k] - position.z;
					double squared = dx * dx + dy * dy + dz * dz;
					double scale = WEIGHTS[i] * WEIGHTS[j] * WEIGHTS[k] / (FACE_PULL * squared * Math.sqrt(squared));
					x += dx * scale;
					y += dy * scale;
					z += dz * scale;
				}
			}
		}
		return new Vec3(x, y, z);
	}

	static Vec3 rotate(int[] r, Vec3 v) {
		return new Vec3(r[0] * v.x + r[1] * v.y + r[2] * v.z,
			r[3] * v.x + r[4] * v.y + r[5] * v.z, r[6] * v.x + r[7] * v.y + r[8] * v.z);
	}
}
