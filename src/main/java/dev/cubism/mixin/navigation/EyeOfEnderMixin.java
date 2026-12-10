package dev.cubism.mixin.navigation;

import dev.cubism.cube.SeamLayout;
import dev.cubism.cube.SeamPaths;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.EyeOfEnder;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * 末影之眼朝向要塞在其被投掷所在面的展开平面中呈现的位置飞去。对于另一个面上的要塞，
 * 这就是朝向通往那里途中的棱；对于对面，则要越过两条棱。越过棱后，末影之眼像其他实体一样
 * 进入下一个面，玩家再从那里重新投掷。
 */
@Mixin(EyeOfEnder.class)
public abstract class EyeOfEnderMixin {
	@ModifyVariable(method = "signalTo", at = @At("HEAD"), argsOnly = true)
	private Vec3 cubism$unfoldTarget(Vec3 target) {
		Entity self = (Entity) (Object) this;
		SeamLayout layout = SeamLayout.of(self.level());
		return layout == null ? target : SeamPaths.aim(layout, self.position(), target);
	}
}
