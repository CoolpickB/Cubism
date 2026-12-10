package dev.cubism.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.seam.SeamCrossing;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.MinecartBehavior;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** 正在越过棱的矿车沿那里的间隙移动，以代替矿车物理（SeamCrossing.guideAcross）。 */
@Mixin(AbstractMinecart.class)
public abstract class AbstractMinecartMixin {
	/** 到达时剩余不足一刻的这一比例就不值得运行一次物理，因为物理会按其倒数缩放速度。 */
	@Unique private static final double MIN_REST = 0.25;

	@WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/vehicle/minecart/MinecartBehavior;tick()V"))
	private void cubism$guideAcross(MinecartBehavior behavior, Operation<Void> original) {
		AbstractMinecart self = (AbstractMinecart) (Object) this;
		double rest = self.level().isClientSide() ? -1.0 : SeamCrossing.guideAcross(self);
		if (rest < 0.0) {
			original.call(behavior);
		} else if (rest >= MIN_REST) {
			// 该刻的剩余部分以剩余比例的速度沿铁轨移动，之后速度会恢复。
			self.setDeltaMovement(self.getDeltaMovement().scale(rest));
			original.call(behavior);
			self.setDeltaMovement(self.getDeltaMovement().scale(1.0 / rest));
		}
	}
}
