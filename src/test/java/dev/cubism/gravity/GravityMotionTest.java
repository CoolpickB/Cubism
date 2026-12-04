package dev.cubism.gravity;

import dev.cubism.cube.SeamLayout;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GravityMotionTest {
	@Test
	void jumpPreservesSidewaysMomentumAndReachesSpeedAlongUp() {
		for (Vec3 down : new Vec3[] {new Vec3(0, -1, 0), new Vec3(-0.6, -0.6, 0), new Vec3(-0.37, -0.37, -0.37)}) {
			Vec3 up = down.normalize().reverse();
			Vec3 before = new Vec3(0.1, -0.2, 0.3);
			Vec3 after = GravityMotion.jump(before, 0.42, down);
			assertEquals(0.42, after.dot(up), 1.0E-12);
			assertEquals(0.0, after.subtract(before).cross(up).length(), 1.0E-12);
			Vec3 rising = up.scale(0.8);
			assertEquals(rising, GravityMotion.jump(rising, 0.42, down));
		}
	}

	@Test
	void groundContactBalancesGravityOnlyWithinItsTractionLimit() {
		double ordinary = GravityMotion.groundGrip(0.6F);
		double ice = GravityMotion.groundGrip(0.98F);
		Vec3 slope = new Vec3(-0.3, -0.8, 0.0);
		assertEquals(new Vec3(0, -0.8, 0), GravityMotion.groundPull(slope, ordinary));
		assertEquals(slope, GravityMotion.groundPull(slope, ice));
		Vec3 corner = new Vec3(-0.37, -0.37, -0.37);
		assertEquals(new Vec3(0, -0.37, 0), GravityMotion.groundPull(corner, ordinary));
		assertEquals(corner, GravityMotion.groundPull(corner, ice));
		Vec3 steeper = new Vec3(-0.6, -0.2, -0.6);
		assertEquals(steeper, GravityMotion.groundPull(steeper, ordinary));
		assertEquals(Vec3.ZERO, GravityMotion.groundPull(Vec3.ZERO, ordinary));
	}

	@Test
	void ordinaryGroundSupportsEveryCornerInAllThreeAdjoiningFrames() {
		SeamLayout layout = new SeamLayout(24);
		int contacts = 0;
		for (int signs = 0; signs < 8; signs++) {
			double x = (signs & 1) == 0 ? layout.radius : -layout.radius;
			double y = (signs & 2) == 0 ? layout.radius : -layout.radius;
			double z = (signs & 4) == 0 ? layout.radius : -layout.radius;
			Vec3 cubePull = layout.gravity.inCube(x, y, z);
			for (int face = 0; face < 6; face++) {
				int[] r = layout.rotation(face);
				Vec3 pull = new Vec3(r[0] * cubePull.x + r[3] * cubePull.y + r[6] * cubePull.z,
					r[1] * cubePull.x + r[4] * cubePull.y + r[7] * cubePull.z,
					r[2] * cubePull.x + r[5] * cubePull.y + r[8] * cubePull.z);
				if (pull.y < 0) {
					assertTrue(pull.horizontalDistance() > -pull.y * 1.4);
					assertEquals(new Vec3(0, pull.y, 0), GravityMotion.groundPull(pull, GravityMotion.groundGrip(0.6F)));
					contacts++;
				}
			}
		}
		assertEquals(24, contacts, "All eight corners must be supported from their three adjoining faces");
	}

	@Test
	void airDragFollowsGravityRatherThanTheStorageAxes() {
		Vec3 down = new Vec3(-0.4, -0.7, 0.2);
		Vec3 velocity = new Vec3(0.2, -0.8, 0.1);
		Vec3 dragged = GravityMotion.drag(velocity, down, 0.91, 0.98);
		assertEquals(velocity.dot(down) * 0.98, dragged.dot(down), 1.0E-12);
		assertEquals(velocity.cross(down).length() * 0.91, dragged.cross(down).length(), 1.0E-12);
		Vec3 turned = GravityMotion.drag(new Vec3(-velocity.y, velocity.x, velocity.z),
			new Vec3(-down.y, down.x, down.z), 0.91, 0.98);
		assertEquals(0.0, turned.distanceTo(new Vec3(-dragged.y, dragged.x, dragged.z)), 1.0E-12);
		assertEquals(velocity.scale(0.91), GravityMotion.drag(velocity, Vec3.ZERO, 0.91, 0.98));
	}
}
