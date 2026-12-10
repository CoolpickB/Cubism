package dev.cubism.mixin.navigation;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.cube.SeamLayout;
import dev.cubism.cube.SeamPaths;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapDecorationType;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * 地图显示其制作所在面的平面。另一个面上的玩家、物品展示框或旗帜会被放到它在该平面中
 * 呈现的位置（见 {@link SeamPaths}），因此它显示为位于通往它的棱那一侧的地图外箭头，
 * 而面本身上的标记照旧放置。
 */
@Mixin(MapItemSavedData.class)
public abstract class MapItemSavedDataMixin {
	@Shadow
	@Final
	public int centerX;
	@Shadow
	@Final
	public int centerZ;
	@Shadow
	@Final
	public ResourceKey<Level> dimension;

	@WrapMethod(method = "addDecoration")
	private void cubism$placeOnFacePlane(Holder<MapDecorationType> type, @Nullable LevelAccessor level, String key, double xPos,
		double zPos, double yRot, @Nullable Component name, Operation<Void> original) {
		SeamLayout layout = SeamLayout.ofServerLevel(this.dimension);
		if (layout == null) {
			original.call(type, level, key, xPos, zPos, yRot, name);
			return;
		}
		Vec3 center = new Vec3(this.centerX, 0.0, this.centerZ);
		Vec3 pos = new Vec3(xPos, 0.0, zPos);
		// 高度取自标记处的玩家。高度图在这里没用：在对角线附近，玩家下方的存储列
		// 只有被清空的空气。旗帜和展示框放在直接展开所得的位置。
		Player player = null;
		if (level != null) {
			for (Player candidate : level.players()) {
				if (candidate.getX() == xPos && candidate.getZ() == zPos) {
					player = candidate;
					break;
				}
			}
		}
		Vec3 flat = player == null ? SeamPaths.aim(layout, center, pos) : SeamPaths.aimOnMap(layout, center, player.position());
		original.call(type, level, key, flat.x, flat.z, (double) SeamPaths.aimYaw(layout, center, pos, (float) yRot), name);
	}
}
