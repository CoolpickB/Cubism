package dev.cubism.client.compat.flashback.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.moulberry.flashback.playback.ReplayServer;
import dev.cubism.client.compat.flashback.ReplayCube;
import dev.cubism.network.CubeNetworking;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** 回放服务端从录制中读取立方体的形状，并将载荷原样传给观看者。 */
@Mixin(ReplayServer.class)
public abstract class ReplayServerMixin {
	@ModifyExpressionValue(
		method = "handleGamePacket",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/common/ClientboundCustomPayloadPacket;payload()Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;")
	)
	private CustomPacketPayload cubism$readSeam(CustomPacketPayload payload) {
		if (payload instanceof CubeNetworking.SeamPayload seam) {
			ReplayCube.apply((ReplayServer) (Object) this, seam);
		}
		return payload;
	}
}
