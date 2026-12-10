package dev.cubism.mixin.entity;

import dev.cubism.gravity.GravityEntityAccess;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 船在 {@code floatBoat} 中而不是 {@code applyGravity} 中添加自己的引力。在棱上方的空中，该引力会像其他实体一样
 * 转为棱的引力。如果没有这一处理，从棱上落下的船会在对角线两侧来回穿越。
 */
@Mixin(AbstractBoat.class)
public abstract class AbstractBoatMixin {
	@Shadow private AbstractBoat.Status status;

	@Inject(method = "floatBoat", at = @At("TAIL"))
	private void cubism$edgeGravity(CallbackInfo ci) {
		AbstractBoat self = (AbstractBoat) (Object) this;
		Vec3 pull = ((GravityEntityAccess) self).cubism$edgePull();
		if (pull != null && this.status == AbstractBoat.Status.IN_AIR) {
			double gravity = self.getGravity();
			self.setDeltaMovement(self.getDeltaMovement().add(pull.x * gravity, (pull.y + 1.0) * gravity, pull.z * gravity));
		}
	}

	/**
	 * 在圆角的棱上方，海面呈台阶状。原版在其宽大包围盒上方任意位置的水高于船顶时，就认为船处于水下，
	 * 而更高一级台阶的水正是如此，因此船在每一级台阶处都会下沉。在曲面上，只有船中部上方的水才计入；
	 * 于是更高一级的台阶会把船抬升到该水位。
	 */
	@Inject(method = "isUnderwater", at = @At("HEAD"), cancellable = true)
	private void cubism$underwaterOnCurve(CallbackInfoReturnable<AbstractBoat.Status> cir) {
		AbstractBoat self = (AbstractBoat) (Object) this;
		SeamLayout layout = SeamLayout.of(self.level());
		if (layout == null || !layout.inRoundedEdgeBand(Mth.floor(self.getX()), Mth.floor(self.getZ()))) {
			return;
		}
		AABB box = self.getBoundingBox();
		BlockPos pos = BlockPos.containing(self.getX(), box.maxY, self.getZ());
		FluidState fluid = self.level().getFluidState(pos);
		if (fluid.is(FluidTags.WATER) && box.maxY + 0.001 < pos.getY() + fluid.getHeight(self.level(), pos)) {
			cir.setReturnValue(fluid.isSource() ? AbstractBoat.Status.UNDER_WATER : AbstractBoat.Status.UNDER_FLOWING_WATER);
		} else {
			cir.setReturnValue(null);
		}
	}
}
