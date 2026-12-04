package dev.cubism.gravity;

import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

public interface GravityEntityAccess {
	/**
	 * The physical pull in units of vanilla gravity, including its strength, or null outside a cube level.
	 */
	@Nullable Vec3 cubism$edgePull();

	/** The rotation into storage axes while flight temporarily simulates velocity in its local gravity frame. */
	@Nullable Quaternionf cubism$physicsFrame();

	void cubism$setPhysicsFrame(@Nullable Quaternionf frame);

	/** Last meaningful down in cube axes, retained at an actual zero of the field. */
	@Nullable Vec3 cubism$lastDown();

	void cubism$setLastDown(Vec3 down);

	/** The face that the entity left for space, or -1. A Steadfast lock in space keeps the down of that face. */
	int cubism$spaceFace();

	void cubism$setSpaceFace(int face);
}
