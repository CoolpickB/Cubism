package dev.cubism.api;

import dev.cubism.cube.SeamLayout;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;

/** The {@link CubeResolver}s of other mods, asked in the order that they were registered. */
public final class CubeResolvers {
	/** Copied on write: a lookup runs for each entity in each tick, and a mod registers once at startup. */
	private static volatile CubeResolver[] resolvers = new CubeResolver[0];

	private CubeResolvers() {}

	/** Adds a resolver. Call it once, when the mod initializes, before any level loads. */
	public static synchronized void register(CubeResolver resolver) {
		CubeResolver[] next = Arrays.copyOf(resolvers, resolvers.length + 1);
		next[resolvers.length] = resolver;
		resolvers = next;
	}

	/** The cube of the first resolver that knows the column, or null when none does. */
	public static @Nullable SeamLayout resolve(Level level, double x, double z) {
		for (CubeResolver resolver : resolvers) {
			SeamLayout layout = resolver.cubeAt(level, x, z);
			if (layout != null) {
				return layout;
			}
		}
		return null;
	}
}
