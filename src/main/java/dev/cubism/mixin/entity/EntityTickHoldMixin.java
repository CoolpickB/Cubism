package dev.cubism.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;

/**
 * 接缝附近的实体可以站在下一个面的方块上。玩家加入时，其所在区块可能会在接缝另一侧的区块加载之前运行刻，
 * 而那个方块还没有碰撞：一只鸡掉进了楔形之外的空间，并在下一个面加载后窒息于其地面中。
 * 由于原版不会对未加载区块旁的实体运行刻，该实体会等到区块加载后再运行。玩家自行移动，会继续运行刻。
 * 没有物理的实体（例如正在返回的三叉戟）不会接触任何方块。若让它等待，它会停在原地，而客户端却继续移动它。
 */
@Mixin(ServerLevel.class)
public abstract class EntityTickHoldMixin {
	@WrapMethod(method = "tickNonPassenger")
	private void cubism$holdNearMissingSeam(Entity entity, Operation<Void> original) {
		SeamLayout layout = entity instanceof Player || entity.noPhysics ? null : SeamLayout.of((ServerLevel) (Object) this);
		if (layout == null || !SeamInteraction.ownerMissing((ServerLevel) (Object) this, layout, entity.getBoundingBox().inflate(1.0))) {
			original.call(entity);
		}
	}
}
