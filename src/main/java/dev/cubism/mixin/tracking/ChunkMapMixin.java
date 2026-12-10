package dev.cubism.mixin.tracking;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.debug.LoadTrace;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.seam.SeamTrackingView;
import dev.cubism.cube.SeamLayout;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.TriState;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** 向玩家发送其能跨接缝看到的相邻面区块，连同原版的正方形范围。 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin {
	private static final int SEAM_HOLD_CHUNKS = 4;
	private static final int SEAM_NEAR_CHUNKS = 8;

	@Shadow @Final ServerLevel level;
	@Shadow private volatile Long2ObjectLinkedOpenHashMap<ChunkHolder> visibleChunkMap;

	@Shadow
	protected abstract boolean anyPlayerCloseEnoughForSpawningInternal(ChunkPos pos);

	@Shadow
	protected abstract int getPlayerViewDistance(ServerPlayer player);

	@Shadow
	protected abstract void applyChunkTrackingView(ServerPlayer player, ChunkTrackingView next);

	@Shadow
	protected abstract void markChunkPendingToSend(ServerPlayer player, ChunkPos pos);

	@Shadow
	private static void dropChunk(ServerPlayer player, ChunkPos pos) {
		throw new AssertionError();
	}

	@Inject(method = "scheduleChunkLoad", at = @At("HEAD"))
	private void cubism$countLoad(CallbackInfoReturnable<?> cir) {
		LoadTrace.LOADS.incrementAndGet();
	}

	@Inject(method = "save(Lnet/minecraft/world/level/chunk/ChunkAccess;)Z", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/storage/SerializableChunkData;copyOf(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/ChunkAccess;)Lnet/minecraft/world/level/chunk/storage/SerializableChunkData;"))
	private void cubism$countSave(CallbackInfoReturnable<Boolean> cir) {
		LoadTrace.SAVES.incrementAndGet();
	}

	@Inject(method = "updateChunkTracking", at = @At("HEAD"), cancellable = true)
	private void cubism$seamTracking(ServerPlayer player, CallbackInfo ci) {
		SeamLayout layout = SeamLayout.forTracking(this.level);
		if (layout == null) {
			return;
		}
		ci.cancel();
		int viewDistance = this.getPlayerViewDistance(player);
		// 原版从玩家所在区块起算距离，这比从玩家本身起算多出约一个区块。
		// 没有这个额外区块时，某个面的远环只有在玩家站在该面上时
		// 才会显示。
		int seamDistance = viewDistance + 1;
		LongOpenHashSet seamChunks = new LongOpenHashSet();
		layout.collectNeighborChunks(player.getBlockX(), player.getBlockY(), player.getBlockZ(), seamDistance, seamChunks);
		if (player.getChunkTrackingView() instanceof SeamTrackingView previous) {
			// 刚离开距离范围的区块会在玩家再走几个区块的路程内保留，这样沿棱移动时
			// 不会反复丢弃并重新发送距离边界处的区块。玩家刚离开的那个面的正方形
			// 也会保留，这样穿越时不会丢弃它、再把它作为接缝区块重新发送。
			LongOpenHashSet loose = new LongOpenHashSet();
			layout.collectNeighborChunks(player.getBlockX(), player.getBlockY(), player.getBlockZ(), seamDistance + SEAM_HOLD_CHUNKS, loose);
			previous.forEach(pos -> {
				if (loose.contains(pos.pack())) {
					seamChunks.add(pos.pack());
				}
			});
		}
		LongOpenHashSet nearSeamChunks = new LongOpenHashSet();
		layout.collectNeighborChunks(player.getBlockX(), player.getBlockY(), player.getBlockZ(), Math.min(viewDistance, SEAM_NEAR_CHUNKS), nearSeamChunks);
		LongOpenHashSet simulatedSeamChunks = new LongOpenHashSet();
		int simulationDistance = Math.min(viewDistance, this.level.getServer().getPlayerList().getSimulationDistance());
		layout.collectNeighborChunks(player.getBlockX(), player.getBlockY(), player.getBlockZ(), simulationDistance, simulatedSeamChunks);
		int region = layout.regionAt(player.getBlockX(), player.getBlockZ());
		int regionX = layout.offsetX(region < 0 ? layout.faceIndexAt(player.getBlockX()) : region);
		int half = region == SeamLayout.SPACE ? SeamLayout.SPACE_HALF : layout.spacing / 2;
		SeamTrackingView next = new SeamTrackingView(
			new ChunkTrackingView.Positioned(player.chunkPosition(), viewDistance),
			SectionPos.blockToSectionCoord(regionX - half), SectionPos.blockToSectionCoord(regionX + half),
			SectionPos.blockToSectionCoord(-half), SectionPos.blockToSectionCoord(half),
			seamChunks, nearSeamChunks, simulatedSeamChunks
		);
		if (!next.equals(player.getChunkTrackingView())) {
			next.addTickets(this.level, player);
			this.applyChunkTrackingView(player, next);
		}
	}

	/** 原版只对两个正方形视野求差。对于其他任何组合，它会丢弃所有区块并重新发送所有区块。 */
	@Inject(method = "applyChunkTrackingView", at = @At("HEAD"), cancellable = true)
	private void cubism$applySeamView(ServerPlayer player, ChunkTrackingView next, CallbackInfo ci) {
		ChunkTrackingView previous = player.getChunkTrackingView();
		if (!(next instanceof SeamTrackingView) && !(previous instanceof SeamTrackingView)) {
			return;
		}
		ci.cancel();
		if (player.level() != this.level) {
			return;
		}
		if (next instanceof SeamTrackingView to && !(previous instanceof SeamTrackingView from && from.base().center().equals(to.base().center()))) {
			player.connection.send(new ClientboundSetChunkCacheCenterPacket(to.base().center().x(), to.base().center().z()));
		}
		SeamTrackingView.difference(previous, next, pos -> this.markChunkPendingToSend(player, pos), pos -> dropChunk(player, pos));
		player.setChunkTrackingView(next);
	}

	// 接缝附近的玩家会被视为接近接缝另一侧的出生点区块，距离按接缝所显示的计算。
	@ModifyExpressionValue(method = "playerIsCloseEnoughForSpawning", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;position()Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 cubism$playerInChunkRegion(Vec3 position, @Local(argsOnly = true) ChunkPos pos) {
		SeamLayout layout = SeamLayout.of(this.level);
		return layout == null ? position : SeamInteraction.intoRegionOf(layout, position, pos.getMiddleBlockX(), pos.getMiddleBlockZ());
	}

	// 原版的加载票计数只认识同一存储区域中的玩家。FALSE 会转到精确的距离检查。
	@ModifyExpressionValue(
		method = {"anyPlayerCloseEnoughForSpawning", "getPlayersCloseForSpawning"},
		at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ChunkMap$DistanceManager;hasPlayersNearby(J)Lnet/minecraft/util/TriState;")
	)
	private TriState cubism$exactCheckAcrossSeams(TriState nearby) {
		return nearby == TriState.FALSE && SeamLayout.of(this.level) != null ? TriState.DEFAULT : nearby;
	}

	@Inject(method = "collectSpawningChunks", at = @At("TAIL"))
	private void cubism$spawnInSeamChunks(List<LevelChunk> output, CallbackInfo ci) {
		if (SeamLayout.of(this.level) == null) {
			return;
		}
		LongOpenHashSet added = new LongOpenHashSet();
		for (LevelChunk chunk : output) {
			added.add(chunk.getPos().pack());
		}
		for (ServerPlayer player : this.level.players()) {
			if (player.getChunkTrackingView() instanceof SeamTrackingView view) {
				for (long key : view.simulatedSeamChunks()) {
					ChunkHolder holder = added.add(key) ? this.visibleChunkMap.get(key) : null;
					LevelChunk chunk = holder == null ? null : holder.getTickingChunk();
					if (chunk != null && this.anyPlayerCloseEnoughForSpawningInternal(holder.getPos())) {
						output.add(chunk);
					}
				}
			}
		}
	}
}
