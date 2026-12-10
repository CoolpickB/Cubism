package dev.cubism.mixin.entity;

import dev.cubism.cube.SeamLayout;
import dev.cubism.cube.SeamPaths;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(ThrownTrident.class)
public abstract class ThrownTridentMixin extends AbstractArrow {
	protected ThrownTridentMixin(EntityType<? extends AbstractArrow> type, Level level) {
		super(type, level);
	}

	/**
	 * 忠诚三叉戟会转向其主人的存储眼睛位置。当主人在另一个面上时，该位置在存储中远在数千个方块之外，
	 * 三叉戟会绕着立方体飞行而不是飞回来。它会像末影之眼那样，转向在其所在面的展开平面中显示的眼睛位置。
	 * 旋转到面坐标系中的眼睛位置在棱的下方，三叉戟会从那里的地面中穿过，而不是从上方飞过。
	 */
	@ModifyVariable(method = "tick", at = @At(value = "STORE", ordinal = 0))
	private Vec3 cubism$returnAcrossSeam(Vec3 toOwner) {
		SeamLayout layout = SeamLayout.of(this.level());
		if (layout == null) {
			return toOwner;
		}
		return SeamPaths.aim(layout, this.position(), this.position().add(toOwner)).subtract(this.position());
	}
}
