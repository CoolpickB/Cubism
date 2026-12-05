package dev.cubism.system;

import dev.cubism.cube.SeamLayout;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

/**
 * Flight from one planet to another. Each planet is a level, and the space of each level is around its own planet. An
 * entity far out in space moves to the level of the planet that it is nearer to, at the same place in the solar
 * system, with its velocity and look turned into the frame of that planet. The sky draws every planet where the
 * system puts it (see {@link SolarSystem}), so an entity that flies toward a planet in its sky arrives there.
 */
public final class SpaceTravel {
	/** Ticks between two checks. A fast flight moves a few blocks past the line between them, which shows no jump. */
	private static final int CHECK_TICKS = 5;
	/**
	 * Blocks nearer to another planet than to its own that an entity must be to move there. An entity that turns back
	 * goes this far again before it returns, so it does not move to and fro.
	 */
	private static final double MARGIN = 256.0;
	private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("cubism");

	private SpaceTravel() {}

	public static void tick(ServerLevel level) {
		if (level.getGameTime() % CHECK_TICKS != 0) {
			return;
		}
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null || !layout.hasSpace()) {
			return;
		}
		SolarSystem system = SolarSystem.server(level.getServer());
		SolarSystem.Orbit here = system.orbit(level.dimension());
		if (here == null || system.orbits().size() < 2) {
			return;
		}
		double exosphere = layout.gravity.exosphereRadius();
		List<Entity> far = new ArrayList<>();
		for (Entity entity : level.getAllEntities()) {
			// A passenger goes with its vehicle.
			if (!entity.isPassenger() && !entity.isRemoved()
				&& layout.regionAt(Mth.floor(entity.getX()), Mth.floor(entity.getZ())) == SeamLayout.SPACE) {
				far.add(entity);
			}
		}
		double ticks = level.getDefaultClockTime();
		for (Entity entity : far) {
			Vector3d cube = SolarSystem.vector(layout.cubeOffset(SeamLayout.SPACE, entity.getX(), entity.getY(), entity.getZ()));
			if (cube.length() < exosphere + MARGIN) {
				continue;
			}
			SolarSystem.Orbit to = system.nearer(here, cube, ticks, MARGIN);
			ServerLevel target = to == null ? null : level.getServer().getLevel(to.dimension());
			SeamLayout targetLayout = target == null ? null : SeamLayout.of(target);
			if (targetLayout == null) {
				continue;
			}
			Vector3d at = SolarSystem.between(here, to, cube, ticks);
			Matrix3d turn = SolarSystem.turn(here, to, ticks);
			// The cube position of SeamLayout#cubeToStorage has the center of the cube at the center of a block.
			Vec3 position = targetLayout.cubeToStorage(at.x + 0.5, at.y + 0.5, at.z + 0.5);
			// Far planets of a system with giants can be farther than the space region of a level reaches.
			if (targetLayout.regionAt(Mth.floor(position.x), Mth.floor(position.z)) != SeamLayout.SPACE) {
				continue;
			}
			Vec3 velocity = SolarSystem.vec3(turn.transform(SolarSystem.vector(entity.getDeltaMovement())));
			Vec3 look = SolarSystem.vec3(turn.transform(SolarSystem.vector(entity.getLookAngle())));
			float yRot = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
			float xRot = (float) Math.toDegrees(-Math.asin(Mth.clamp(look.y, -1.0, 1.0)));
			LOGGER.debug("{} flies from {} to {}, {} blocks from its center", entity, level.dimension().identifier(), to.dimension().identifier(), Math.round(at.length()));
			entity.teleport(new TeleportTransition(target, position, velocity, yRot, xRot, TeleportTransition.DO_NOTHING));
		}
	}
}
