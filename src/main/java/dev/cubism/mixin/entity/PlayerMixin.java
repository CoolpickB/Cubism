package dev.cubism.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.gravity.GravityLock;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Mixin(Player.class)
public abstract class PlayerMixin extends LivingEntity {
	protected PlayerMixin(EntityType<? extends LivingEntity> type, Level level) {
		super(type, level);
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void cubism$bootsTick(CallbackInfo ci) {
		GravityLock.tickBoots((Player) (Object) this);
	}

	/** 越过接缝的方块存储在另一个面区域中，但玩家可以在其显示的位置触及它。 */
	@Inject(method = "isWithinBlockInteractionRange", at = @At("RETURN"), cancellable = true)
	private void cubism$reachAcrossSeams(BlockPos pos, double buffer, CallbackInfoReturnable<Boolean> cir) {
		SeamLayout layout = cir.getReturnValueZ() ? null : SeamLayout.of(this.level());
		BlockPos shown = layout == null ? null : SeamInteraction.inRegionOf(layout, pos, this.getBlockX());
		if (shown != null) {
			double maxRange = ((Player) (Object) this).blockInteractionRange() + buffer;
			cir.setReturnValue(new AABB(shown).distanceToSqr(this.getEyePosition()) < maxRange * maxRange);
		}
	}

	/**
	 * 越过接缝的实体存储在另一个面区域中，但玩家可以在其显示的位置触及它。使用显示的包围盒再次调用时，
	 * 会再运行一次此检查，此时包围盒已经位于玩家所在的区域中。
	 */
	@Inject(method = "isWithinEntityInteractionRange(Lnet/minecraft/world/phys/AABB;D)Z", at = @At("RETURN"), cancellable = true)
	private void cubism$entityReachAcrossSeams(AABB box, double buffer, CallbackInfoReturnable<Boolean> cir) {
		AABB shown = cir.getReturnValueZ() ? null : this.cubism$shownBox(box);
		if (shown != null) {
			cir.setReturnValue(((Player) (Object) this).isWithinEntityInteractionRange(shown, buffer));
		}
	}

	@Inject(method = "isWithinAttackRange", at = @At("RETURN"), cancellable = true)
	private void cubism$attackReachAcrossSeams(ItemStack weapon, AABB box, double buffer, CallbackInfoReturnable<Boolean> cir) {
		AABB shown = cir.getReturnValueZ() ? null : this.cubism$shownBox(box);
		if (shown != null) {
			cir.setReturnValue(((Player) (Object) this).isWithinAttackRange(weapon, shown, buffer));
		}
	}

	/** 移入玩家所在区域的包围盒；当它已经在那里时为 null。 */
	@Unique
	private @Nullable AABB cubism$shownBox(AABB box) {
		SeamLayout layout = SeamLayout.of(this.level());
		AABB shown = layout == null ? box : SeamInteraction.intoRegionOf(layout, box, this.getX(), this.getZ());
		return shown == box ? null : shown;
	}

	@WrapOperation(method = "causeExtraKnockback", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDDLnet/minecraft/world/damagesource/DamageSource;FZ)V"))
	private void cubism$extraKnockbackAcrossSeam(
		LivingEntity target, double power, double xd, double zd, DamageSource source, float damage, boolean comesFromEffect, Operation<Void> original
	) {
		SeamLayout layout = SeamLayout.of(this.level());
		Vec3 direction = layout == null ? new Vec3(xd, 0.0, zd)
			: SeamInteraction.turnIntoRegionOf(layout, new Vec3(xd, 0.0, zd), this.getX(), this.getZ(), target.getX(), target.getZ());
		original.call(target, power, direction.x, direction.z, source, damage, comesFromEffect);
	}

	// 横扫也会击中显示在接缝另一侧、目标旁边的实体。
	@WrapOperation(method = "doSweepAttack", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getEntitiesOfClass(Ljava/lang/Class;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"))
	private <T> List<T> cubism$sweepAcrossSeams(Level level, Class<T> type, AABB box, Operation<List<T>> original) {
		SeamLayout layout = SeamLayout.of(level);
		Vec3 center = box.getCenter();
		return layout == null ? original.call(level, type, box) : SeamInteraction.acrossSeams(layout, center.x, center.z, box, area -> original.call(level, type, area));
	}

	// 玩家会拾取显示在接缝另一侧、自己旁边的物品和经验。
	@WrapOperation(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"))
	private List<Entity> cubism$pickUpAcrossSeams(Level level, Entity except, AABB box, Operation<List<Entity>> original) {
		SeamLayout layout = SeamLayout.of(level);
		return layout == null ? original.call(level, except, box) : SeamInteraction.acrossSeams(layout, this.getX(), this.getZ(), box, area -> original.call(level, except, area));
	}

	// 横扫沿玩家的视线方向推动，这是玩家所在区域中的方向。
	@WrapOperation(method = "doSweepAttack", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDDLnet/minecraft/world/damagesource/DamageSource;F)V"))
	private void cubism$sweepKnockbackAcrossSeam(LivingEntity target, double power, double xd, double zd, DamageSource source, float damage, Operation<Void> original) {
		SeamLayout layout = SeamLayout.of(this.level());
		Vec3 direction = layout == null ? new Vec3(xd, 0.0, zd)
			: SeamInteraction.turnIntoRegionOf(layout, new Vec3(xd, 0.0, zd), this.getX(), this.getZ(), target.getX(), target.getZ());
		original.call(target, power, direction.x, direction.z, source, damage);
	}
}
