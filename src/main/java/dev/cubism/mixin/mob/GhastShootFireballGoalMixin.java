package dev.cubism.mixin.mob;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Ghast;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** 恶魂会在目标显示的位置射击越过接缝的目标。火球在飞行中越过接缝。 */
@Mixin(targets = "net.minecraft.world.entity.monster.Ghast$GhastShootFireballGoal")
public abstract class GhastShootFireballGoalMixin {
	@Shadow @Final private Ghast ghast;
	@Unique private boolean cubism$seesTarget;

	@WrapMethod(method = "tick")
	private void cubism$targetShown(Operation<Void> original) {
		LivingEntity target = this.ghast.getTarget();
		// 射线必须从真实位置开始，这样它才会检测两个面的方块。
		this.cubism$seesTarget = target != null && this.ghast.hasLineOfSight(target);
		SeamInteraction.withTargetShown(this.ghast, target, original::call);
	}

	@WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/monster/Ghast;hasLineOfSight(Lnet/minecraft/world/entity/Entity;)Z"))
	private boolean cubism$seesTarget(Ghast ghast, Entity target, Operation<Boolean> original) {
		return this.cubism$seesTarget;
	}
}
