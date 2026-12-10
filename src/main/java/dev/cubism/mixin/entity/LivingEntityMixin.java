package dev.cubism.mixin.entity;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.gravity.GravityLock;
import dev.cubism.seam.SeamContact;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin extends Entity {
	/** 只有沿引力方向距地面这么远（以方块计）时，棱引力才开始生效。 */
	@Unique private static final double EDGE_GRAVITY_GROUND_GAP = 3.0;
	/** 零引力下每刻跳跃或潜行产生的竖直推力，与在水中一样。 */
	@Unique private static final double SPACE_SWIM_RISE = 0.04;
	/** 实体上一次站立或飞行时所在的面区域，在第一个空中刻之前为 -1。 */
	@Unique private int cubism$fallStartFace = -1;

	@Shadow protected boolean jumping;

	public LivingEntityMixin(EntityType<?> type, Level level) {
		super(type, level);
	}

	// 楔形之外地面的摩擦力就是接缝另一侧方块的摩擦力（见 SeamContact）。
	@WrapOperation(method = "travelInAir", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState cubism$frictionAcrossSeam(Level level, BlockPos pos, Operation<BlockState> original) {
		return SeamContact.acting(level, pos, original.call(level, pos));
	}

	/** 生物沿接缝渲染所显示的射线，穿过两个面的方块，看到接缝另一侧的目标。 */
	@Inject(
		method = "hasLineOfSight(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/level/ClipContext$Block;Lnet/minecraft/world/level/ClipContext$Fluid;D)Z",
		at = @At("HEAD"),
		cancellable = true
	)
	private void cubism$lineOfSightAcrossSeams(Entity target, ClipContext.Block block, ClipContext.Fluid fluid, double eyeY, CallbackInfoReturnable<Boolean> cir) {
		SeamLayout layout = target.level() == this.level() ? SeamLayout.of(this.level()) : null;
		int[] m = layout == null ? null : SeamInteraction.regionMotion(layout, target.getX(), target.getZ(), this.getX(), this.getZ());
		if (m == null) {
			return;
		}
		Vec3 from = new Vec3(this.getX(), this.getEyeY(), this.getZ());
		Vec3 to = SeamInteraction.move(m, new Vec3(target.getX(), eyeY, target.getZ()));
		cir.setReturnValue(
			to.distanceTo(from) <= 128.0 && SeamInteraction.clip(this.level(), layout, new ClipContext(from, to, block, fluid, this)).getType() == HitResult.Type.MISS
		);
	}

	// 击退方向背离攻击者显示的位置，即使攻击者存储在另一个面区域中也是如此。
	@ModifyExpressionValue(method = "dealDefaultKnockback", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/damagesource/DamageSource;getSourcePosition()Lnet/minecraft/world/phys/Vec3;"))
	private @Nullable Vec3 cubism$sourceInOwnRegion(@Nullable Vec3 source) {
		SeamLayout layout = source == null ? null : SeamLayout.of(this.level());
		return layout == null ? source : SeamInteraction.intoRegionOf(layout, source, this.getX(), this.getZ());
	}

	// 额外击退跟随攻击者的视线方向，这是其自身区域中的方向。
	@WrapOperation(method = "causeExtraKnockback", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDDLnet/minecraft/world/damagesource/DamageSource;FZ)V"))
	private void cubism$extraKnockbackAcrossSeam(
		LivingEntity target, double power, double xd, double zd, DamageSource source, float damage, boolean comesFromEffect, Operation<Void> original
	) {
		SeamLayout layout = SeamLayout.of(this.level());
		Vec3 direction = layout == null ? new Vec3(xd, 0.0, zd)
			: SeamInteraction.turnIntoRegionOf(layout, new Vec3(xd, 0.0, zd), this.getX(), this.getZ(), target.getX(), target.getZ());
		original.call(target, power, direction.x, direction.z, source, damage, comesFromEffect);
	}

	/**
	 * 原版在面的坐标系中竖直向下施加引力。在棱上方，引力转为 {@code CubeGravity.airGravity}，
	 * 并以与原版引力相同的阻力施加。仅在沿引力方向附近没有地面时如此：圆角的棱是由方块组成的阶梯，
	 * 而在每次从一级台阶落到下一级的短暂下落中施加引力，会使实体沿阶梯滑下。越过对角线后，
	 * 下一个面的地面位于引力方向上，而不是正下方。停留在其起始面上的坠落保持原版引力，即使在棱附近也是如此。
	 */
	@Inject(method = "travelInAir", at = @At("TAIL"))
	private void cubism$edgeGravity(Vec3 input, CallbackInfo ci) {
		SeamLayout layout = SeamLayout.of(this.level());
		if (layout == null) {
			return;
		}
		// 在太空中，区域的坐标系就是立方体坐标系，原版引力指向 UP 面的底部。
		// 它被替换为太空的引力，在外逸层之外为零，因此物体会在那里漂浮。
		Vec3 space = SeamCrossing.spacePull(layout, this);
		if (space != null) {
			if (!this.isNoGravity() && !((LivingEntity) (Object) this).hasEffect(MobEffects.LEVITATION) && !((Object) this instanceof Player player && player.getAbilities().flying)) {
				double gravity = this.getEffectiveGravity();
				this.setDeltaMovement(this.getDeltaMovement().add(gravity * space.x * 0.91, gravity * (space.y + 1.0) * 0.98, gravity * space.z * 0.91));
			}
			// 没有引力时，物体没有可以借力的东西，因此跳跃会上升、潜行会下沉，就像游泳时一样。上方
			// 就是视图中显示的上方：远离立方体中心，与行星的相机坐标系一致。
			// 推力随引力减弱而增强，因此坠落和游泳之间没有突变。
			double authority = 1.0 - Math.min(1.0, space.length());
			if (authority > 0.02 && (Object) this instanceof Player swimmer && !swimmer.getAbilities().flying && this.jumping != swimmer.isShiftKeyDown()) {
				Vec3 center = this.getBoundingBox().getCenter();
				Vec3 up = layout.cubeOffset(SeamLayout.SPACE, center.x, center.y, center.z);
				if (up.lengthSqr() > 1.0E-6) {
					this.setDeltaMovement(this.getDeltaMovement().add(up.normalize().scale(authority * (this.jumping ? SPACE_SWIM_RISE : -SPACE_SWIM_RISE))));
				}
			}
			return;
		}
		int face = SeamInteraction.regionFace(layout, this.getX(), this.getZ());
		if (this.onGround() || ((LivingEntity) (Object) this).hasEffect(MobEffects.LEVITATION) || GravityLock.locked(this)
			|| (Object) this instanceof Player player && player.getAbilities().flying || this.cubism$fallStartFace < 0) {
			this.cubism$fallStartFace = face;
			return;
		}
		if (face == this.cubism$fallStartFace) {
			return;
		}
		Vec3 center = this.getBoundingBox().getCenter();
		Vec3 direction = layout.gravity.airGravity(center.x, center.y, center.z);
		if (direction == null || !this.level().noCollision(this, this.getBoundingBox().expandTowards(direction.scale(EDGE_GRAVITY_GROUND_GAP)))) {
			return;
		}
		double gravity = this.getEffectiveGravity();
		this.setDeltaMovement(this.getDeltaMovement().add(gravity * direction.x * 0.91, gravity * (direction.y + 1.0) * 0.98, gravity * direction.z * 0.91));
	}
}
