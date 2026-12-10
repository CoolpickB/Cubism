package dev.cubism.mixin.mob;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.CrossbowAttack;
import net.minecraft.world.entity.ai.goal.RangedAttackGoal;
import net.minecraft.world.entity.ai.goal.RangedBowAttackGoal;
import net.minecraft.world.entity.ai.goal.RangedCrossbowAttackGoal;
import net.minecraft.world.entity.monster.RangedAttackMob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 骷髅、掠夺者、女巫、雪傀儡和猪灵会瞄准接缝另一侧显示出来的目标。弹射物在飞行中
 * 穿过接缝。
 */
@Mixin({RangedAttackGoal.class, RangedBowAttackGoal.class, RangedCrossbowAttackGoal.class, CrossbowAttack.class})
public abstract class RangedAttackMixin {
	/** 非必需：在一个带有 MCA Reborn 的整合包中，某个模组改变了 CrossbowAttack 的 tick，该调用随之消失。那些生物此时只会在自己的面上瞄准。 */
	@WrapOperation(
		method = "tick",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/monster/RangedAttackMob;performRangedAttack(Lnet/minecraft/world/entity/LivingEntity;F)V"),
		require = 0
	)
	private void cubism$aimAcrossSeam(RangedAttackMob mob, LivingEntity target, float power, Operation<Void> original) {
		SeamInteraction.withTargetShown((Entity) mob, target, () -> original.call(mob, target, power));
	}
}
