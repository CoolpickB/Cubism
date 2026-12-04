package dev.cubism.cube;

import dev.cubism.seam.SeamInteraction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CubeGravityTest {
	@Test
	void theSamePointHasTheSameOrientationFieldInEveryStorageFrame() {
		for (int size : new int[] {24, 48, 128}) {
			SeamLayout overworld = new SeamLayout(size);
			for (SeamLayout layout : new SeamLayout[] {overworld, SeamLayout.nether(overworld)}) {
				double r = layout.radius;
				// Every sign and choice of zero axis covers all 12 edges; the other points cover all 8 corners.
				for (int signs = 0; signs < 8; signs++) {
					double x = (signs & 1) == 0 ? r : -r;
					double y = (signs & 2) == 0 ? r : -r;
					double z = (signs & 4) == 0 ? r : -r;
					for (Vec3 p : new Vec3[] {new Vec3(x, y, 0), new Vec3(x, 0, z), new Vec3(0, y, z), new Vec3(x, y, z)}) {
						assertFrames(layout, p);
						assertFrames(layout, p.add(0.13, -0.27, 0.41));
					}
				}
			}
		}
	}

	@Test
	void faceAndSpaceRegionsAgreeOnBothSidesOfTheHandoff() {
		SeamLayout layout = new SeamLayout(24);
		double r = layout.stratosphereTop();
		for (int face = 0; face < 6; face++) {
			for (double height : new double[] {r - 0.01, r, r + 8, r + 24, r + 24.01}) {
				int[] rotation = layout.rotation(face);
				Vec3 cube = rotate(rotation, new Vec3(height * 0.7, height, height * -0.4));
				Vec3 own = storage(layout, face, cube);
				Vec3 space = storage(layout, SeamLayout.SPACE, cube);
				Vec3 ownPull = layout.gravity.accelerationAt(own.x, own.y, own.z);
				Vec3 spacePull = layout.gravity.accelerationAt(space.x, space.y, space.z);
				assertVector(spacePull, SeamInteraction.rotate(layout.motion(face, SeamLayout.SPACE), ownPull), 1.0E-9);
			}
		}
	}

	@Test
	void strengthAndOrientationAreIndependentOfPlanetSizeAndTerrainRounding() {
		for (int size : new int[] {24, 48, 128}) {
			SeamLayout layout = new SeamLayout(size);
			CuboidGravity.Pull expected = CuboidGravity.sample(0.5, 1.0, 0.25);
			assertVector(new Vec3(expected.x(), expected.y(), expected.z()),
				layout.gravity.inCube(layout.radius * 0.5, layout.radius, layout.radius * 0.25), 1.0E-12);
			Vec3 point = storage(layout, 0, new Vec3(layout.radius * 0.5, layout.radius, 0.0));
			assertNull(CubeSurface.down(layout, point.x, point.y, point.z, 16.0));
			assertTrue(layout.gravity.directionAt(point.x, point.y, point.z).x < -0.1);
			assertEquals(0.0, layout.gravity.accelerationAt(point.x, point.y, point.z).x);
		}
	}

	@Test
	void allFacesPullStraightDownWithTheirOriginalStrength() {
		SeamLayout overworld = new SeamLayout(24);
		for (SeamLayout layout : new SeamLayout[] {overworld, SeamLayout.nether(overworld)}) {
			for (int face = 0; face < 6; face++) {
				for (Vec3 local : new Vec3[] {new Vec3(0, 1, 0), new Vec3(0.99, 1, 0), new Vec3(-0.99, 1, 0.99)}) {
					Vec3 cube = rotate(layout.rotation(face), local.scale(layout.radius));
					Vec3 point = storage(layout, face, cube);
					Vec3 pull = layout.gravity.accelerationAt(point.x, point.y, point.z);
					double strength = layout.gravity.inCube(cube.x, cube.y, cube.z).length();
					assertVector(new Vec3(0, -strength, 0), pull, 1.0E-12);
					if (layout.hasSpace()) {
						Vec3 space = storage(layout, SeamLayout.SPACE, cube);
						assertVector(rotate(layout.rotation(face), pull),
							layout.gravity.accelerationAt(space.x, space.y, space.z), 1.0E-10);
					}
				}
			}
		}
	}

	@Test
	void gravityContinuesAsAirDensityFadesToVacuum() {
		SeamLayout layout = new SeamLayout(24);
		Vec3 center = storage(layout, 0, Vec3.ZERO);
		assertEquals(Vec3.ZERO, layout.gravity.accelerationAt(center.x, center.y, center.z));
		assertNull(layout.gravity.directionAt(center.x, center.y, center.z));
		Vec3 face = storage(layout, 0, new Vec3(0.0, layout.radius, 0.0));
		assertVector(new Vec3(0, -1, 0), layout.gravity.directionAt(face.x, face.y, face.z), 1.0E-12);
		double exosphere = layout.gravity.exosphereRadius();
		double last = Double.POSITIVE_INFINITY;
		double lastDensity = 1.0;
		for (int i = 0; i <= 121; i++) {
			Vec3 pull = layout.gravity.inCube(0.0, exosphere + i, 0.0);
			assertTrue(pull.length() <= last + 1.0E-12);
			assertTrue(pull.y < 0.0);
			last = pull.length();
			double density = layout.gravity.airDensity(0.0, exosphere + i, 0.0);
			assertTrue(density >= 0 && density <= lastDensity);
			lastDensity = density;
		}
		assertEquals(0.0, lastDensity);
		assertTrue(last > 0.0);
		double distance = 100 * layout.radius;
		assertEquals(4.0, layout.gravity.inCube(0, distance, 0).length() / layout.gravity.inCube(0, 2 * distance, 0).length(), 1.0E-10);
		Vec3 far = storage(layout, SeamLayout.SPACE, new Vec3(0, -1_000_000, 0));
		assertVector(new Vec3(0, 1, 0), layout.gravity.directionAt(far.x, far.y, far.z), 1.0E-12);
		assertVector(layout.gravity.inCube(0, exosphere - 1.0E-6, 0), layout.gravity.inCube(0, exosphere + 1.0E-6, 0), 1.0E-8);
	}

	private static void assertFrames(SeamLayout layout, Vec3 cube) {
		Vec3 expected = layout.gravity.inCube(cube.x, cube.y, cube.z);
		for (int from = 0; from < 6; from++) {
			Vec3 position = storage(layout, from, cube);
			Vec3 pull = layout.gravity.fieldAt(position.x, position.y, position.z);
			assertNotNull(pull);
			assertVector(expected, rotate(layout.rotation(from), pull), 1.0E-10);
			for (int to = 0; to < 6; to++) {
				Vec3 carried = SeamInteraction.move(layout.motion(from, to), position);
				assertVector(storage(layout, to, cube), carried, 1.0E-9);
				assertVector(layout.gravity.fieldAt(carried.x, carried.y, carried.z),
					SeamInteraction.rotate(layout.motion(from, to), pull), 1.0E-10);
				// A landmark's camera-relative position must survive the same storage handoff as the player.
				Vec3 landmark = position.add(3.7, -1.1, 8.3);
				Vec3 relative = SeamInteraction.move(layout.motion(from, to), landmark).subtract(carried);
				assertVector(SeamInteraction.rotate(layout.motion(from, to), landmark.subtract(position)), relative, 1.0E-9);
			}
		}
	}

	private static Vec3 storage(SeamLayout layout, int face, Vec3 cube) {
		int[] m = layout.rotation(face);
		return new Vec3(
			m[0] * cube.x + m[3] * cube.y + m[6] * cube.z + layout.offsetX(face) + 0.5,
			m[1] * cube.x + m[4] * cube.y + m[7] * cube.z + layout.centerY + 0.5,
			m[2] * cube.x + m[5] * cube.y + m[8] * cube.z + 0.5
		);
	}

	private static Vec3 rotate(int[] m, Vec3 vector) {
		return new Vec3(m[0] * vector.x + m[1] * vector.y + m[2] * vector.z,
			m[3] * vector.x + m[4] * vector.y + m[5] * vector.z, m[6] * vector.x + m[7] * vector.y + m[8] * vector.z);
	}

	private static void assertVector(Vec3 expected, Vec3 actual, double tolerance) {
		assertNotNull(actual);
		assertEquals(expected.x, actual.x, tolerance, "x");
		assertEquals(expected.y, actual.y, tolerance, "y");
		assertEquals(expected.z, actual.z, tolerance, "z");
	}
}
