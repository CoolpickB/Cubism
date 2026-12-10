package dev.cubism.neoforge.mixin;

import dev.cubism.client.CubismClient;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The place where Fabric fires its event at the start of a play connection. */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
	@Inject(method = "<init>", at = @At("RETURN"))
	private void cubism$onConnectionStart(CallbackInfo ci) {
		CubismClient.onConnectionStart();
	}
}
