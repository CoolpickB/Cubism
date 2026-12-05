package dev.cubism.mixin.system;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.system.SpaceFlight;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** In weightless space, a rocket pushes its glider along the look past the vanilla top speed, see {@link SpaceFlight#boost}. */
@Mixin(FireworkRocketEntity.class)
public abstract class SpaceRocketMixin {
	@WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
	private void cubism$thrustInSpace(LivingEntity glider, Vec3 movement, Operation<Void> original) {
		Vec3 space = SpaceFlight.boost(glider);
		original.call(glider, space != null ? space : movement);
	}
}
