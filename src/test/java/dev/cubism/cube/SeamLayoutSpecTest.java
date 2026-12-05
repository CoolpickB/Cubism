package dev.cubism.cube;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import dev.cubism.GameBootstrap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The spec that the server sends for each cube level, and the layout a client makes from it. */
@ExtendWith(GameBootstrap.class)
class SeamLayoutSpecTest {
	private static SeamLayout.Spec spec(int diameterChunks, int edgeRounding, boolean nether) {
		return new SeamLayout.Spec(diameterChunks, edgeRounding, CubePlanetMath.DEFAULT_DEEPSLATE_DEPTH, CubePlanetMath.DEFAULT_CORE_DEPTH, nether);
	}

	@Test
	void aSpecCrossesTheNetworkUnchanged() {
		SeamLayout.Spec spec = spec(48, 24, true);
		ByteBuf buffer = Unpooled.buffer();
		SeamLayout.Spec.STREAM_CODEC.encode(buffer, spec);
		assertEquals(spec, SeamLayout.Spec.STREAM_CODEC.decode(buffer));
		assertEquals(0, buffer.readableBytes());
	}

	@Test
	void aLayoutKeepsTheSpecItWasMadeFrom() {
		SeamLayout.Spec spec = spec(32, 40, false);
		SeamLayout layout = SeamLayout.of(spec);
		assertEquals(spec, layout.spec());
		assertEquals(CubePlanetMath.getRadiusBlocks(32), layout.radius);
		assertTrue(layout.hasSpace());
	}

	@Test
	void eachPlanetKeepsItsOwnEdgeRounding() {
		// The rounding was once one value for the whole game, so a second planet changed the first.
		SeamLayout round = SeamLayout.of(spec(24, 48, false));
		SeamLayout sharp = SeamLayout.of(spec(24, 4, false));
		assertEquals(48, round.edgeRounding());
		assertEquals(4, sharp.edgeRounding());
	}

	@Test
	void theEdgeRoundingStaysInItsBounds() {
		assertEquals(CubePlanetMath.MAX_EDGE_ROUNDING, SeamLayout.of(spec(24, 1000, false)).edgeRounding());
		assertEquals(CubePlanetMath.MIN_EDGE_ROUNDING, SeamLayout.of(spec(24, 0, false)).edgeRounding());
	}

	@Test
	void aNetherSpecMakesTheNetherOfItsPlanet() {
		SeamLayout.Spec planet = spec(48, 24, false);
		SeamLayout nether = SeamLayout.of(planet.withNether(true));
		assertTrue(nether.nether);
		assertFalse(nether.hasSpace());
		assertEquals(SeamLayout.of(planet).radius, nether.overworldRadius());
		assertEquals(SeamLayout.nether(SeamLayout.of(planet)).radius, nether.radius);
		assertEquals(CubePlanetMath.MIN_EDGE_ROUNDING, nether.edgeRounding());
		assertEquals(planet.withNether(true), nether.spec());
	}
}
