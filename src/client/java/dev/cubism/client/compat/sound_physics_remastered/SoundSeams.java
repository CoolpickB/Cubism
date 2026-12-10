package dev.cubism.client.compat.sound_physics_remastered;

import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import org.jspecify.annotations.Nullable;

/**
 * Sound Physics 在相机所在的区域中追踪射线，其他面的声音也在这里播放。在其楔形之外，
 * 面区域只包含被清空的空气，因此穿过对角线的射线会穿过下一个面的岩石，而棱附近
 * 地下的声音会像在露天一样播放。射线像碰撞那样，从拥有这些方块的面读取它们。
 */
public final class SoundSeams {
	private SoundSeams() {}

	/**
	 * 存储坐标处的方块实际存储在哪里；当该位置保存的就是它自己的方块时为 null。太空中的位置
	 * 读取其下方的面，除非那里放置了方块，这由调用者检查。
	 */
	public static @Nullable BlockPos owner(SeamLayout layout, BlockPos pos) {
		int x = pos.getX();
		int y = pos.getY();
		int z = pos.getZ();
		if (layout.insideWedge(x, y, z)) {
			return null;
		}
		int[] owner = new int[3];
		if (layout.ownerStorage(x, y, z, owner) || layout.spaceOwnerStorage(x, y, z, owner)) {
			return new BlockPos(owner[0], owner[1], owner[2]);
		}
		return null;
	}
}
