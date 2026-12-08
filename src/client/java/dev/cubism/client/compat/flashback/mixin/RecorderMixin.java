package dev.cubism.client.compat.flashback.mixin;

import com.moulberry.flashback.io.AsyncReplaySaver;
import com.moulberry.flashback.record.Recorder;
import dev.cubism.client.SeamClient;
import dev.cubism.network.CubeNetworking;
import io.netty.buffer.ByteBuf;
import java.util.List;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A Flashback snapshot rebuilds the join from the state of the client, and the shape of the cube is not part of it.
 * A recording started after the join, and each snapshot after the first, would play back as six wedges in a row. The
 * shape goes right after the login packet, before the chunks, as on a real join: the client chunk cache needs the
 * layout to keep the chunks of the other faces.
 */
@Mixin(Recorder.class)
public abstract class RecorderMixin {
	@Shadow
	@Final
	private AsyncReplaySaver asyncReplaySaver;

	@Shadow
	private StreamCodec<ByteBuf, Packet<? super ClientGamePacketListener>> gamePacketCodec;

	@Inject(method = "writeSnapshot", at = @At(value = "INVOKE", target = "Lcom/moulberry/flashback/record/Recorder;writeCreateLocalPlayer()V"))
	private void cubism$writeSeam(boolean asActualSnapshot, CallbackInfo ci) {
		CubeNetworking.SeamPayload seam = SeamClient.seam;
		if (seam != null) {
			this.asyncReplaySaver.writeGamePackets(this.gamePacketCodec, List.of(new ClientboundCustomPayloadPacket(seam)));
		}
	}
}
