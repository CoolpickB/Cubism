package dev.cubism.mixin.mob;

import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 生物在另一个面区域中的点显示的位置看向该点。所有注视目标都经过这里：实体，
 * 以及基于脑的生物的位置追踪器。
 */
@Mixin(LookControl.class)
public abstract class LookControlMixin {
	@Shadow @Final protected Mob mob;

	@Shadow
	public abstract void setLookAt(double x, double y, double z, float yMaxRotSpeed, float xMaxRotAngle);

	@Inject(method = "setLookAt(DDDFF)V", at = @At("HEAD"), cancellable = true)
	private void cubism$lookAcrossSeam(double x, double y, double z, float yMaxRotSpeed, float xMaxRotAngle, CallbackInfo ci) {
		SeamLayout layout = SeamLayout.of(this.mob.level());
		int[] m = layout == null ? null : SeamInteraction.regionMotion(layout, x, z, this.mob.getX(), this.mob.getZ());
		if (m != null) {
			// 移动后的点位于生物所在的区域中，因此第二次调用会通过。
			Vec3 shown = SeamInteraction.move(m, new Vec3(x, y, z));
			this.setLookAt(shown.x, shown.y, shown.z, yMaxRotSpeed, xMaxRotAngle);
			ci.cancel();
		}
	}
}
