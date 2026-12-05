package dev.cubism.system;

import dev.cubism.cube.SeamLayout;
import dev.cubism.time.CubeTime;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.SplittableRandom;

/**
 * The planets of a cube world on their orbits about the sun, and the frames that join their spaces.
 *
 * <p>The system frame has the sun at its origin and the plane of the orbits as its XY plane. Each orbit is a circle,
 * tilted a few degrees out of that plane, and the planets move slowly along them over the days. Each planet keeps the
 * cube frame of its own level. Its frame is placed in the system so that the sun stands where {@link CubeTime} puts it:
 * the plane of the orbits is normal to the axis of the cube, and the sun is in {@link CubeTime#sunDirection} at the
 * clock time. Thus the sun, the sky and the travel between planets all agree.
 *
 * <p>Distances are shorter than a real solar system so that a flight from one planet to the next takes minutes: an entity
 * past the exosphere moves to the level of another planet where it is nearer to the exosphere of that planet than to that of its own, and the sky
 * draws each planet where the system puts it.
 */
public final class SolarSystem {
	/**
	 * Blocks of open space between the exospheres of two neighbor planets where their orbits are closest, and between the
	 * sun and the exosphere of the inner planet. Each orbit is as far out as the sizes of the two planets need, so a
	 * giant planet does not push small planets so far apart that they cannot be seen or reached.
	 */
	private static final double GAP = 3_000.0;
	/** The days of a year of the innermost planet. The years of the outer planets are longer, as Kepler's third law has it. */
	private static final double INNER_YEAR_DAYS = 12.0;
	/** The largest tilt of an orbit out of the plane of the others, in degrees. */
	private static final double MAX_TILT_DEGREES = 7.0;
	private static final long ORBIT_SALT = 0x5EEDF00DCAFEL;

	private static volatile @Nullable SolarSystem client;
	private static volatile @Nullable SolarSystem server;

	/**
	 * One planet on its orbit.
	 *
	 * @param slot the place of the orbit from the sun, from 0
	 * @param planetRadius the radius of the cube of the planet, in blocks
	 * @param extent the radius of the exosphere of the planet, the sphere that holds its whole cube and air, in blocks
	 * @param distance the radius of the orbit, in blocks
	 * @param tilt the angle of the orbit out of the plane of the system, in radians
	 * @param node the direction in the plane of the system about which the orbit tilts, in radians
	 * @param phase the angle along the orbit at clock time 0, in radians
	 * @param yearTicks the clock ticks of one orbit
	 */
	public record Orbit(
		ResourceKey<Level> dimension, int slot, int planetRadius, double extent, double distance, double tilt, double node, double phase, double yearTicks
	) {
		public static final StreamCodec<ByteBuf, Orbit> STREAM_CODEC = new StreamCodec<>() {
			@Override
			public Orbit decode(ByteBuf buffer) {
				return new Orbit(
					ResourceKey.streamCodec(Registries.DIMENSION).decode(buffer), ByteBufCodecs.VAR_INT.decode(buffer), ByteBufCodecs.VAR_INT.decode(buffer),
					buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble()
				);
			}

			@Override
			public void encode(ByteBuf buffer, Orbit orbit) {
				ResourceKey.streamCodec(Registries.DIMENSION).encode(buffer, orbit.dimension);
				ByteBufCodecs.VAR_INT.encode(buffer, orbit.slot);
				ByteBufCodecs.VAR_INT.encode(buffer, orbit.planetRadius);
				buffer.writeDouble(orbit.extent);
				buffer.writeDouble(orbit.distance);
				buffer.writeDouble(orbit.tilt);
				buffer.writeDouble(orbit.node);
				buffer.writeDouble(orbit.phase);
				buffer.writeDouble(orbit.yearTicks);
			}
		};

		/** The position of the planet in the system frame at a clock time, in blocks. */
		public Vector3d position(double ticks) {
			double angle = this.phase + 2.0 * Math.PI * (ticks / this.yearTicks);
			Vector3d flat = new Vector3d(Math.cos(angle), Math.sin(angle), 0.0).mul(this.distance);
			// The orbit turns about the line through the sun in the direction of the node.
			return flat.rotateAxis(this.tilt, Math.cos(this.node), Math.sin(this.node), 0.0);
		}
	}

	public static final StreamCodec<ByteBuf, SolarSystem> STREAM_CODEC = Orbit.STREAM_CODEC.apply(ByteBufCodecs.list()).map(SolarSystem::new, system -> system.orbits);

	private final List<Orbit> orbits;

	public SolarSystem(List<Orbit> orbits) {
		this.orbits = List.copyOf(orbits);
	}

	public List<Orbit> orbits() {
		return this.orbits;
	}

	public @Nullable Orbit orbit(ResourceKey<Level> dimension) {
		for (Orbit orbit : this.orbits) {
			if (orbit.dimension.equals(dimension)) {
				return orbit;
			}
		}
		return null;
	}

	/**
	 * The solar system of a server: each cube level with space is a planet. The planets take their slots in the order of
	 * {@link PlanetPlace#orbit}, so that two planets that a data pack gave the same orbit still get two. The tilt, the
	 * node and the phase of an orbit come from the seed of its planet, so the same world always has the same sky.
	 */
	public static SolarSystem of(MinecraftServer server) {
		List<Planet> planets = new ArrayList<>();
		long worldSeed = server.overworld().getSeed();
		for (ServerLevel level : server.getAllLevels()) {
			SeamLayout layout = SeamLayout.of(level);
			if (layout != null && layout.hasSpace()) {
				PlanetPlace place = PlanetPlace.of(level.getChunkSource().getGenerator());
				planets.add(new Planet(level.dimension(), place.orbit(), layout.radius, layout.gravity.exosphereRadius(), place.seed().orElse(worldSeed)));
			}
		}
		return layout(planets);
	}

	/**
	 * A planet before it has an orbit.
	 *
	 * @param orbit the wished place, see {@link PlanetPlace#orbit}
	 * @param radius the radius of its cube, in blocks
	 * @param extent the radius of its exosphere, in blocks
	 * @param seed the seed that its tilt, node and phase come from
	 */
	public record Planet(ResourceKey<Level> dimension, int orbit, int radius, double extent, long seed) {}

	/** The orbits of planets, from the sun out. */
	public static SolarSystem layout(List<Planet> planets) {
		List<Planet> sorted = new ArrayList<>(planets);
		sorted.sort(Comparator.comparingInt(Planet::orbit)
			.thenComparing(planet -> !planet.dimension().equals(Level.OVERWORLD))
			.thenComparing(planet -> planet.dimension().identifier().toString()));
		List<Orbit> orbits = new ArrayList<>();
		// Two orbits are closest where the planets line up with the sun, and then their exospheres are GAP apart. A tilt
		// does not bring them closer: no point of one circle is nearer the other than the difference of their radii.
		double distance = 0.0;
		double previousExtent = 0.0;
		for (int slot = 0; slot < sorted.size(); slot++) {
			Planet planet = sorted.get(slot);
			distance += previousExtent + GAP + planet.extent();
			previousExtent = planet.extent();
			SplittableRandom random = new SplittableRandom(planet.seed() ^ ORBIT_SALT);
			double tilt = Math.toRadians(random.nextDouble() * MAX_TILT_DEGREES);
			double node = random.nextDouble() * 2.0 * Math.PI;
			double phase = random.nextDouble() * 2.0 * Math.PI;
			double year = INNER_YEAR_DAYS * Math.pow(slot + 1, 1.5) * CubeTime.DAY_TICKS;
			orbits.add(new Orbit(planet.dimension(), slot, planet.radius(), planet.extent(), distance, tilt, node, phase, year));
		}
		return new SolarSystem(orbits);
	}

	/** The open space between the exospheres of two neighbor planets where they pass closest, in blocks. */
	public static double gap() {
		return GAP;
	}

	/** The largest tilt of an orbit, in radians. */
	public static double maxTilt() {
		return Math.toRadians(MAX_TILT_DEGREES);
	}

	/**
	 * The rotation from the system frame into the cube frame of a planet at a clock time. The planet sees the sun in
	 * {@link CubeTime#sunDirection}, and the normal of the plane of the system along the axis of its cube.
	 */
	public static Matrix3d toCube(Orbit planet, double ticks) {
		Vector3d at = planet.position(ticks);
		// The sun as the planet sees it, in the plane of the system. A small tilt of the orbit does not move it.
		Vector3d sunSystem = new Vector3d(-at.x, -at.y, 0.0).normalize();
		Vector3d normalSystem = new Vector3d(0.0, 0.0, 1.0);
		Vector3d sideSystem = normalSystem.cross(sunSystem, new Vector3d());
		double[] sun = CubeTime.sunDirection(ticks);
		double[] axis = CubeTime.axis();
		Vector3d sunCube = new Vector3d(sun[0], sun[1], sun[2]);
		Vector3d normalCube = new Vector3d(axis[0], axis[1], axis[2]);
		Vector3d sideCube = normalCube.cross(sunCube, new Vector3d());
		// Columns are the cube directions of the system axes sun, side and normal; the transpose of the system basis
		// takes a system vector onto those axes first.
		Matrix3d cube = new Matrix3d(sunCube, sideCube, normalCube);
		Matrix3d system = new Matrix3d(sunSystem, sideSystem, normalSystem).transpose();
		return cube.mul(system);
	}

	/** A position about the center of planet {@code from}, in its cube frame, as a position about the center of {@code to}. */
	public static Vector3d between(Orbit from, Orbit to, Vector3d cube, double ticks) {
		Vector3d system = toCube(from, ticks).transpose().transform(new Vector3d(cube)).add(from.position(ticks));
		return toCube(to, ticks).transform(system.sub(to.position(ticks)));
	}

	/** The rotation that turns a direction in the cube frame of {@code from} into the cube frame of {@code to}. */
	public static Matrix3d turn(Orbit from, Orbit to, double ticks) {
		return toCube(to, ticks).mul(toCube(from, ticks).transpose());
	}

	/**
	 * The planet that an entity at a position about the center of {@code from} belongs to, when it is nearer to the exosphere of that
	 * planet than to the exosphere of {@code from} by {@code margin} blocks, or null. The margin keeps an entity from going back at once.
	 */
	public @Nullable Orbit nearer(Orbit from, Vector3d cube, double ticks, double margin) {
		// Distances count from the exospheres, not the centers: the center of a giant planet is far inside it, and the
		// half way between two centers can be deep in its sky or past its surface.
		double own = cube.length() - from.extent();
		Orbit best = null;
		double bestDistance = own - margin;
		for (Orbit other : this.orbits) {
			if (other == from) {
				continue;
			}
			double distance = between(from, other, cube, ticks).length() - other.extent();
			if (distance < bestDistance) {
				bestDistance = distance;
				best = other;
			}
		}
		return best;
	}

	public static Vec3 vec3(Vector3d v) {
		return new Vec3(v.x, v.y, v.z);
	}

	public static Vector3d vector(Vec3 v) {
		return new Vector3d(v.x, v.y, v.z);
	}

	/** The system of the running server, made when it is first read and cleared when the server stops. */
	public static @Nullable SolarSystem server() {
		return server;
	}

	public static SolarSystem server(MinecraftServer minecraftServer) {
		SolarSystem system = server;
		if (system == null) {
			system = of(minecraftServer);
			server = system;
		}
		return system;
	}

	public static void clearServer() {
		server = null;
	}

	/** The system that the server sent to this client, or null. */
	public static @Nullable SolarSystem client() {
		return client;
	}

	public static void setClient(@Nullable SolarSystem system) {
		client = system;
	}
}
