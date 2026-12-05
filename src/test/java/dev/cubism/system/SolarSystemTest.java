package dev.cubism.system;

import dev.cubism.cube.CubePlanetMath;
import dev.cubism.cube.SeamLayout;
import dev.cubism.time.CubeTime;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.joml.Matrix3d;
import org.joml.Vector3d;
import dev.cubism.GameBootstrap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(GameBootstrap.class)
class SolarSystemTest {
	private static final double EPSILON = 1.0E-9;
	private static final double MARGIN = 256.0;
	private static final ResourceKey<Level> MARS = planet("planet_1");
	private static final ResourceKey<Level> VENUS = planet("planet_2");

	private static ResourceKey<Level> planet(String path) {
		return ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath("cubism", path));
	}

	/** The exosphere of a real cube of a size, as the server measures it. */
	private static double extent(int diameterChunks) {
		return SeamLayout.of(new SeamLayout.Spec(
			diameterChunks, CubePlanetMath.DEFAULT_EDGE_ROUNDING, CubePlanetMath.DEFAULT_DEEPSLATE_DEPTH, CubePlanetMath.DEFAULT_CORE_DEPTH, false
		)).gravity.exosphereRadius();
	}

	private static SolarSystem.Planet planet(ResourceKey<Level> dimension, int orbit, int diameterChunks, long seed) {
		return new SolarSystem.Planet(dimension, orbit, CubePlanetMath.getRadiusBlocks(diameterChunks), extent(diameterChunks), seed);
	}

	private static SolarSystem smallSystem() {
		return SolarSystem.layout(List.of(planet(Level.OVERWORLD, 0, 24, 1L), planet(MARS, 1, 24, 2L), planet(VENUS, 2, 12, 3L)));
	}

	@ParameterizedTest
	@ValueSource(doubles = {0.0, 1234.0, 6000.0, 18000.0, 24000.0 * 7, 24000.0 * 300})
	void eachPlanetFrameIsARotation(double ticks) {
		for (SolarSystem.Orbit orbit : smallSystem().orbits()) {
			Matrix3d toCube = SolarSystem.toCube(orbit, ticks);
			assertEquals(1.0, toCube.determinant(), EPSILON, "a rotation keeps the handedness");
			Matrix3d product = new Matrix3d(toCube).mul(new Matrix3d(toCube).transpose());
			assertTrue(product.equals(new Matrix3d(), EPSILON), "a rotation keeps lengths: " + product);
		}
	}

	@ParameterizedTest
	@ValueSource(doubles = {0.0, 1234.0, 6000.0, 18000.0, 24000.0 * 7, 24000.0 * 300})
	void eachPlanetSeesTheSunWhereCubeTimePutsIt(double ticks) {
		for (SolarSystem.Orbit orbit : smallSystem().orbits()) {
			Vector3d at = orbit.position(ticks);
			Vector3d sun = SolarSystem.toCube(orbit, ticks).transform(new Vector3d(-at.x, -at.y, 0.0).normalize());
			double[] expected = CubeTime.sunDirection(ticks);
			assertEquals(0.0, sun.distance(expected[0], expected[1], expected[2]), EPSILON);
		}
	}

	@Test
	void positionsGoFromOnePlanetToAnotherAndBack() {
		SolarSystem system = smallSystem();
		Vector3d cube = new Vector3d(1000.0, -2000.0, 500.0);
		for (SolarSystem.Orbit from : system.orbits()) {
			for (SolarSystem.Orbit to : system.orbits()) {
				Vector3d back = SolarSystem.between(to, from, SolarSystem.between(from, to, cube, 5000.0), 5000.0);
				assertEquals(0.0, back.distance(cube), 1.0E-6);
			}
		}
	}

	@Test
	void turnMovesDirectionsAsBetweenMovesPositions() {
		SolarSystem system = smallSystem();
		SolarSystem.Orbit a = system.orbits().get(0);
		SolarSystem.Orbit b = system.orbits().get(1);
		double ticks = 9000.0;
		Vector3d position = new Vector3d(400.0, 900.0, -300.0);
		Vector3d step = new Vector3d(3.0, -1.0, 2.0);
		Vector3d moved = SolarSystem.between(a, b, new Vector3d(position).add(step), ticks).sub(SolarSystem.between(a, b, position, ticks));
		assertEquals(0.0, moved.distance(SolarSystem.turn(a, b, ticks).transform(new Vector3d(step))), 1.0E-6);
	}

	@Test
	void orbitsKeepTheirRadiusAndTilt() {
		for (SolarSystem.Orbit orbit : smallSystem().orbits()) {
			for (double ticks = 0.0; ticks < orbit.yearTicks(); ticks += orbit.yearTicks() / 17.0) {
				Vector3d at = orbit.position(ticks);
				assertEquals(orbit.distance(), at.length(), 1.0E-6);
				assertTrue(Math.abs(at.z) <= orbit.distance() * Math.sin(SolarSystem.maxTilt()) + 1.0E-6, "out of the plane by at most the tilt");
			}
		}
	}

	@Test
	void neighborExospheresAreOneGapApart() {
		SolarSystem system = smallSystem();
		List<SolarSystem.Orbit> orbits = system.orbits();
		assertEquals(orbits.getFirst().extent() + SolarSystem.gap(), orbits.getFirst().distance(), EPSILON);
		for (int i = 1; i < orbits.size(); i++) {
			SolarSystem.Orbit inner = orbits.get(i - 1);
			SolarSystem.Orbit outer = orbits.get(i);
			assertEquals(inner.extent() + SolarSystem.gap() + outer.extent(), outer.distance() - inner.distance(), EPSILON);
		}
	}

	@Test
	void aGiantDoesNotPushTheInnerPlanetsApart() {
		SolarSystem withGiant = SolarSystem.layout(List.of(planet(Level.OVERWORLD, 0, 24, 1L), planet(MARS, 1, 24, 2L), planet(VENUS, 2, 62_500, 3L)));
		SolarSystem without = SolarSystem.layout(List.of(planet(Level.OVERWORLD, 0, 24, 1L), planet(MARS, 1, 24, 2L)));
		assertEquals(without.orbit(MARS).distance(), withGiant.orbit(MARS).distance(), EPSILON);
	}

	@Test
	void slotsFollowTheOrbitsWithTheHomePlanetFirstOnATie() {
		SolarSystem system = SolarSystem.layout(List.of(planet(VENUS, 0, 24, 3L), planet(MARS, 2, 24, 2L), planet(Level.OVERWORLD, 0, 24, 1L)));
		assertEquals(List.of(Level.OVERWORLD, VENUS, MARS), system.orbits().stream().map(SolarSystem.Orbit::dimension).toList());
	}

	@Test
	void theSameSeedGivesTheSameSky() {
		assertEquals(smallSystem().orbits(), smallSystem().orbits());
	}

	@Test
	void anEntityMovesToAPlanetPastTheMiddleOfTheGapAndNotBefore() {
		assertCrossing(smallSystem(), Level.OVERWORLD, MARS);
		assertCrossing(SolarSystem.layout(List.of(planet(Level.OVERWORLD, 0, 24, 1L), planet(MARS, 1, 62_500, 2L))), Level.OVERWORLD, MARS);
		assertCrossing(SolarSystem.layout(List.of(planet(Level.OVERWORLD, 0, 62_500, 1L), planet(MARS, 1, 24, 2L))), Level.OVERWORLD, MARS);
	}

	/**
	 * Along the line from planet {@code from} to planet {@code to}: no move inside the first half of the gap between their
	 * exospheres, a move to {@code to} past the margin, and no move back from where the entity arrives.
	 */
	private static void assertCrossing(SolarSystem system, ResourceKey<Level> from, ResourceKey<Level> to) {
		SolarSystem.Orbit a = system.orbit(from);
		SolarSystem.Orbit b = system.orbit(to);
		assertNotNull(a);
		assertNotNull(b);
		for (double ticks : new double[] {0.0, 24000.0 * 3, 24000.0 * 40}) {
			Vector3d toB = SolarSystem.between(b, a, new Vector3d(), ticks);
			double open = toB.length() - a.extent() - b.extent();
			Vector3d direction = new Vector3d(toB).normalize();
			Vector3d early = new Vector3d(direction).mul(a.extent() + open / 2.0);
			assertNull(system.nearer(a, early, ticks, MARGIN), "half way across the gap, the entity stays");
			Vector3d late = new Vector3d(direction).mul(a.extent() + open / 2.0 + MARGIN);
			assertSame(b, system.nearer(a, late, ticks, MARGIN), "a margin past half way, the entity moves");
			Vector3d arrived = SolarSystem.between(a, b, late, ticks);
			assertNull(system.nearer(b, arrived, ticks, MARGIN), "where it arrives, it does not move back");
			assertTrue(arrived.length() > b.extent(), "it arrives outside the exosphere");
		}
	}

	@Test
	void theSystemCrossesTheNetworkUnchanged() {
		SolarSystem system = smallSystem();
		ByteBuf buffer = Unpooled.buffer();
		SolarSystem.STREAM_CODEC.encode(buffer, system);
		assertEquals(system.orbits(), SolarSystem.STREAM_CODEC.decode(buffer).orbits());
		assertEquals(0, buffer.readableBytes());
	}
}
