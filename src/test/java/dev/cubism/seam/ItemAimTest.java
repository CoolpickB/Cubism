package dev.cubism.seam;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ItemAimTest {
	@Test
	void acceptsCrouchAndFullTiltAtDifferentPlayerScales() {
		for (double scale : new double[] {0.25, 1.0, 4.0}) {
			Vec3 vanilla = new Vec3(0, 1.27, 0).scale(scale);
			for (Vec3 eye : new Vec3[] {new Vec3(0.49, 1.24, 0), new Vec3(0, 1.62, 0), new Vec3(0, 0.18, 0)}) {
				assertTrue(ItemAim.validOffset(eye.scale(scale), vanilla, scale));
			}
		}
	}

	@Test
	void rejectsNonfiniteAndRemoteOrigins() {
		Vec3 vanilla = new Vec3(0, 1.62, 0);
		for (Vec3 eye : new Vec3[] {
			new Vec3(Double.NaN, 1, 0), new Vec3(0, Double.POSITIVE_INFINITY, 0),
			new Vec3(0, 1, Double.NEGATIVE_INFINITY), new Vec3(3, 1.62, 0), new Vec3(0, -5, 0)
		}) {
			assertFalse(ItemAim.validOffset(eye, vanilla, 1.0));
		}
		assertFalse(ItemAim.validOffset(new Vec3(1, 1.62, 0), vanilla, 0.25),
			"A small player must not inherit a full-size eye offset allowance");
	}
}
