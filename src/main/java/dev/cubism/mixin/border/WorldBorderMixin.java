package dev.cubism.mixin.border;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.border.SurfaceBorder;
import dev.cubism.cube.SeamLayout;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * On a cube the border measures its square over the surface (see SurfaceBorder). Every other check of vanilla goes
 * through these methods: blocks, chunks and boxes call {@code isWithinBounds} with a column, and the damage and the
 * warning read {@code getDistanceToBorder}. Nothing on the cube is outside a border larger than the whole surface, and
 * nothing is near it (see SurfaceBorder.beyond).
 */
@Mixin(WorldBorder.class)
public abstract class WorldBorderMixin implements SurfaceBorder.Holder {
	@Unique
	private @Nullable SeamLayout cubism$layout;

	@Override
	public @Nullable SeamLayout cubism$layout() {
		return this.cubism$layout;
	}

	@Override
	public void cubism$setLayout(@Nullable SeamLayout layout) {
		this.cubism$layout = layout;
	}

	/** The cube when the border is small enough to reach any of it, else null. */
	@Unique
	private @Nullable SeamLayout cubism$wrapping(double margin) {
		SeamLayout layout = this.cubism$layout;
		WorldBorder border = (WorldBorder) (Object) this;
		return layout != null && SurfaceBorder.wraps(layout, border.getSize() / 2.0 + margin) ? layout : null;
	}

	@Unique
	private double cubism$distance(SeamLayout layout, double x, double z) {
		WorldBorder border = (WorldBorder) (Object) this;
		return SurfaceBorder.distance(layout, border.getCenterX(), border.getCenterZ(), x, z);
	}

	@WrapMethod(method = "isWithinBounds(DDD)Z")
	private boolean cubism$withinOnSurface(double x, double z, double margin, Operation<Boolean> original) {
		SeamLayout cube = this.cubism$layout;
		if (cube != null && !SurfaceBorder.wraps(cube, ((WorldBorder) (Object) this).getSize() / 2.0 + margin)) {
			return true;
		}
		SeamLayout layout = this.cubism$wrapping(margin);
		double distance = layout == null ? Double.NaN : this.cubism$distance(layout, x, z);
		return Double.isNaN(distance) ? original.call(x, z, margin) : distance < ((WorldBorder) (Object) this).getSize() / 2.0 + margin;
	}

	@WrapMethod(method = "getDistanceToBorder(DD)D")
	private double cubism$distanceOnSurface(double x, double z, Operation<Double> original) {
		if (SurfaceBorder.beyond((WorldBorder) (Object) this)) {
			return Double.MAX_VALUE;
		}
		SeamLayout layout = this.cubism$wrapping(0.0);
		double distance = layout == null ? Double.NaN : this.cubism$distance(layout, x, z);
		return Double.isNaN(distance) ? original.call(x, z) : ((WorldBorder) (Object) this).getSize() / 2.0 - distance;
	}

	/** Under the surface the wall can bend down the slope between two faces, far from its line on the surface. */
	@WrapMethod(method = "isInsideCloseToBorder")
	private boolean cubism$closeToSlope(Entity entity, AABB box, Operation<Boolean> original) {
		if (SurfaceBorder.beyond((WorldBorder) (Object) this)) {
			return false;
		}
		if (original.call(entity, box)) {
			return true;
		}
		SeamLayout layout = this.cubism$wrapping(0.0);
		double size = Math.max(Mth.absMax(box.getXsize(), box.getZsize()), 1.0);
		return layout != null
			&& ((WorldBorder) (Object) this).isWithinBounds(entity.getX(), entity.getZ(), size)
			&& SurfaceBorder.nearSlope(layout, box, size * 2.0 + 2.0);
	}

	@WrapMethod(method = "clampVec3ToBound(DDD)Lnet/minecraft/world/phys/Vec3;")
	private Vec3 cubism$clampOnSurface(double x, double y, double z, Operation<Vec3> original) {
		if (SurfaceBorder.beyond((WorldBorder) (Object) this)) {
			return new Vec3(x, y, z);
		}
		SeamLayout layout = this.cubism$wrapping(0.0);
		WorldBorder border = (WorldBorder) (Object) this;
		Vec3 clamped = layout == null ? null : SurfaceBorder.clamp(layout, border.getCenterX(), border.getCenterZ(), border.getSize() / 2.0, x, y, z);
		return clamped == null ? original.call(x, y, z) : clamped;
	}
}
