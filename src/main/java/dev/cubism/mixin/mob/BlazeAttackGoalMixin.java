package dev.cubism.mixin.mob;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Blaze;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * 烈焰人会在目标显示的位置瞄准、追击和攻击越过接缝的目标。整个攻击刻都以目标的显示位置运行，
 * 因为火球方向、移动目标和近战攻击都会读取其位置。
 */
@Mixin(targets = "net.minecraft.world.entity.monster.Blaze$BlazeAttackGoal")
public abstract class BlazeAttackGoalMixin {
	@Shadow @Final private Blaze blaze;

	@WrapMethod(method = "tick")
	private void cubism$targetShown(Operation<Void> original) {
		LivingEntity target = this.blaze.getTarget();
		if (target != null) {
			// 感知会在本刻内保留此结果。它必须来自真实位置，这样射线才会检测两个面的方块。
			this.blaze.getSensing().hasLineOfSight(target);
		}
		SeamInteraction.withTargetShown(this.blaze, target, original::call);
	}
}
