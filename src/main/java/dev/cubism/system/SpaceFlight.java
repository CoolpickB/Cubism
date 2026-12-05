package dev.cubism.system;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamCrossing;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Elytra flight in space, the way to travel from one planet to another. In the space region the frame is the cube
 * frame, so the vanilla glide would pull toward the bottom of the UP face. Here the glide feels the pull of the planet
 * instead, with a drag that fades out with it: past the exosphere a glider keeps its speed. A rocket there pushes along
 * the look with no top speed of 1.5 blocks a tick, up to {@link #MAX_SPEED}, so a few rockets carry a glider to the next
 * planet, and a rocket fired the other way brakes.
 */
public final class SpaceFlight {
	/** Blocks per tick that a rocket adds each tick along the look, in weightless space. */
	private static final double THRUST = 0.12;
	/** The top speed of a rocket in space, in blocks per tick: 80 blocks a second. */
	public static final double MAX_SPEED = 4.0;
	/** The vanilla glide keeps this share of its speed each tick under the full pull. */
	private static final double FULL_DRAG = 0.99;
	/** Under this share of the full pull, space counts as weightless for a rocket. */
	private static final double WEIGHTLESS = 0.05;

	private SpaceFlight() {}

	/**
	 * The movement of a glide in space after one tick, or null outside space, where the vanilla glide runs. The pull of
	 * the planet replaces the vanilla gravity and lift, and the drag is as strong as the share of the pull.
	 */
	public static @Nullable Vec3 glide(LivingEntity entity, Vec3 movement, double gravity) {
		SeamLayout layout = SeamLayout.of(entity.level());
		Vec3 pull = layout == null ? null : SeamCrossing.spacePull(layout, entity);
		return pull == null ? null : glideStep(movement, pull, gravity);
	}

	/** One tick of a glide under a pull of space, whose length is the share of the full pull. */
	public static Vec3 glideStep(Vec3 movement, Vec3 pull, double gravity) {
		double share = Math.min(1.0, pull.length());
		double drag = 1.0 - (1.0 - FULL_DRAG) * share;
		return movement.add(pull.scale(gravity)).scale(drag);
	}

	/** The movement of a glider that a rocket pushes in weightless space, or null where the vanilla rocket runs. */
	public static @Nullable Vec3 boost(LivingEntity glider) {
		SeamLayout layout = SeamLayout.of(glider.level());
		Vec3 pull = layout == null ? null : SeamCrossing.spacePull(layout, glider);
		return pull == null || !weightless(pull) ? null : thrustStep(glider.getDeltaMovement(), glider.getLookAngle());
	}

	/** True where a pull of space is weak enough that a rocket uses the thrust of space. */
	public static boolean weightless(Vec3 pull) {
		return pull.length() < WEIGHTLESS;
	}

	/** One tick of rocket thrust in weightless space, along a look of length 1. */
	public static Vec3 thrustStep(Vec3 movement, Vec3 look) {
		Vec3 pushed = movement.add(look.scale(THRUST));
		double speed = pushed.length();
		return speed > MAX_SPEED ? pushed.scale(MAX_SPEED / speed) : pushed;
	}
}
