package dev.cubism.system;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.dimension.LevelStem;
import dev.cubism.GameBootstrap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(GameBootstrap.class)
class PlanetPlaceTest {
	@Test
	void aPlaceIsSavedAndReadBack() {
		PlanetPlace place = new PlanetPlace(3, Optional.of(-1234567890123L));
		JsonElement json = PlanetPlace.CODEC.encodeStart(JsonOps.INSTANCE, place).getOrThrow();
		assertEquals(place, PlanetPlace.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
	}

	@Test
	void anEmptyPlaceIsTheHomePlanetWithTheWorldSeed() {
		assertEquals(PlanetPlace.HOME, PlanetPlace.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{}")).getOrThrow());
	}

	@Test
	void anOrbitPastTheLastIsRefused() {
		JsonElement json = JsonParser.parseString("{\"orbit\": " + PlanetPlace.MAX_PLANETS + "}");
		assertTrue(PlanetPlace.CODEC.parse(JsonOps.INSTANCE, json).isError());
	}

	@Test
	void planetLevelsAreNamedAndKnown() {
		ResourceKey<LevelStem> stem = PlanetPlace.planetStem(4);
		assertEquals("cubism:planet_4", stem.identifier().toString());
		assertTrue(PlanetPlace.isPlanetStem(stem));
		assertFalse(PlanetPlace.isPlanetStem(LevelStem.OVERWORLD));
		assertFalse(PlanetPlace.isPlanetStem(ResourceKey.create(Registries.LEVEL_STEM, Identifier.fromNamespaceAndPath("other", "planet_1"))));
	}

	@Test
	void aLevelWithoutAPlaceHasTheWorldSeed() {
		assertEquals(42L, PlanetPlace.seedOf(null, 42L));
	}
}
