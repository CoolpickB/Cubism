package dev.cubism.api;

import dev.cubism.cube.SeamLayout;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/**
 * Lets another mod say which cube holds a position of a level, so that a mod that builds on Cubism can put more than
 * one cube in a level. Cubism itself has one cube for each level, the one of its generator. It asks the resolvers of
 * {@link CubeResolvers} first and falls back to that cube, see {@link SeamLayout#at(Level, double, double)}.
 */
@FunctionalInterface
public interface CubeResolver {
	/**
	 * The cube that holds the storage column ({@code x}, {@code z}) of {@code level}, or null to leave the answer to the
	 * next resolver, and in the end to the cube of the level. Cubism asks on the server, client, render and worldgen
	 * threads, often for each entity in each tick, so the answer must be fast, thread safe and must not load chunks.
	 */
	@Nullable SeamLayout cubeAt(Level level, double x, double z);
}
