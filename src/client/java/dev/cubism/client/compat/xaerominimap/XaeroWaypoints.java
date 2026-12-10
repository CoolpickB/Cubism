package dev.cubism.client.compat.xaerominimap;

import dev.cubism.client.SeamClient;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import xaero.common.minimap.waypoints.Waypoint;

/**
 * Xaero's Minimap 保存路径点的存储坐标。对于另一个面上的路径点，该位置远在
 * 相机所在面的旁边，因此标记显示在天空中，传送也会去到错误的地方。
 */
public final class XaeroWaypoints {
	private XaeroWaypoints() {}

	/**
	 * 路径点对相机显示的方块：它的方块被移入相机面的坐标系，就像
	 * 渲染器折叠该面那样。对于相机面上或立方体之外的路径点为 null。
	 */
	public static @Nullable BlockPos shown(Waypoint waypoint) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return null;
		}
		Vec3 camera = Minecraft.getInstance().gameRenderer.mainCamera().position();
		int cameraFace = SeamInteraction.regionFace(layout, camera.x, camera.z);
		int face = SeamInteraction.regionFace(layout, waypoint.getX(), waypoint.getZ());
		if (cameraFace < 0 || face < 0 || face == cameraFace) {
			return null;
		}
		return BlockPos.containing(SeamInteraction.move(layout.motion(face, cameraFace), center(waypoint, camera.y)));
	}

	/** 路径点在立方体坐标中的方块，供命令读取。在立方体之外为 null。 */
	public static @Nullable BlockPos cube(Waypoint waypoint) {
		SeamLayout layout = SeamClient.layout;
		Minecraft minecraft = Minecraft.getInstance();
		if (layout == null || minecraft.player == null) {
			return null;
		}
		Vec3 cube = layout.storageToCube(center(waypoint, minecraft.player.getY()));
		return cube == null ? null : BlockPos.containing(cube);
	}

	/** 没有高度的路径点位于观察者在其自身面上方的高度，与 Xaero 的绘制方式一致。 */
	private static Vec3 center(Waypoint waypoint, double heightIfUnknown) {
		double y = waypoint.isYIncluded() ? waypoint.getY() + 0.5 : Math.floor(heightIfUnknown) + 0.5;
		return new Vec3(waypoint.getX() + 0.5, y, waypoint.getZ() + 0.5);
	}
}
