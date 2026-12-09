package dev.cubism.client.compat.flashback;

import dev.cubism.client.compat.flashback.mixin.ChunkMapInvoker;
import dev.cubism.cube.SeamLayout;
import dev.cubism.network.CubeNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/**
 * The cube of a Flashback replay. The replay server holds the recorded chunks in levels with an empty generator, and it
 * sends the viewer only the chunks around it, as for a flat world. With the recorded shape, the tracking also sends the
 * chunks that the viewer sees across seams. Only load this class when Flashback is present.
 */
public final class ReplayCube {
	private ReplayCube() {}

	/** Gives the levels of the replay server the shape that the recording holds. Runs on the replay server thread. */
	public static void apply(MinecraftServer server, CubeNetworking.SeamPayload seam) {
		SeamLayout overworld = new SeamLayout(seam.diameterChunks(), seam.deepslateDepth(), seam.coreDepth());
		apply(server.getLevel(Level.OVERWORLD), overworld);
		apply(server.getLevel(Level.NETHER), seam.cubeNether() ? SeamLayout.nether(overworld) : null);
	}

	private static void apply(@Nullable ServerLevel level, @Nullable SeamLayout layout) {
		if (level == null) {
			return;
		}
		SeamLayout.setRecorded(level, layout);
		// The viewer may be in the level already, with a view that the tracking made without the shape.
		ChunkMapInvoker chunkMap = (ChunkMapInvoker) level.getChunkSource().chunkMap;
		for (ServerPlayer player : level.players()) {
			chunkMap.cubism$updateChunkTracking(player);
		}
	}
}
