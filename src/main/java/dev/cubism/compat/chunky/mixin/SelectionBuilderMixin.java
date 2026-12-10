package dev.cubism.compat.chunky.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.compat.chunky.CubeBorder;
import org.popcraft.chunky.Chunky;
import org.popcraft.chunky.Selection;
import org.popcraft.chunky.platform.World;
import org.popcraft.chunky.shape.ShapeType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 立方体世界中的选区初始为整个立方体，因此 {@code /chunky start} 会生成每个面。Chunky 的默认选区是以存储坐标
 * 0, 0 为中心、半径 500 的正方形，只包含第一个面的中间部分。
 */
@Mixin(value = Selection.Builder.class, remap = false)
public abstract class SelectionBuilderMixin {
	@Shadow
	private World world;
	@Shadow
	private double centerX;
	@Shadow
	private double centerZ;
	@Shadow
	private double radiusX;
	@Shadow
	private double radiusZ;
	@Shadow
	private String shape;

	@Shadow
	public abstract Selection.Builder worldborder();

	@Inject(method = "<init>", at = @At("TAIL"))
	private void cubism$wholeCube(Chunky chunky, World world, CallbackInfo ci) {
		if (world.getWorldBorder() instanceof CubeBorder) {
			this.worldborder();
		}
	}

	/** Chunky 在 {@code worldborder} 上保持形状，而它自己的边界是正方形。立方体边界是矩形。 */
	@Inject(method = "worldborder", at = @At("RETURN"))
	private void cubism$cubeShape(CallbackInfoReturnable<Selection.Builder> cir) {
		if (this.world.getWorldBorder() instanceof CubeBorder border) {
			this.shape = border.getShape();
		}
	}

	/** 玩家未更改的选区会跟随新世界：如果是立方体世界，就设为其整个立方体。 */
	@WrapMethod(method = "world")
	private Selection.Builder cubism$followWorld(World next, Operation<Selection.Builder> original) {
		boolean unchanged = this.isDefault() || this.isWholeCube();
		Selection.Builder builder = original.call(next);
		if (unchanged && next.getWorldBorder() instanceof CubeBorder) {
			this.worldborder();
		}
		return builder;
	}

	private boolean isDefault() {
		return this.centerX == Selection.DEFAULT_CENTER_X && this.centerZ == Selection.DEFAULT_CENTER_Z && this.radiusX == Selection.DEFAULT_RADIUS
			&& this.radiusZ == Selection.DEFAULT_RADIUS && ShapeType.SQUARE.equals(this.shape);
	}

	private boolean isWholeCube() {
		return this.world.getWorldBorder() instanceof CubeBorder border && this.centerX == border.getCenter().getX()
			&& this.centerZ == border.getCenter().getZ() && this.radiusX == border.getRadiusX() && this.radiusZ == border.getRadiusZ()
			&& border.getShape().equals(this.shape);
	}
}
