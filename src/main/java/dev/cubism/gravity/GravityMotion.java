package dev.cubism.gravity;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamContact;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/** The shared physical pull, including locks, flight coordinates and contact with a supporting face. */
public final class GravityMotion {
	/** A corner needs sqrt(2) times the normal force. The small margin also covers storage handoff tolerances. */
	private static final double ORDINARY_GROUND_GRIP = 1.5;

	private GravityMotion() {}

	/** In the coordinates in which the entity is currently simulating its velocity; null outside a cube level. */
	public static @Nullable Vec3 pull(Entity entity) {
		SeamLayout layout = SeamLayout.of(entity.level());
		if (layout == null) {
			return null;
		}
		Vec3 pull = storagePull(layout, entity, entity.getBoundingBox().getCenter(), false);
		return inPhysicsFrame(entity, pull);
	}

	/**
	 * Absolute acceleration, applied once by the caller. Slow falling scales the field deliberately; an item's
	 * smaller vanilla constant only affects its surface acceleration, not the mass of the planet in vacuum.
	 */
	public static @Nullable Vec3 acceleration(Entity entity, double effectiveGravity) {
		SeamLayout layout = SeamLayout.of(entity.level());
		Vec3 center = entity.getBoundingBox().getCenter();
		int region = layout == null ? -1 : layout.regionAt(Mth.floor(center.x), Mth.floor(center.z));
		if (region < 0) {
			return null;
		}
		double base = entity.getGravity();
		if (base == 0.0 || effectiveGravity == 0.0) {
			return Vec3.ZERO;
		}
		int lock = GravityLock.lockFace(layout, entity);
		Vec3 acceleration = lock >= 0
			? (region == SeamLayout.SPACE ? layout.faceDown(lock) : new Vec3(0.0, -1.0, 0.0)).scale(effectiveGravity)
			: layout.gravity.forceAt(center.x, center.y, center.z, base).scale(effectiveGravity / base);
		return inPhysicsFrame(entity, acceleration);
	}

	private static @Nullable Vec3 inPhysicsFrame(Entity entity, @Nullable Vec3 pull) {
		Quaternionf frame = ((GravityEntityAccess) entity).cubism$physicsFrame();
		if (pull != null && frame != null) {
			Vector3f local = new Quaternionf(frame).conjugate().transform(new Vector3f((float) pull.x, (float) pull.y, (float) pull.z));
			return new Vec3(local.x, local.y, local.z);
		}
		return pull;
	}

	private static @Nullable Vec3 storagePull(SeamLayout layout, Entity entity, Vec3 center, boolean orientation) {
		int region = layout.regionAt(Mth.floor(center.x), Mth.floor(center.z));
		if (region < 0) {
			return null;
		}
		int lock = GravityLock.lockFace(layout, entity);
		if (lock >= 0) {
			return region == SeamLayout.SPACE ? layout.faceDown(lock) : new Vec3(0.0, -1.0, 0.0);
		}
		return orientation ? layout.gravity.fieldAt(center.x, center.y, center.z)
			: layout.gravity.accelerationAt(center.x, center.y, center.z);
	}

	/** Eye/free-flight up target; the client smooths the reference and retains its history across storage changes. */
	public static Vec3 down(Entity entity, Vec3 center) {
		SeamLayout layout = SeamLayout.of(entity.level());
		Vec3 pull = layout == null ? null : storagePull(layout, entity, center, true);
		if (pull == null) {
			return new Vec3(0.0, -1.0, 0.0);
		}
		GravityEntityAccess access = (GravityEntityAccess) entity;
		int region = layout.regionAt(Mth.floor(center.x), Mth.floor(center.z));
		int[] m = layout.rotation(region);
		if (pull.lengthSqr() > 0.0) {
			Vec3 down = pull.scale(1.0 / pull.length());
			// Keep the history at the current tick, rather than at a render's interpolated position.
			if (center.distanceToSqr(entity.getBoundingBox().getCenter()) < 1.0E-12) {
				access.cubism$setLastDown(new Vec3(m[0] * down.x + m[1] * down.y + m[2] * down.z,
					m[3] * down.x + m[4] * down.y + m[5] * down.z, m[6] * down.x + m[7] * down.y + m[8] * down.z));
			}
			return down;
		}
		Vec3 last = access.cubism$lastDown();
		return last == null ? new Vec3(0.0, -1.0, 0.0) : new Vec3(
			m[0] * last.x + m[3] * last.y + m[6] * last.z,
			m[1] * last.x + m[4] * last.y + m[7] * last.z,
			m[2] * last.x + m[5] * last.y + m[8] * last.z);
	}

	/** Air resistance and ordinary air steering vanish in vacuum, while gravitational attraction continues. */
	public static double airDensity(Entity entity) {
		SeamLayout layout = SeamLayout.of(entity.level());
		Vec3 center = entity.getBoundingBox().getCenter();
		int face = layout == null ? -1 : layout.regionAt(Mth.floor(center.x), Mth.floor(center.z));
		if (face < 0) {
			return 1.0;
		}
		Vec3 cube = layout.cubeOffset(face, center.x, center.y, center.z);
		return layout.gravity.airDensity(cube.x, cube.y, cube.z);
	}

	/** Air-only damping for items, projectiles and off-track vehicles. Fluid and contact friction remain physical. */
	public static float airDrag(Entity entity, float drag) {
		return entity.onGround() || entity.isInWater() || entity.isInLava() ? drag
			: (float) Math.pow(drag, airDensity(entity));
	}

	/**
	 * Ground traction balances lateral gravity while walking and braking, within the block's grip limit. Vanilla
	 * block friction then dissipates movement and knockback. Requiring near-zero speed before allowing support let
	 * gravity replenish the remaining movement forever, so a downhill walker or a landing never came to rest.
	 * The supporting normal is the storage face's up, matching Minecraft's collision box; the camera's up can differ.
	 */
	public static Vec3 supported(Entity entity, Vec3 pull, Vec3 velocity) {
		// A jump or bounce can leave support before the next move clears onGround.
		if (!entity.onGround() || velocity.y > 1.0E-7
			|| ((GravityEntityAccess) entity).cubism$physicsFrame() != null) {
			return pull;
		}
		BlockPos below = BlockPos.containing(entity.getX(), entity.getY() - 0.2, entity.getZ());
		float friction = SeamContact.acting(entity.level(), below, entity.level().getBlockState(below)).getBlock().getFriction();
		return groundPull(pull, groundGrip(friction));
	}

	/** Ordinary blocks (.6) hold the full 54.7-degree corner tilt; slippery blocks retain proportionally less grip. */
	static double groundGrip(float friction) {
		return ORDINARY_GROUND_GRIP * Math.max(0.0, (1.0 - friction) / 0.4);
	}

	static Vec3 groundPull(Vec3 pull, double grip) {
		return pull.y < 0.0 && pull.horizontalDistance() <= -pull.y * grip + 1.0E-8
			? new Vec3(0.0, pull.y, 0.0) : pull;
	}

	/** Reach the requested upward jump speed without rotating or discarding the body's existing sideways velocity. */
	public static Vec3 jump(Vec3 before, double speed, Vec3 down) {
		Vec3 up = down.lengthSqr() < 1.0E-16 ? new Vec3(0.0, 1.0, 0.0) : down.scale(-1.0 / down.length());
		return before.add(up.scale(Math.max(0.0, speed - before.dot(up))));
	}

	/** Air drag distinguishes motion along gravity from sideways motion, independent of the storage face. */
	public static Vec3 drag(Vec3 movement, Vec3 down, double sideways, double vertical) {
		double squared = down.lengthSqr();
		return squared < 1.0E-16 ? movement.scale(sideways)
			: movement.scale(sideways).add(down.scale(movement.dot(down) / squared * (vertical - sideways)));
	}
}
