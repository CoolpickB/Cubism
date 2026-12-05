package dev.cubism.client;

import dev.cubism.cube.CubeSurface;
import dev.cubism.cube.SeamLayout;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** The original rounded-face camera reference. This is a visual surface normal, independent of gravity. */
final class ClassicFaceCamera {
	private static final double MIN_TURN_RADIUS = 12.0;
	private static final double FLIGHT_RADIUS_RATE = 0.5;
	private static final double TILT_OFF_RADIUS = 2.0;

	private ClassicFaceCamera() {}

	static Quaternionf frame(SeamLayout layout, int face, Vec3 center, Vec3 groundOffset,
							boolean tilt, float wide, float flight) {
		double radius = Math.max(MIN_TURN_RADIUS, layout.edgeRounding());
		Quaternionf ground = at(layout, center.add(groundOffset), tilt ? radius : TILT_OFF_RADIUS);
		float blend = tilt ? wide : flight;
		if (blend <= 0.0F) {
			return ground;
		}
		Vec3 cube = layout.cubeOffset(face, center.x, center.y, center.z);
		double height = Math.max(Math.abs(cube.x), Math.max(Math.abs(cube.y), Math.abs(cube.z)));
		double airRadius = wide > 0.0F ? radius + FLIGHT_RADIUS_RATE * Math.max(0.0, height - layout.radius) : radius;
		return ground.slerp(at(layout, center, airRadius), blend * blend * (3.0F - 2.0F * blend));
	}

	private static Quaternionf at(SeamLayout layout, Vec3 point, double radius) {
		Vec3 down = CubeSurface.down(layout, point.x, point.y, point.z, radius);
		return down == null ? new Quaternionf()
			: new Quaternionf().rotationTo(0.0F, 1.0F, 0.0F, (float) -down.x, (float) -down.y, (float) -down.z);
	}
}
