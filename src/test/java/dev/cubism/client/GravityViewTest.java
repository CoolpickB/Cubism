package dev.cubism.client;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GravityViewTest {
	private static Vector3f up(Quaternionf frame) {
		return frame.transform(new Vector3f(0, 1, 0));
	}

	@Test
	void aJoltIsStabilizedThenSettlesWithoutOvershoot() {
		GravityView view = new GravityView();
		Quaternionf target = new Quaternionf().rotationZ((float) Math.toRadians(30));
		view.reset(new Quaternionf());
		view.tick(target);
		double first = up(view.frame(1)).angle(new Vector3f(0, 1, 0));
		assertTrue(first > 0 && first < Math.toRadians(5), "The head must not follow an entire jolt in one tick");
		double last = first;
		for (int tick = 0; tick < 30; tick++) {
			view.tick(target);
			Vector3f direction = up(view.frame(1));
			double angle = Math.atan2(-direction.x, direction.y);
			assertTrue(angle >= last - 1.0E-6 && angle <= Math.toRadians(30) + 1.0E-6);
			last = angle;
		}
		assertTrue(up(view.frame(1)).distance(up(target)) < 1.0E-5);
	}

	@Test
	void rejectsBriefBobbingButFollowsGradualGravityChanges() {
		GravityView view = new GravityView();
		view.reset(new Quaternionf());
		for (int tick = 0; tick < 100; tick++) {
			view.tick(new Quaternionf().rotationZ((float) Math.toRadians(tick % 2 == 0 ? 4 : -4)));
			assertTrue(Math.abs(up(view.frame(1)).x) < Math.sin(Math.toRadians(1)));
		}
		view.reset(new Quaternionf());
		for (int tick = 1; tick <= 180; tick++) {
			view.tick(new Quaternionf().rotationZ((float) Math.toRadians(tick * 0.5)));
		}
		Vector3f direction = up(view.frame(1));
		double angle = Math.toDegrees(Math.atan2(-direction.x, direction.y));
		assertTrue(angle > 87 && angle < 90, "Sustained movement must still follow the planet");
	}

	@Test
	void settlingAndRenderSamplingCannotCauseIdleDrift() {
		GravityView view = new GravityView();
		Quaternionf target = new Quaternionf().rotationXYZ(0.4F, -0.7F, 0.3F);
		view.reset(target);
		Quaternionf initial = view.frame(1);
		for (int tick = 0; tick < 1000; tick++) {
			for (int frame = 0; frame < 12; frame++) {
				view.frame(frame / 12.0F);
			}
			view.tick(target);
		}
		assertTrue(view.frame(1).equals(initial, 1.0E-6F));
	}

	@Test
	void dampingIsIndependentOfTheWorldCoordinateAxes() {
		GravityView view = new GravityView();
		GravityView rotated = new GravityView();
		Quaternionf axes = new Quaternionf().rotationXYZ(0.8F, -1.2F, 1.4F);
		view.reset(new Quaternionf());
		rotated.reset(axes);
		for (int tick = 0; tick < 60; tick++) {
			Quaternionf target = new Quaternionf().rotationXYZ(tick * 0.01F, 0, tick * -0.02F);
			view.tick(target);
			rotated.tick(new Quaternionf(axes).mul(target));
			for (float partial : new float[] {0, 0.25F, 0.5F, 0.75F, 1}) {
				assertTrue(rotated.frame(partial).equals(new Quaternionf(axes).mul(view.frame(partial)), 1.0E-5F));
			}
		}
	}

	@Test
	void gravityCannotAddYawAndAReversalRemainsFinite() {
		GravityView view = new GravityView();
		view.reset(new Quaternionf());
		view.tick(new Quaternionf().rotationY(2.0F));
		assertTrue(view.frame(1).equals(new Quaternionf(), 1.0E-6F));
		Quaternionf reversed = new Quaternionf().rotationX((float) Math.PI);
		for (int tick = 0; tick < 80; tick++) {
			view.tick(reversed);
			assertTrue(view.frame(1).isFinite());
		}
		assertTrue(up(view.frame(1)).distance(new Vector3f(0, -1, 0)) < 1.0E-5);
	}

	@Test
	void obliqueSurfaceHandoffsBoundScreenRollAndStillSettle() {
		GravityView view = new GravityView(0.18);
		Quaternionf from = new Quaternionf().rotationTo(0, 1, 0, 1, 0, 0);
		Quaternionf target = new Quaternionf().rotationTo(0, 1, 0, 0, 0, 1);
		Vector3f look = new Vector3f(0.94F, -0.342F, 0).normalize();
		view.reset(from);
		Vector3f previous = screenUp(view.frame(1), look);
		for (int tick = 0; tick < 160; tick++) {
			view.tick(target, look, Math.toRadians(2.5));
			Vector3f current = screenUp(view.frame(1), look);
			assertTrue(previous.angle(current) < Math.toRadians(2.51), "An oblique handoff amplified the screen roll");
			for (float partial : new float[] {0, 0.25F, 0.5F, 0.75F, 1}) {
				assertTrue(previous.angle(screenUp(view.frame(partial), look)) < Math.toRadians(2.51));
			}
			previous = current;
		}
		assertTrue(up(view.frame(1)).distance(up(target)) < 1.0E-5, "Bounded leveling never reached the new face");
	}

	@Test
	void levelingCanCrossAViewingPoleWithoutAnUpsideDownSnap() {
		GravityView view = new GravityView(0.18);
		Vector3f look = new Vector3f(1, 1, 0).normalize();
		Quaternionf target = new Quaternionf().rotationTo(0, 1, 0, 1, 0, 0);
		view.reset(new Quaternionf());
		Vector3f previous = screenUp(view.frame(1), look);
		for (int tick = 0; tick < 240; tick++) {
			view.tick(target, look, Math.toRadians(2.5));
			Vector3f current = screenUp(view.frame(1), look);
			assertTrue(current.isFinite());
			assertTrue(previous.angle(current) < Math.toRadians(2.51), "Leveling flipped as its normal crossed the look");
			previous = current;
		}
		assertTrue(up(view.frame(1)).distance(up(target)) < 1.0E-5);
	}

	private static Vector3f screenUp(Quaternionf frame, Vector3f look) {
		Vector3f normal = up(frame);
		return normal.fma(-normal.dot(look), look).normalize();
	}
}
