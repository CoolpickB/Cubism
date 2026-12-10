package dev.cubism.neoforge.mixin;

import dev.cubism.client.CubismClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The place where Fabric fires its client level change event, which it skips when the game leaves a level. */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
	@Inject(method = "updateLevelInEngines(Lnet/minecraft/client/multiplayer/ClientLevel;Z)V", at = @At("TAIL"))
	private void cubism$afterLevelChange(ClientLevel level, boolean stopSound, CallbackInfo ci) {
		if (level != null) {
			CubismClient.onLevelChange(level);
		}
	}
}
