package dev.cubism.mixin.entity;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamCrossing;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.MinecartBehavior;
import net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 在圆角的棱上方，铁轨斜坡沿旋转后的重力方向牵引（SeamCrossing.slopePull），而不是沿存储下方。 */
@Mixin(OldMinecartBehavior.class)
public abstract class OldMinecartBehaviorMixin extends MinecartBehavior {
	@Unique private static final double SLIDE_SPEED = 0.0078125;

	protected OldMinecartBehaviorMixin(AbstractMinecart minecart) {
		super(minecart);
	}

	@ModifyConstant(method = "moveAlongTrack", require = 1, constant = @Constant(doubleValue = SLIDE_SPEED))
	private double cubism$noStraightSlide(double slideSpeed) {
		return this.cubism$turned() ? 0.0 : slideSpeed;
	}

	/**
	 * 原版还会在移动后根据存储高度的下降量为矿车加速。越过切角的铁轨在两个面的存储中都朝接缝方向下降，
	 * 因此矿车朝接缝方向会加速、远离接缝方向会减速，这与 {@link SeamCrossing#slopePull} 的斜坡方向相反。
	 */
	@ModifyConstant(method = "moveAlongTrack", require = 1, constant = @Constant(doubleValue = 0.05))
	private double cubism$noStraightDrop(double rate) {
		return this.cubism$turned() ? 0.0 : rate;
	}

	@Unique
	private boolean cubism$turned() {
		SeamLayout layout = SeamLayout.of(this.minecart.level());
		if (layout == null) {
			return false;
		}
		Vec3 center = this.minecart.getBoundingBox().getCenter();
		return layout.gravity.airGravity(center.x, center.y, center.z) != null;
	}

	/** 在原版读取速度之前：它将速度保存在局部变量中，并在斜坡处理后恢复。 */
	@Inject(method = "moveAlongTrack", at = @At("HEAD"))
	private void cubism$turnedSlide(ServerLevel level, CallbackInfo ci) {
		BlockState state = level.getBlockState(this.minecart.getCurrentBlockPosOrRailBelow());
		if (!(state.getBlock() instanceof BaseRailBlock rail)) {
			return;
		}
		Vec3 pull = SeamCrossing.slopePull(this.minecart, state.getValue(rail.getShapeProperty()), this.minecart.isInWater() ? SLIDE_SPEED * 0.2 : SLIDE_SPEED);
		if (pull != null) {
			this.setDeltaMovement(this.getDeltaMovement().add(pull));
		}
	}
}
