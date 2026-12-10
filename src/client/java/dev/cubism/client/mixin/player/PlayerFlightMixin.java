package dev.cubism.client.mixin.player;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.client.CubeFlight;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

/** 本地玩家在 {@link CubeFlight} 的空中坐标系中以原版物理飞行。 */
@Mixin(Player.class)
public abstract class PlayerFlightMixin {
	@WrapMethod(method = "travel")
	private void cubism$travelInAirFrame(Vec3 input, Operation<Void> original) {
		if (!((Object) this instanceof LocalPlayer player) || !CubeFlight.enterFrame(player)) {
			original.call(input);
			return;
		}
		try {
			original.call(input);
		} finally {
			CubeFlight.leaveFrame(player);
		}
	}
}
