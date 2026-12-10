package dev.cubism.neoforge.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.seam.SeamContact;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** EntityContactMixin's bounce across a seam, for the call that NeoForge gives the position of the block. */
@Mixin(Entity.class)
public abstract class EntityMixin {
	@WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;restituteMovementAfterCollisions(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;ZZLnet/minecraft/world/phys/Vec3;)V"))
	private void cubism$bounceAcrossSeam(Entity entity, BlockPos pos, BlockState state, boolean xCollision, boolean zCollision, Vec3 movement, Operation<Void> original) {
		original.call(entity, SeamContact.real(entity.level(), pos), SeamContact.acting(entity.level(), pos, state), xCollision, zCollision, movement);
	}
}
