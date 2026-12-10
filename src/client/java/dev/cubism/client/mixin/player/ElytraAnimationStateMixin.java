package dev.cubism.client.mixin.player;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.client.CubeFlight;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.ElytraAnimationState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 鞘翅按滑翔的陡峭程度展开。在面坐标系中，跨越棱的水平滑翔会在对角线之前俯冲、之后爬升，
 * 因此鞘翅会在跨越时猛然张开。本地玩家改为在空中坐标系中测量滑翔。
 */
@Mixin(ElytraAnimationState.class)
public abstract class ElytraAnimationStateMixin {
	@WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;getDeltaMovement()Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 cubism$glideInAirFrame(LivingEntity entity, Operation<Vec3> original) {
		Vec3 movement = original.call(entity);
		return entity instanceof LocalPlayer player ? CubeFlight.inAirFrame(player, movement) : movement;
	}
}
