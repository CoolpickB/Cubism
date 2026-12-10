package dev.cubism.mixin.network;

import dev.cubism.network.CubeNetworking;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 客户端无论在何处获得 level，都需要立方体的形状，见 {@link CubeNetworking#sendSeam}。 */
@Mixin(PlayerList.class)
public abstract class PlayerListMixin {
	@Inject(method = "sendLevelInfo", at = @At("TAIL"))
	private void cubism$sendSeam(ServerPlayer player, ServerLevel level, CallbackInfo ci) {
		CubeNetworking.sendSeam(player, level.getServer());
	}
}
