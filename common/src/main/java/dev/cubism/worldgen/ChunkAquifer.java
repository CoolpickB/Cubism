package dev.cubism.worldgen;

import java.util.function.UnaryOperator;
import net.minecraft.world.level.levelgen.Aquifer;
import org.jspecify.annotations.Nullable;

/**
 * A noise chunk reads its aquifer as soon as it is made, to find the top of each column, and only the generator knows the
 * cube. The generator sets the wrapper here around the making of its noise chunks, on the thread that makes them.
 */
public final class ChunkAquifer {
	private ChunkAquifer() {}

	public static final ThreadLocal<@Nullable UnaryOperator<Aquifer>> WRAP = new ThreadLocal<>();
}
