package dev.cubism.system;

import net.minecraft.world.phys.Vec3;
import dev.cubism.GameBootstrap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(GameBootstrap.class)
class SpaceFlightTest {
	private static final double GRAVITY = 0.08;
	private static final double EPSILON = 1.0E-12;

	@Test
	void aWeightlessGlideKeepsItsSpeed() {
		Vec3 movement = new Vec3(1.2, -0.4, 2.5);
		Vec3 next = movement;
		for (int tick = 0; tick < 1000; tick++) {
			next = SpaceFlight.glideStep(next, Vec3.ZERO, GRAVITY);
		}
		assertEquals(0.0, next.distanceTo(movement), EPSILON);
	}

	@Test
	void aGlideUnderTheFullPullFallsTowardThePlanetWithVanillaDrag() {
		Vec3 pull = new Vec3(0.0, 0.0, -1.0);
		Vec3 next = SpaceFlight.glideStep(new Vec3(1.0, 0.0, 0.0), pull, GRAVITY);
		assertEquals(0.99, next.x, 1.0E-9);
		assertEquals(-GRAVITY * 0.99, next.z, 1.0E-9);
	}

	@Test
	void theDragFadesWithThePull() {
		Vec3 movement = new Vec3(2.0, 0.0, 0.0);
		double full = SpaceFlight.glideStep(movement, new Vec3(0.0, 1.0, 0.0), 0.0).x;
		double half = SpaceFlight.glideStep(movement, new Vec3(0.0, 0.5, 0.0), 0.0).x;
		double none = SpaceFlight.glideStep(movement, Vec3.ZERO, 0.0).x;
		assertTrue(full < half && half < none, full + " < " + half + " < " + none);
	}

	@Test
	void rocketsInSpaceGoPastTheVanillaTopSpeedUpToTheSpaceTopSpeed() {
		Vec3 look = new Vec3(0.0, 0.0, 1.0);
		Vec3 movement = Vec3.ZERO;
		for (int tick = 0; tick < 1000; tick++) {
			movement = SpaceFlight.thrustStep(movement, look);
		}
		assertTrue(movement.length() > 1.5, "faster than a vanilla rocket");
		assertEquals(SpaceFlight.MAX_SPEED, movement.length(), 1.0E-9);
	}

	@Test
	void aRocketFiredBackwardBrakes() {
		Vec3 movement = new Vec3(0.0, 0.0, 3.0);
		Vec3 next = SpaceFlight.thrustStep(movement, new Vec3(0.0, 0.0, -1.0));
		assertTrue(next.length() < movement.length());
	}

	@Test
	void onlyAWeakPullCountsAsWeightless() {
		assertTrue(SpaceFlight.weightless(Vec3.ZERO));
		assertTrue(SpaceFlight.weightless(new Vec3(0.0, 0.01, 0.0)));
		assertFalse(SpaceFlight.weightless(new Vec3(0.0, 0.5, 0.0)));
	}
}
