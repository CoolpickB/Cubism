package dev.cubism.compat.server_replay.mixin;

import dev.cubism.seam.SeamTrackingView;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 录制的第一个快照会发送玩家周围正方形范围内的区块，而相邻面的区块在存储中位于该范围之外。回放中只显示玩家所在
 * 的面，直到切换维度时才再次发送它们。
 */
@Mixin(targets = "net.casual.arcade.replay.recorder.player.ReplayPlayerRecorder", remap = false)
public abstract class ReplayPlayerRecorderMixin {
	@Shadow
	public abstract ServerPlayer getPlayerOrThrow();

	@Inject(method = "forEachChunk", at = @At("HEAD"), cancellable = true)
	private void cubism$seamChunks(Consumer<ChunkPos> consumer, CallbackInfo ci) {
		if (this.getPlayerOrThrow().getChunkTrackingView() instanceof SeamTrackingView view) {
			view.forEach(consumer);
			ci.cancel();
		}
	}
}
