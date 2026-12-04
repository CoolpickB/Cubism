package dev.cubism.cube;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Ground-normal attraction with uniform-cube strength and a separate, smooth eye/free-flight reference. */
public final class CubeGravity {
	private final SeamLayout layout;

	CubeGravity(SeamLayout layout) {
		this.layout = layout;
	}

	/** Blocks between the box corners of the storage top and the exosphere, so the sphere holds the whole box. */
	private static final double EXOSPHERE_CORNER_GAP = 20.0;
	/** Gameplay atmosphere tapers to vacuum over this distance; gravity is independent of air density. */
	private static final double EXOSPHERE_FADE = 120.0;
	/**
	 * Acceleration toward the local ground, relative to ordinary Minecraft gravity. Preserve the field's full
	 * strength without its sideways pull. Space uses the nearest cube face; a face region uses its supporting plane.
	 * Null means outside the cube's regions; zero means a genuine absence of gravity.
	 */
	public @Nullable Vec3 accelerationAt(double x, double y, double z) {
		Vec3 field = this.fieldAt(x, y, z);
		if (field == null || field.lengthSqr() == 0.0) {
			return field;
		}
		double strength = field.length();
		if (this.layout.regionAt(Mth.floor(x), Mth.floor(z)) != SeamLayout.SPACE) {
			return new Vec3(0.0, -strength, 0.0);
		}
		Vec3 p = this.layout.cubeOffset(SeamLayout.SPACE, x, y, z);
		return this.layout.faceDown(SeamLayout.dominantFace(p.x, p.y, p.z)).scale(strength);
	}

	/** The analytic field in storage axes, retained for strength and continuous body/eye/camera orientation. */
	public @Nullable Vec3 fieldAt(double x, double y, double z) {
		int region = this.layout.regionAt(Mth.floor(x), Mth.floor(z));
		if (region < 0) {
			return null;
		}
		Vec3 p = this.layout.cubeOffset(region, x, y, z);
		Vec3 pull = this.inCube(p.x, p.y, p.z);
		int[] m = this.layout.rotation(region);
		return new Vec3(
			m[0] * pull.x + m[3] * pull.y + m[6] * pull.z,
			m[1] * pull.x + m[4] * pull.y + m[7] * pull.z,
			m[2] * pull.x + m[5] * pull.y + m[8] * pull.z
		);
	}

	/** The radius of the exosphere: the sphere around the box of the storage top, {@link #EXOSPHERE_CORNER_GAP} past its corners. */
	public double exosphereRadius() {
		return Math.sqrt(3.0) * this.layout.stratosphereTop() + EXOSPHERE_CORNER_GAP;
	}

	/** Analytic reference field: its strength approaches inverse-square attraction in space. */
	public Vec3 inCube(double cx, double cy, double cz) {
		double radius = this.layout.radius;
		CuboidGravity.Pull pull = CuboidGravity.sample(cx / radius, cy / radius, cz / radius);
		return new Vec3(pull.x(), pull.y(), pull.z());
	}

	/** A smooth gameplay air-density proxy in cube axes, identical on either side of a storage handoff. */
	public double airDensity(double cx, double cy, double cz) {
		double distance = Math.sqrt(cx * cx + cy * cy + cz * cz);
		double t = this.layout.hasSpace() ? Mth.clamp((distance - this.exosphereRadius()) / EXOSPHERE_FADE, 0.0, 1.0) : 0.0;
		return 1.0 - t * t * (3.0 - 2.0 * t);
	}

	/** Smooth unit down for orientation, independent of the ground-normal force applied to motion. */
	public @Nullable Vec3 directionAt(double x, double y, double z) {
		Vec3 pull = this.fieldAt(x, y, z);
		return pull == null || pull.lengthSqr() == 0.0 ? null : pull.scale(1.0 / pull.length());
	}
}
