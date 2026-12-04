package dev.cubism.cube;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CuboidGravityTest {
	@Test
	void faceEdgeAndCornerHaveTheExpectedSymmetryAndStrength() {
		assertPull(new CuboidGravity.Pull(0.0, -1.0, 0.0), CuboidGravity.sample(0.0, 1.0, 0.0), 1.0E-12);
		var edge = CuboidGravity.sample(1.0, 1.0, 0.0);
		assertEquals(edge.x(), edge.y(), 1.0E-12);
		assertEquals(0.0, edge.z(), 1.0E-12);
		assertEquals(0.8450189566455063, edge.length(), 1.0E-12);
		var corner = CuboidGravity.sample(1.0, 1.0, 1.0);
		assertEquals(corner.x(), corner.y(), 1.0E-12);
		assertEquals(corner.y(), corner.z(), 1.0E-12);
		assertEquals(0.6465522630379384, corner.length(), 1.0E-12);
		assertEquals(54.735610317245346, Math.toDegrees(Math.acos(-corner.y() / corner.length())), 1.0E-10);
		assertEquals(0.0, CuboidGravity.sample(0.0, 0.0, 0.0).length(), 1.0E-12);
	}

	@Test
	void agreesWithIndependentVolumeIntegration() {
		for (double[] position : new double[][] {{1.8, 0.3, 0.7}, {2.0, 1.7, 0.5}, {4.0, -3.0, 2.0}}) {
			assertPull(integrate(position), CuboidGravity.sample(position[0], position[1], position[2]), 2.0E-6);
		}
	}

	@Test
	void turnsThroughoutTheFaceAndIsNotAConstantCenterPull() {
		var halfway = CuboidGravity.sample(0.5, 1.0, 0.0);
		assertTrue(halfway.x() < -0.1);
		assertTrue(halfway.length() < 1.0);
		// A point-mass field would have x/y == 0.5 here.
		assertTrue(Math.abs(halfway.x() / halfway.y() - 0.5) > 0.1);
	}

	@Test
	void obeysAllAxisPermutationsAndReflections() {
		double[] point = {0.37, 1.01, 0.81};
		var sample = CuboidGravity.sample(point[0], point[1], point[2]);
		double[] pull = {sample.x(), sample.y(), sample.z()};
		for (int[] axes : new int[][] {{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}}) {
			for (int signs = 0; signs < 8; signs++) {
				int x = (signs & 1) == 0 ? 1 : -1;
				int y = (signs & 2) == 0 ? 1 : -1;
				int z = (signs & 4) == 0 ? 1 : -1;
				assertPull(new CuboidGravity.Pull(x * pull[axes[0]], y * pull[axes[1]], z * pull[axes[2]]),
					CuboidGravity.sample(x * point[axes[0]], y * point[axes[1]], z * point[axes[2]]), 1.0E-12);
			}
		}
	}

	@Test
	void remainsContinuousAtFacesEdgesCornersAndTheFarFieldBlend() {
		for (double[] point : new double[][] {{0, 0, 0}, {0, 1, 0}, {1, 1, 0}, {1, 1, 1}, {32, 0, 0}, {64, 0, 0}}) {
			var at = CuboidGravity.sample(point[0], point[1], point[2]);
			assertTrue(Double.isFinite(at.length()));
			for (int axis = 0; axis < 3; axis++) {
				for (double offset : new double[] {-1.0E-7, -1.0E-12, 1.0E-12, 1.0E-7}) {
					double[] beside = point.clone();
					beside[axis] += offset;
					assertPull(at, CuboidGravity.sample(beside[0], beside[1], beside[2]), 1.0E-6);
				}
			}
		}
	}

	@Test
	void hasInverseSquareFalloffFarAway() {
		var near = CuboidGravity.sample(100.0, 200.0, 300.0);
		var far = CuboidGravity.sample(200.0, 400.0, 600.0);
		assertEquals(4.0, near.length() / far.length(), 1.0E-12);
		assertTrue(Double.isFinite(CuboidGravity.sample(1.0E100, 0.0, 0.0).length()));
	}

	private static void assertPull(CuboidGravity.Pull expected, CuboidGravity.Pull actual, double tolerance) {
		assertEquals(expected.x(), actual.x(), tolerance, "x");
		assertEquals(expected.y(), actual.y(), tolerance, "y");
		assertEquals(expected.z(), actual.z(), tolerance, "z");
	}

	/** Sum independent point masses over the volume, rather than reusing the corner primitive under test. */
	private static CuboidGravity.Pull integrate(double[] position) {
		int cells = 48;
		double width = 2.0 / cells;
		// The unnormalized face-center field of a unit cube, evaluated separately from the production code.
		double unit = 5.19379315651673;
		double mass = width * width * width / unit;
		double x = 0.0, y = 0.0, z = 0.0;
		for (int i = 0; i < cells; i++) {
			for (int j = 0; j < cells; j++) {
				for (int k = 0; k < cells; k++) {
					double dx = -1.0 + (i + 0.5) * width - position[0];
					double dy = -1.0 + (j + 0.5) * width - position[1];
					double dz = -1.0 + (k + 0.5) * width - position[2];
					double squared = dx * dx + dy * dy + dz * dz;
					double factor = mass / (squared * Math.sqrt(squared));
					x += dx * factor;
					y += dy * factor;
					z += dz * factor;
				}
			}
		}
		return new CuboidGravity.Pull(x, y, z);
	}
}
