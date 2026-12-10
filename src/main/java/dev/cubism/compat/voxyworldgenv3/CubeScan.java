package dev.cubism.compat.voxyworldgenv3;

import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.CubePregen;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/**
 * Voxygen 在立方体世界中扫描的位置。立方体的区块是六个面区域，它们在存储中沿 +X 构成一个矩形。Voxygen 扫描
 * 玩家所在区块周围的一个圆，在存储中它只包含玩家自己的面以及同一行中相邻面的部分。在立方体世界中，扫描改为覆盖
 * 整个矩形，并跳过其外的区块。在太空中，它以玩家下方的面为中心。
 */
public final class CubeScan {
	private CubeScan() {
	}

	/**
	 * Voxygen 为玩家扫描时所围绕的区块。在面上以及任何其他世界中，它是玩家自己所在的区块。
	 * 在太空中，它是玩家下方面的区块，即玩家的立方体坐标在其所有者面上存储的位置。
	 */
	public static ChunkPos center(ServerPlayer player) {
		ChunkPos own = player.chunkPosition();
		SeamLayout layout = SeamLayout.of(player.level());
		if (layout == null || !layout.inSpace(player.getBlockX(), player.getBlockZ())) {
			return own;
		}
		int[] cube = new int[3];
		layout.toCube(SeamLayout.SPACE, player.getBlockX(), player.getBlockY(), player.getBlockZ(), cube);
		layout.toStorage(layout.ownerFace(cube[0], cube[1], cube[2]), cube[0], cube[1], cube[2], cube);
		return new ChunkPos(Math.floorDiv(cube[0], 16), Math.floorDiv(cube[2], 16));
	}

	/** 对于立方体世界中位于六个面区域之外的区块为 true。 */
	public static boolean outside(@Nullable ServerLevel level, int chunkX, int chunkZ) {
		SeamLayout layout = level == null ? null : SeamLayout.of(level);
		if (layout == null) {
			return false;
		}
		int half = layout.spacing / 2;
		int side = layout.spacing / 16;
		int minX = Math.floorDiv(layout.offsetX(0) - half, 16);
		int maxX = Math.floorDiv(layout.offsetX(SeamLayout.FACES.length - 1) - half, 16) + side;
		int minZ = Math.floorDiv(-half, 16);
		return chunkX < minX || chunkX >= maxX || chunkZ < minZ || chunkZ >= minZ + side;
	}

	/** 当服务端运行立方体世界时为 true。此时 Voxygen 通过服务端加载区块，因此会从存档中读取预生成的区块。 */
	public static boolean cubeServer() {
		return SeamLayout.ofServerLevel(Level.OVERWORLD) != null;
	}

	/**
	 * 某个世界的扫描半径（以区块计）：在立方体世界中，至少为面矩形中任意区块到其中最远区块的距离，使扫描能覆盖
	 * 每个面。其他世界以及大于预生成所支持范围的立方体保持 Voxygen 设置中的半径：Voxygen 每次更新都会在服务端
	 * 线程上统计其圆内的区块，而 Colossal 世界的整个立方体范围的圆包含约二十亿个区块。
	 */
	public static int radius(@Nullable ServerLevel level, int radius) {
		SeamLayout layout = level == null ? null : SeamLayout.of(level);
		if (layout == null || layout.radius / 8 > CubePregen.MAX_DIAMETER_CHUNKS) {
			return radius;
		}
		int side = layout.spacing / 16;
		int width = SeamLayout.FACES.length * side;
		return Math.max(radius, (int) Math.ceil(Math.sqrt((double) width * width + (double) side * side)) + 1);
	}
}
