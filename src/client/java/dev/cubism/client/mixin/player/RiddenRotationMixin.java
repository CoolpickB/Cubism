package dev.cubism.client.mixin.player;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cubism.client.CubeFlight;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.animal.nautilus.AbstractNautilus;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 由本地玩家操控的坐骑转向屏幕朝向。靠近棱时视图坐标系会倾斜相机，而向下看得很远时，面的偏航角
 * 会在每刻之间摆动，因此坐骑曾在原地转圈。
 */
@Mixin({AbstractHorse.class, HappyGhast.class, AbstractNautilus.class})
public abstract class RiddenRotationMixin {
	@ModifyReturnValue(method = "getRiddenRotation", at = @At("RETURN"))
	private Vec2 cubism$screenHeading(Vec2 rotation, LivingEntity controller) {
		return controller instanceof LocalPlayer player ? new Vec2(rotation.x, CubeFlight.moveYaw(player)) : rotation;
	}
}
