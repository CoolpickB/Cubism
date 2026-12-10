package dev.cubism.mixin.entity;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.gravity.GravityEntityAccess;
import dev.cubism.gravity.GravityLock;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

@Mixin(Entity.class)
public abstract class EntityMixin implements GravityEntityAccess {
	/** 与生物实体相同的间隙：沿引力方向地面在这么近的范围内时，不施加棱引力。 */
	@Unique private static final double EDGE_GRAVITY_GROUND_GAP = 3.0;
	/** 下一级台阶下方为本刻坠落预留的空间，使恰好等于台阶高度的落差仍然计入。 */
	@Unique private static final double STEP_DOWN_MARGIN = 0.1;

	@Shadow private Level level;
	@Shadow private Vec3 position;
	@Shadow public boolean noPhysics;

	@Shadow public abstract AABB getBoundingBox();
	@Shadow public abstract Vec3 getDeltaMovement();
	@Shadow public abstract void setDeltaMovement(Vec3 movement);
	@Shadow public abstract boolean onGround();
	@Shadow public abstract float maxUpStep();
	@Shadow public abstract double getGravity();
	@Shadow public abstract void setPos(double x, double y, double z);
	@Shadow private Vec3 collide(Vec3 movement) { return movement; }
	@Shadow public abstract boolean isInWater();
	@Shadow public abstract boolean isPassenger();
	@Shadow public abstract void setOnGround(boolean onGround);

	/** 实体在其当前移动开始时是否站在地面上。 */
	@Unique private boolean cubism$wasOnGround;
	/** 上一次坠落开始时所在的面区域，就像 {@code LivingEntityMixin} 为生物实体保存的那样。 */
	@Unique private int cubism$airStartFace = -1;
	@Unique private int cubism$spaceFace = -1;

	@Override
	public int cubism$spaceFace() {
		return this.cubism$spaceFace;
	}

	@Override
	public void cubism$setSpaceFace(int face) {
		this.cubism$spaceFace = face;
	}

	/**
	 * 物品、弹射物、下落的方块以及其他没有生物躯体的实体从这里获取引力。在棱上方，它们获得与
	 * {@code LivingEntityMixin} 中生物实体相同的引力：一旦它们在空中进入另一个面的区域，就会沿
	 * {@code CubeGravity.airGravity} 坠落。如果没有这一处理，箭会在对角线处折成直角。
	 */
	@Inject(method = "applyGravity", at = @At("HEAD"), cancellable = true)
	private void cubism$edgeGravity(CallbackInfo ci) {
		SeamLayout layout = SeamLayout.of(this.level);
		Vec3 space = layout == null ? null : SeamCrossing.spacePull(layout, (Entity) (Object) this);
		if (space != null) {
			this.setDeltaMovement(this.getDeltaMovement().add(space.scale(this.getGravity())));
			ci.cancel();
			return;
		}
		Vec3 pull = this.cubism$edgePull();
		double gravity = this.getGravity();
		if (pull != null && gravity != 0.0) {
			this.setDeltaMovement(this.getDeltaMovement().add(pull.scale(gravity)));
			ci.cancel();
		}
	}

	@Inject(method = "checkBelowWorld", at = @At("HEAD"), cancellable = true)
	private void cubism$lockedFallGoesOn(CallbackInfo ci) {
		SeamLayout layout = SeamLayout.of(this.level);
		// 太空没有底部：其存储 Y 就是立方体 Y，会延伸到远低于世界底部的地方。
		if (GravityLock.fallsOn((Entity) (Object) this)
			|| layout != null && layout.regionAt(Mth.floor(this.position.x), Mth.floor(this.position.z)) == SeamLayout.SPACE) {
			ci.cancel();
		}
	}

	@Override
	public @Nullable Vec3 cubism$edgePull() {
		SeamLayout layout = SeamLayout.of(this.level);
		if (layout == null) {
			return null;
		}
		int face = SeamInteraction.regionFace(layout, this.position.x, this.position.z);
		if (this.onGround() || this.cubism$airStartFace < 0 || GravityLock.locked((Entity) (Object) this)) {
			this.cubism$airStartFace = face;
			return null;
		}
		if (face == this.cubism$airStartFace) {
			return null;
		}
		Vec3 center = this.getBoundingBox().getCenter();
		Vec3 direction = layout.gravity.airGravity(center.x, center.y, center.z);
		boolean groundClose = direction != null
			&& !this.level.noCollision((Entity) (Object) this, this.getBoundingBox().expandTowards(direction.scale(EDGE_GRAVITY_GROUND_GAP)));
		return groundClose ? null : direction;
	}

	@Unique
	private boolean cubism$onCurve() {
		SeamLayout layout = SeamLayout.of(this.level);
		return layout != null && layout.nearDiagonal(Mth.floor(this.position.x), Mth.floor(this.position.y), Mth.floor(this.position.z), layout.edgeRounding());
	}

	/**
	 * 原版中船不会上台阶。圆角棱上方冰冻海面的冰呈整方块高的台阶，因此海面上的船只会爬上海面的下一级台阶，
	 * 不会爬上其他台阶：公路或墙的台阶会挡住它。
	 */
	@ModifyReturnValue(method = "maxUpStep", at = @At("RETURN"))
	private float cubism$boatStepOnSea(float step) {
		return (Object) this instanceof AbstractBoat && this.cubism$seaStepBeside() ? Math.max(step, 1.0F) : step;
	}

	/**
	 * 包围盒侧面的每一列都计入，而不仅是运动方向前方的那一列：被推着顶住台阶的船已经没有剩余运动，
	 * 它会卡在那里，直到后退再重新前进。
	 */
	@Unique
	private boolean cubism$seaStepBeside() {
		SeamLayout layout = SeamLayout.of(this.level);
		if (layout == null || layout.nether) {
			return false;
		}
		int seaLevel = this.level.getSeaLevel();
		int here = layout.seaLevelAt(Mth.floor(this.position.x), Mth.floor(this.position.z), seaLevel);
		if (Math.abs(this.position.y - here) > 0.5) {
			return false;
		}
		AABB box = this.getBoundingBox().inflate(0.5, 0.0, 0.5);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int x = Mth.floor(box.minX); x <= Mth.floor(box.maxX); x++) {
			for (int z = Mth.floor(box.minZ); z <= Mth.floor(box.maxZ); z++) {
				if (layout.seaLevelAt(x, z, seaLevel) == here + 1) {
					BlockState top = this.level.getBlockState(pos.set(x, here, z));
					if (top.is(BlockTags.ICE) || top.getFluidState().is(FluidTags.WATER)) {
						return true;
					}
				}
			}
		}
		return false;
	}

	@Inject(method = "move", at = @At("HEAD"))
	private void cubism$rememberGround(MoverType moverType, Vec3 delta, CallbackInfo ci) {
		this.cubism$wasOnGround = this.onGround();
	}

	/**
	 * 在圆角的棱上方，地面呈台阶状下降。走下不高于其可上台阶高度的台阶的生物实体会立即落到下一级台阶上，
	 * 就像原版会把它抬上升高的台阶一样。只有模拟该实体的一端执行此操作：服务端使用客户端的位置来检查玩家移动，
	 * 而该位置已经落地。
	 */
	@Inject(method = "move", at = @At("TAIL"))
	private void cubism$stepDownOnCurve(MoverType moverType, Vec3 delta, CallbackInfo ci) {
		if (moverType != MoverType.SELF || !this.cubism$wasOnGround || this.onGround() || delta.y > 0.0 || this.noPhysics
			|| !((Object) this instanceof LivingEntity living) || living.isFallFlying() || living.onClimbable() || this.isInWater()
			|| this.isPassenger() || living instanceof Player player && player.getAbilities().flying || !this.cubism$onCurve()) {
			return;
		}
		float step = this.maxUpStep();
		double reach = step + STEP_DOWN_MARGIN;
		Vec3 down = this.collide(new Vec3(0.0, -reach, 0.0));
		if (step <= 0.0F || down.y <= -reach + 1.0E-7) {
			return;
		}
		Vec3 drop = down;
		this.setPos(this.position.x + drop.x, this.position.y + drop.y, this.position.z + drop.z);
		this.setOnGround(true);
		Vec3 motion = this.getDeltaMovement();
		this.setDeltaMovement(new Vec3(motion.x, 0.0, motion.z));
	}

	@WrapOperation(method = "pick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"))
	private BlockHitResult cubism$pickAcrossSeams(Level level, ClipContext context, Operation<BlockHitResult> original) {
		SeamLayout layout = SeamLayout.of(level);
		return layout == null ? original.call(level, context) : SeamInteraction.clip(level, layout, context);
	}

	/*
	 * 距离越过接缝测量：另一个面区域中的点或实体按其显示的位置计算，即在此实体旁边，
	 * 而不是它存储在数百个方块之外的位置。生物的目标选择、消失和自然生成都通过这些方法读取距离。
	 */
	@ModifyReturnValue(method = "distanceToSqr(DDD)D", at = @At("RETURN"))
	private double cubism$pointDistanceAcrossSeams(
		double distance, @Local(argsOnly = true, ordinal = 0) double x, @Local(argsOnly = true, ordinal = 1) double y, @Local(argsOnly = true, ordinal = 2) double z
	) {
		Vec3 self = this.cubism$positionInRegionOf(x, z);
		return self == null ? distance : self.distanceToSqr(x, y, z);
	}

	@ModifyReturnValue(method = "distanceToSqr(Lnet/minecraft/world/phys/Vec3;)D", at = @At("RETURN"))
	private double cubism$vectorDistanceAcrossSeams(double distance, @Local(argsOnly = true) Vec3 pos) {
		Vec3 self = this.cubism$positionInRegionOf(pos.x, pos.z);
		return self == null ? distance : self.distanceToSqr(pos);
	}

	@ModifyReturnValue(method = "distanceTo(Lnet/minecraft/world/entity/Entity;)F", at = @At("RETURN"))
	private float cubism$entityDistanceAcrossSeams(float distance, @Local(argsOnly = true) Entity entity) {
		Vec3 self = this.cubism$positionInRegionOf(entity.getX(), entity.getZ());
		return self == null ? distance : (float) self.distanceTo(entity.position());
	}

	@ModifyReturnValue(method = "closerThan(Lnet/minecraft/world/entity/Entity;D)Z", at = @At("RETURN"))
	private boolean cubism$closerAcrossSeams(boolean closer, @Local(argsOnly = true) Entity other, @Local(argsOnly = true) double distance) {
		Vec3 self = this.cubism$positionInRegionOf(other.getX(), other.getZ());
		return self == null ? closer : self.closerThan(other.position(), distance);
	}

	/**
	 * 在大气层之上，面的楔形比其存储条带更宽。实体会在到达条带边缘之前移入太空（见 SeamLayout.spaceHandoff），
	 * 因此条带边缘像世界边界一样是墙，但只对每刻移动超过该余量的实体起作用。太空区域在其自身边缘也有墙。
	 */
	@ModifyReturnValue(
		method = "collectCollidersIgnoringWorldBorder(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/level/Level;Ljava/util/List;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;",
		at = @At("RETURN")
	)
	private static List<VoxelShape> cubism$stripWalls(List<VoxelShape> colliders, @Local(argsOnly = true) @Nullable Entity source, @Local(argsOnly = true) Level level, @Local(argsOnly = true) AABB box) {
		SeamLayout layout = source == null ? null : SeamLayout.of(level);
		Vec3 center = box.getCenter();
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, center.x, center.z);
		if (face < 0) {
			return colliders;
		}
		double half = face == SeamLayout.SPACE ? SeamLayout.SPACE_HALF : layout.spacing / 2.0;
		double minX = layout.offsetX(face) - half;
		double maxX = layout.offsetX(face) + half;
		double reach = Math.max(Math.max(box.getXsize(), box.getZsize()), 1.0) * 2.0;
		if (box.minX - minX > reach && maxX - box.maxX > reach && box.minZ + half > reach && half - box.maxZ > reach) {
			return colliders;
		}
		List<VoxelShape> all = new ArrayList<>(colliders);
		all.add(Shapes.join(
			Shapes.INFINITY,
			Shapes.box(minX, Double.NEGATIVE_INFINITY, -half + 1.0, maxX, Double.POSITIVE_INFINITY, half - 1.0),
			BooleanOp.ONLY_FIRST
		));
		return all;
	}

	/** 此实体已移入 {@code (x, z)} 所在的面区域；当它已经在该区域中时为 null。 */
	@Unique
	private @Nullable Vec3 cubism$positionInRegionOf(double x, double z) {
		SeamLayout layout = SeamLayout.of(this.level);
		int[] m = layout == null ? null : SeamInteraction.regionMotion(layout, this.position.x, this.position.z, x, z);
		return m == null ? null : SeamInteraction.move(m, this.position);
	}
}
