package dev.cubism.system;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.cubism.CubismMod;
import dev.cubism.worldgen.CubeSettings;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.LevelStem;
import org.jspecify.annotations.Nullable;

import java.util.Optional;

/**
 * Where a planet is in the solar system of a cube world. The generator of each planet keeps it beside its
 * {@link CubeSettings}, so it is saved in {@code level.dat} with the world. The home planet is the overworld, and the
 * other planets are the levels {@code cubism:planet_<n>}.
 *
 * @param orbit the place of the planet counted out from the sun, from 0
 * @param seed the seed of the terrain and the structures of the planet, or empty for the seed of the world. The home
 *     planet has the seed of the world, so that the seed on the Create World screen is the seed of the planet you play on
 */
public record PlanetPlace(int orbit, Optional<Long> seed) {
	/** At most this many planets, the home planet included. */
	public static final int MAX_PLANETS = 8;
	/** A world made before solar systems has only the home planet, at the first orbit. */
	public static final PlanetPlace HOME = new PlanetPlace(0, Optional.empty());

	public static final Codec<PlanetPlace> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.intRange(0, MAX_PLANETS - 1).optionalFieldOf("orbit", 0).forGetter(PlanetPlace::orbit),
		Codec.LONG.optionalFieldOf("seed").forGetter(PlanetPlace::seed)
	).apply(i, PlanetPlace::new));

	private static final String PLANET_PREFIX = "planet_";

	/** The level of a planet other than the home planet. */
	public static ResourceKey<LevelStem> planetStem(int index) {
		return ResourceKey.create(Registries.LEVEL_STEM, Identifier.fromNamespaceAndPath(CubismMod.MOD_ID, PLANET_PREFIX + index));
	}

	/** True for a level that {@link #planetStem} names. */
	public static boolean isPlanetStem(ResourceKey<LevelStem> key) {
		return key.identifier().getNamespace().equals(CubismMod.MOD_ID) && key.identifier().getPath().startsWith(PLANET_PREFIX);
	}

	/** The place of a seam generator. A generator without one is the home planet of a world made before solar systems. */
	public static PlanetPlace of(ChunkGenerator generator) {
		PlanetPlace place = generator instanceof CubeSettings.Holder holder ? holder.cubism$planet() : null;
		return place != null ? place : HOME;
	}

	/** The seed of a level with this generator: its own seed, or {@code worldSeed}. */
	public static long seedOf(@Nullable ChunkGenerator generator, long worldSeed) {
		PlanetPlace place = generator instanceof CubeSettings.Holder holder ? holder.cubism$planet() : null;
		return place != null && place.seed().isPresent() ? place.seed().get() : worldSeed;
	}
}
