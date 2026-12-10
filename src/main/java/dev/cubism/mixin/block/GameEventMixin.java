package dev.cubism.mixin.block;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.GameEventDispatcher;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 游戏事件会到达其存储坐标周围区段中的监听器，而下一个面上的幽匿感测体存储在另一个区域中。
 * 在接缝附近，事件会在每个相邻面区域中再次发布，在那里它显示在接缝另一侧。
 * 那里远离接缝的监听器收不到任何事件，因为其区域在它附近只有被清空的空气。
 */
@Mixin(ServerLevel.class)
public abstract class GameEventMixin {
	@Shadow @Final private GameEventDispatcher gameEventDispatcher;

	@Inject(method = "gameEvent(Lnet/minecraft/core/Holder;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/level/gameevent/GameEvent$Context;)V", at = @At("TAIL"))
	private void cubism$acrossSeams(Holder<GameEvent> gameEvent, Vec3 position, GameEvent.Context context, CallbackInfo ci) {
		SeamLayout layout = SeamLayout.of((ServerLevel) (Object) this);
		int face = layout == null ? -1 : layout.regionAt(Mth.floor(position.x), Mth.floor(position.z));
		if (face < 0 || face == SeamLayout.SPACE) {
			return;
		}
		int reach = gameEvent.value().notificationRadius() + 1;
		if (layout.pastWedge(face, position.x, position.y, position.z) < -reach) {
			return;
		}
		for (int other = 0; other < SeamLayout.FACES.length; other++) {
			if (!layout.sharesSeam(face, other)) {
				continue;
			}
			Vec3 shown = SeamInteraction.move(layout.motion(face, other), position);
			if (layout.pastWedge(other, shown.x, shown.y, shown.z) <= reach) {
				this.gameEventDispatcher.post(gameEvent, shown, context);
			}
		}
	}
}
