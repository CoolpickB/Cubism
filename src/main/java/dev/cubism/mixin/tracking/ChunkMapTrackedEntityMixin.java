package dev.cubism.mixin.tracking;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 另一个面上的实体被存储在距玩家数百格之外，但它在接缝另一侧显示在玩家旁边。
 * 其追踪距离按移入该实体所在区域后的玩家位置来测量。原版仍然要求
 * 玩家追踪该实体所在的区块，这只对跨接缝可见的区块成立。
 */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class ChunkMapTrackedEntityMixin {
	@Shadow @Final private Entity entity;

	@ModifyExpressionValue(method = "updatePlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;position()Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 cubism$playerInEntityFrame(Vec3 player) {
		SeamLayout layout = SeamLayout.forTracking(this.entity.level());
		if (layout == null) {
			return player;
		}
		int playerFace = SeamInteraction.regionFace(layout, player.x, player.z);
		int entityFace = SeamInteraction.regionFace(layout, this.entity.getX(), this.entity.getZ());
		return playerFace < 0 || entityFace < 0 || playerFace == entityFace ? player : SeamInteraction.move(layout.motion(playerFace, entityFace), player);
	}
}
