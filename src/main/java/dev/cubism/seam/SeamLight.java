package dev.cubism.seam;

import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LayerLightEventListener;
import net.minecraft.world.level.lighting.LevelLightEngine;

/**
 * 跨过接缝进入未加载区块的光照会丢失。区块生成时，其接缝另一侧的区块常常尚未加载，所以光照停在接缝处，
 * 直到旁边的方块更新再次将其照亮。区块加载时，会比较其各条接缝两侧的每对节点，凡光照相差超过一级之处，
 * 较暗的节点会重新从其邻居拉取光照。
 */
public final class SeamLight {
	private static final LightLayer[] LAYERS = {LightLayer.SKY, LightLayer.BLOCK};

	private SeamLight() {}

	public static void onChunkLoad(ServerLevel level, LevelChunk chunk) {
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null) {
			return;
		}
		ChunkPos pos = chunk.getPos();
		int minX = pos.getMinBlockX();
		int minZ = pos.getMinBlockZ();
		// 区块及其周围各列中，每列位于楔形内的最低节点。在它之上，该列一直处于楔形内，所以一个节点若是
		// 最低节点，或低于相邻列的最低节点，就与另一个楔形相邻。
		int[][] lowest = new int[18][18];
		for (int i = 0; i < 18; i++) {
			for (int k = 0; k < 18; k++) {
				lowest[i][k] = lowestInWedge(layout, minX - 1 + i, minZ - 1 + k);
			}
		}
		LevelLightEngine engine = level.getChunkSource().getLightEngine();
		BlockPos.MutableBlockPos node = new BlockPos.MutableBlockPos();
		BlockPos.MutableBlockPos across = new BlockPos.MutableBlockPos();
		int[] owner = new int[3];
		for (int i = 1; i <= 16; i++) {
			for (int k = 1; k <= 16; k++) {
				int bottom = lowest[i][k];
				if (bottom == Integer.MIN_VALUE) {
					continue;
				}
				int top = Math.max(bottom, Math.max(Math.max(lowest[i - 1][k], lowest[i + 1][k]), Math.max(lowest[i][k - 1], lowest[i][k + 1])) - 1);
				int x = minX - 1 + i;
				int z = minZ - 1 + k;
				for (int y = bottom; y <= top; y++) {
					for (Direction direction : Direction.values()) {
						int ni = i + direction.getStepX();
						int nk = k + direction.getStepZ();
						int ny = y + direction.getStepY();
						if (ny >= lowest[ni][nk] || !layout.ownerStorage(x + direction.getStepX(), ny, z + direction.getStepZ(), owner)) {
							continue;
						}
						ChunkAccess acrossChunk = level.getChunkSource().getChunkNow(
							SectionPos.blockToSectionCoord(owner[0]), SectionPos.blockToSectionCoord(owner[2])
						);
						if (acrossChunk == null) {
							continue;
						}
						node.set(x, y, z);
						across.set(owner[0], owner[1], owner[2]);
						for (LightLayer layer : LAYERS) {
							LayerLightEventListener light = engine.getLayerListener(layer);
							int here = light.getLightValue(node);
							int there = light.getLightValue(across);
							if (here - there >= 2) {
								check(engine, acrossChunk, across);
							} else if (there - here >= 2) {
								check(engine, chunk, node);
							}
						}
					}
				}
			}
		}
	}

	/**
	 * 某列中位于其面楔形内的最低存储高度；对于不属于任何区域（因而没有接缝）的列，为
	 * {@link Integer#MIN_VALUE}。面的楔形是指中心以上高度大于到该面轴线距离的地方，所以最低节点与该距离
	 * 相差在一两个方块以内。
	 */
	private static int lowestInWedge(SeamLayout layout, int x, int z) {
		if (!layout.inRegion(x, z)) {
			return Integer.MIN_VALUE;
		}
		int edge = layout.centerY + Math.max(Math.abs(x - layout.offsetX(layout.faceIndexAt(x))), Math.abs(z));
		for (int y = edge - 2; y <= edge + 2; y++) {
			if (layout.insideWedge(x, y, z)) {
				return y;
			}
		}
		return edge + 3;
	}

	/**
	 * 自身不发光的不透明节点保持黑暗，因此在那里检查不会改变任何东西。方块从区块中读取：level 会等待
	 * 正在加载的区块，而该区块要到此方法返回后才加载完成。
	 */
	private static void check(LevelLightEngine engine, ChunkAccess chunk, BlockPos pos) {
		BlockState state = chunk.getBlockState(pos);
		if (state.getLightDampening() < 15 || state.getLightEmission() > 0) {
			engine.checkBlock(pos.immutable());
		}
	}
}
