package dev.cubism.client.mixin.render;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ItemPickupParticle;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 被拾取的物品从其绘制位置飞向玩家。跨接缝的物品存储在另一个区域中，因此它曾穿过区域之间的
 * 存储空间飞行而看不见。现在它从其在玩家区域中的位置开始。
 */
@Mixin(ItemPickupParticle.class)
public abstract class ItemPickupParticleMixin {
	@Shadow @Final protected EntityRenderState itemRenderState;

	@Inject(method = "<init>", at = @At("TAIL"))
	private void cubism$startInPlayerRegion(ClientLevel level, EntityRenderState itemEntity, Entity target, Vec3 movement, CallbackInfo ci) {
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null) {
			return;
		}
		int from = SeamInteraction.regionFace(layout, this.itemRenderState.x, this.itemRenderState.z);
		int to = SeamInteraction.regionFace(layout, target.getX(), target.getZ());
		if (from < 0 || to < 0 || from == to) {
			return;
		}
		Vec3 start = SeamInteraction.move(layout.motion(from, to), new Vec3(this.itemRenderState.x, this.itemRenderState.y, this.itemRenderState.z));
		this.itemRenderState.x = start.x;
		this.itemRenderState.y = start.y;
		this.itemRenderState.z = start.z;
	}
}
