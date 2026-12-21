package dev.cubism.mixin.border;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.border.SurfaceBorder;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The free space checks of spawning and teleports see the same wall as movement, see SurfaceBorder.wall. */
@Mixin(CollisionGetter.class)
public interface CollisionGetterMixin {
	@WrapOperation(
		method = "borderCollision",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/border/WorldBorder;getCollisionShape()Lnet/minecraft/world/phys/shapes/VoxelShape;")
	)
	private VoxelShape cubism$surfaceWall(WorldBorder border, Operation<VoxelShape> original, @Local(argsOnly = true) AABB box) {
		VoxelShape wall = SurfaceBorder.wall(border, box);
		if (wall == null) {
			return original.call(border);
		}
		// Only the few boxes of the slopes that reach into the box, so joining them stays quick.
		for (AABB part : SurfaceBorder.slopeWall(border, box)) {
			wall = Shapes.or(wall, Shapes.create(part));
		}
		return wall;
	}
}
