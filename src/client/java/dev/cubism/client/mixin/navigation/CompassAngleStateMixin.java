package dev.cubism.client.mixin.navigation;

import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.cube.SeamPaths;
import net.minecraft.client.renderer.item.properties.numeric.CompassAngleState;
import net.minecraft.world.entity.ItemOwner;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** 指南针指向越过棱、位于另一个面上的目标，方向为展开平面中的直线。 */
@Mixin(CompassAngleState.class)
public abstract class CompassAngleStateMixin {
	@ModifyVariable(method = "getAngleFromEntityToPos", at = @At("STORE"), ordinal = 0)
	private static Vec3 cubism$unfoldTarget(Vec3 target, ItemOwner owner) {
		SeamLayout layout = SeamClient.layout;
		return layout == null ? target : SeamPaths.aim(layout, owner.position(), target);
	}
}
