package dev.cubism.mixin.mob;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 生物在目标显示的位置攻击越过接缝的目标。消失在这里无需更改：它通过 {@link EntityMixin}
 * 中感知接缝的距离读取最近的玩家及其距离。
 */
@Mixin(Mob.class)
public abstract class MobMixin {
	@ModifyExpressionValue(method = "isWithinMeleeAttackRange", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getHitbox()Lnet/minecraft/world/phys/AABB;"))
	private AABB cubism$targetHitboxAcrossSeam(AABB hitbox) {
		Mob self = (Mob) (Object) this;
		SeamLayout layout = SeamLayout.of(self.level());
		return layout == null ? hitbox : SeamInteraction.intoRegionOf(layout, hitbox, self.getX(), self.getZ());
	}
}
