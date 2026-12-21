package dev.cubism.mixin.border;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.border.SurfaceBorder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.level.Level;
import com.google.common.collect.ImmutableList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** The wall that stops an entity at a border on a cube follows the surface, see SurfaceBorder.wall. */
@Mixin(Entity.class)
public abstract class EntityMixin {
	@WrapOperation(
		method = "collectCollidersIgnoringWorldBorder(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/level/Level;Ljava/util/List;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/border/WorldBorder;getCollisionShape()Lnet/minecraft/world/phys/shapes/VoxelShape;")
	)
	private static VoxelShape cubism$surfaceWall(WorldBorder border, Operation<VoxelShape> original, @Local(argsOnly = true) AABB box) {
		VoxelShape wall = SurfaceBorder.wall(border, box);
		return wall != null ? wall : original.call(border);
	}

	/**
	 * The wall down a slope between faces is cut in steps of a block, which an entity could stand on and jump up. The
	 * border is a smooth slope, so near it nothing moves up it, and what rests on it slides down.
	 */
	@ModifyVariable(method = "move", at = @At("HEAD"), argsOnly = true)
	private Vec3 cubism$slideDownSlope(Vec3 movement, @Local(argsOnly = true) MoverType type) {
		Entity self = (Entity) (Object) this;
		// Vanilla's border does not stop what passes through blocks, such as a spectator.
		if (type != MoverType.SELF && type != MoverType.PLAYER || self.noPhysics) {
			return movement;
		}
		WorldBorder border = self.level().getWorldBorder();
		AABB box = self.getBoundingBox();
		if (!border.isInsideCloseToBorder(self, box)) {
			return movement;
		}
		Vec3 moved = movement;
		Vec3 velocity = self.getDeltaMovement();
		// A flying player was slid down the steps onto the next one, which landed it and ended the flight. Near an edge
		// the flight frame is tilted, so flying forward into the wall went down it too. Only a sneak takes it down.
		boolean flying = self instanceof Player player && player.getAbilities().flying;
		boolean contact = false;
		for (SurfaceBorder.SlopeContact slope : SurfaceBorder.slopeContacts(border, box, CUBISM$SLOPE_NEAR)) {
			double slide = slope.resting() && !flying ? CUBISM$SLIDE : 0.0;
			moved = cubism$atLeast(moved, slope.down(), slide);
			velocity = cubism$atLeast(velocity, slope.down(), slide);
			contact = true;
		}
		if (contact && flying && !self.isShiftKeyDown() && moved.y < 0.0) {
			moved = new Vec3(moved.x, 0.0, moved.z);
			velocity = new Vec3(velocity.x, Math.max(velocity.y, 0.0), velocity.z);
		}
		if (moved != movement) {
			self.setDeltaMovement(velocity);
		}
		return moved;
	}

	/** The vector with at least {@code least} of it along the unit step {@code down}. */
	@Unique
	private static Vec3 cubism$atLeast(Vec3 v, Vec3 down, double least) {
		double along = v.x * down.x + v.z * down.z;
		return along >= least ? v : v.add(down.scale(least - along));
	}

	/** How near the wall down a slope an entity stops moving up it. */
	@Unique
	private static final double CUBISM$SLOPE_NEAR = 0.6;
	/** How fast an entity that rests on the wall down a slope slides down it, in blocks a tick. */
	@Unique
	private static final double CUBISM$SLIDE = 0.25;

	/** The wall down the slopes between faces goes in as its own boxes, see SurfaceBorder.slopeWall. */
	@WrapOperation(
		method = "collectCollidersIgnoringWorldBorder(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/level/Level;Ljava/util/List;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;",
		at = @At(value = "INVOKE", target = "Lcom/google/common/collect/ImmutableList$Builder;add(Ljava/lang/Object;)Lcom/google/common/collect/ImmutableList$Builder;")
	)
	private static ImmutableList.Builder<Object> cubism$slopeWall(
		ImmutableList.Builder<Object> builder, Object wall, Operation<ImmutableList.Builder<Object>> original,
		@Local(argsOnly = true) Level level, @Local(argsOnly = true) AABB box
	) {
		original.call(builder, wall);
		for (AABB part : SurfaceBorder.slopeWall(level.getWorldBorder(), box)) {
			builder.add(Shapes.create(part));
		}
		return builder;
	}
}
