package dev.cubism.client.compat.xaerominimap.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.client.compat.xaerominimap.XaeroWaypoints;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import xaero.common.minimap.waypoints.Waypoint;
import xaero.hud.minimap.waypoint.WaypointTeleport;

/**
 * 传送命令把绝对坐标读作立方体坐标，参见 {@code WorldCoordinatesMixin}，而 Xaero
 * 用存储坐标填充它。这里改为提供立方体坐标。
 */
@Mixin(value = WaypointTeleport.class, remap = false)
public abstract class WaypointTeleportMixin {
	private static final String TELEPORT = "teleportToWaypoint(Lxaero/common/minimap/waypoints/Waypoint;Lxaero/hud/minimap/world/MinimapWorld;Lnet/minecraft/client/gui/screens/Screen;Z)V";

	@WrapOperation(method = TELEPORT, at = @At(value = "INVOKE", target = "Lxaero/common/minimap/waypoints/Waypoint;getX()I"))
	private int cubism$cubeX(Waypoint waypoint, Operation<Integer> original) {
		BlockPos cube = XaeroWaypoints.cube(waypoint);
		return cube != null ? cube.getX() : original.call(waypoint);
	}

	@WrapOperation(method = TELEPORT, at = @At(value = "INVOKE", target = "Lxaero/common/minimap/waypoints/Waypoint;getY()I"))
	private int cubism$cubeY(Waypoint waypoint, Operation<Integer> original) {
		BlockPos cube = XaeroWaypoints.cube(waypoint);
		return cube != null ? cube.getY() : original.call(waypoint);
	}

	@WrapOperation(method = TELEPORT, at = @At(value = "INVOKE", target = "Lxaero/common/minimap/waypoints/Waypoint;getZ()I"))
	private int cubism$cubeZ(Waypoint waypoint, Operation<Integer> original) {
		BlockPos cube = XaeroWaypoints.cube(waypoint);
		return cube != null ? cube.getZ() : original.call(waypoint);
	}

	/**
	 * 没有高度时，Xaero 写入 {@code ~}，混合命令会从玩家的立方体坐标中取值：
	 * 在另一个面上这是一条侧向轴。于是立方体坐标改用玩家在路径点所在面上方的高度。
	 * 该方法的第一个检查，即关于未知高度的警告，保持原样。
	 */
	@WrapOperation(method = TELEPORT, at = @At(value = "INVOKE", target = "Lxaero/common/minimap/waypoints/Waypoint;isYIncluded()Z", ordinal = 1))
	private boolean cubism$cubeHasHeight(Waypoint waypoint, Operation<Boolean> original) {
		return XaeroWaypoints.cube(waypoint) != null || original.call(waypoint);
	}
}
