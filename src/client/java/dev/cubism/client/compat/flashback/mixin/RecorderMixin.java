package dev.cubism.client.compat.flashback.mixin;

import com.moulberry.flashback.io.AsyncReplaySaver;
import com.moulberry.flashback.record.Recorder;
import dev.cubism.client.SeamChunkCacheAccess;
import dev.cubism.client.SeamClient;
import dev.cubism.network.CubeNetworking;
import io.netty.buffer.ByteBuf;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Flashback 快照会根据客户端状态重建加入过程，而立方体的形状不在其中。在加入之后开始的录制，以及第一个
 * 之后的每个快照，回放时都会显示为一排六个楔形。形状紧跟在登录数据包之后、区块之前发送，与真实加入时
 * 一样：客户端区块缓存需要布局才能保留其他面的区块。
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

	/**
	 * 快照读取原版存储中的区块，而相邻面的区块保存在其外。在它们加载之后才开始的录制，将只包含玩家所在的面。
	 */
	@Inject(method = "writeChunkDataSnapshot", at = @At("TAIL"))
	private void cubism$writeSeamChunks(AtomicReferenceArray<LevelChunk> chunksList, ClientChunkCache cache, ClientLevel level,
		LocalPlayer player, List<Packet<? super ClientGamePacketListener>> gamePackets, CallbackInfo ci) {
		for (LevelChunk chunk : ((SeamChunkCacheAccess) cache).cubism$seamChunks()) {
			gamePackets.add(new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null));
		}
	}
}
