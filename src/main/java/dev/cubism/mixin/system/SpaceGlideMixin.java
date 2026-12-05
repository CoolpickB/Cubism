package dev.cubism.mixin.system;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.system.SpaceFlight;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** In space, a glide feels the pull of the planet and fades its drag with it, see {@link SpaceFlight#glide}. */
@Mixin(LivingEntity.class)
public abstract class SpaceGlideMixin {
	@Shadow
	protected abstract double getEffectiveGravity();

	@WrapMethod(method = "updateFallFlyingMovement")
	private Vec3 cubism$glideInSpace(Vec3 movement, Operation<Vec3> original) {
		Vec3 space = SpaceFlight.glide((LivingEntity) (Object) this, movement, this.getEffectiveGravity());
		return space != null ? space : original.call(movement);
	}
}
