package dev.cubism.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.MinecartBehavior;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 实验性矿车物理会在同一刻内越过轨道末端继续运动，而剩余的运动会在越棱处理把矿车放到另一侧铁轨上之前，
 * 就把它抛出棱外。前方越过棱有铁轨的矿车会在轨道末端等待越棱（SeamCrossing.railHandoff）。
 * 在圆角的棱上方，铁轨斜坡沿旋转后的重力方向牵引（SeamCrossing.slopePull）。
 */
@Mixin(NewMinecartBehavior.class)
public abstract class NewMinecartBehaviorMixin extends MinecartBehavior {
	protected NewMinecartBehaviorMixin(AbstractMinecart minecart) {
		super(minecart);
	}

	@Inject(method = "calculateSlopeSpeed", require = 1, at = @At("HEAD"), cancellable = true)
	private void cubism$turnedSlope(Vec3 deltaMovement, RailShape shape, CallbackInfoReturnable<Vec3> cir) {
		// 原版的滑行速度。
		double slideSpeed = Math.max(0.0078125, deltaMovement.horizontalDistance() * 0.02) * (this.minecart.isInWater() ? 0.2 : 1.0);
		Vec3 pull = SeamCrossing.slopePull(this.minecart, shape, slideSpeed);
		if (pull != null) {
			cir.setReturnValue(deltaMovement.add(pull));
		}
	}

	@WrapOperation(method = "moveAlongTrack", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/vehicle/minecart/AbstractMinecart;comeOffTrack(Lnet/minecraft/server/level/ServerLevel;)V"))
	private void cubism$waitForRailAcross(AbstractMinecart cart, ServerLevel level, Operation<Void> original) {
		SeamLayout layout = SeamLayout.of(level);
		if (layout != null) {
			Vec3 center = cart.getBoundingBox().getCenter();
			if (SeamCrossing.railHandoff(level, layout, cart, SeamInteraction.regionFace(layout, center.x, center.z)) != null) {
				return;
			}
		}
		original.call(cart, level);
	}
}
