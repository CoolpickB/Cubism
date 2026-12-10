package dev.cubism.seam;

import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import dev.cubism.mixin.tracking.ChunkMapAccessor;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.function.Consumer;

/**
 * 玩家周围的原版区块方阵，加上玩家跨接缝看到的相邻面的区块。
 * {@code nearSeamChunks} 是离玩家最近的接缝区块。它们无需等待方阵即可加载，因为接缝对面的地面就在玩家旁边。
 * 其余接缝区块随方阵向外加载。
 * {@code simulatedSeamChunks} 是位于模拟距离内的接缝区块，实体和方块在其中执行刻。
 * 方阵只计入玩家所在面区域的区块，以区块坐标给出，最大值不包含在内。较大的视距会使方阵延伸到存储中相邻的
 * 区域（可能是对面的面），而那里的区块并不在玩家的接缝对面。
 */
public record SeamTrackingView(
	ChunkTrackingView.Positioned base, int regionMinX, int regionMaxX, int regionMinZ, int regionMaxZ, LongSet seamChunks, LongSet nearSeamChunks, LongSet simulatedSeamChunks
) implements ChunkTrackingView {
	public static final int REFRESH_TICKS = 20;

	/**
	 * 半径 1 让区块达到方块刻级别。ChunkMap 只有在区块达到该级别时才将其发送给玩家。实体只在实体刻级别执行刻，
	 * 这需要半径 2。
	 */
	public void addTickets(ServerLevel level, ServerPlayer player) {
		for (long chunk : this.nearSeamChunks) {
			level.getChunkSource().addTicketWithRadius(CubismMod.SEAM_TICKET, ChunkPos.unpack(chunk), 1);
		}
		LongSet reached = this.seamChunks;
		int loaded = this.loadedRings(level);
		SeamLayout layout = SeamLayout.of(level);
		if (loaded < this.base.viewDistance() && layout != null) {
			reached = new LongOpenHashSet();
			layout.collectNeighborChunks(player.getBlockX(), player.getBlockY(), player.getBlockZ(), loaded + 1, reached);
		}
		for (long chunk : this.seamChunks) {
			if (reached.contains(chunk)) {
				level.getChunkSource().addTicketWithRadius(CubismMod.SEAM_TICKET, ChunkPos.unpack(chunk), 1);
			}
		}
		for (long chunk : this.simulatedSeamChunks) {
			if (reached.contains(chunk)) {
				level.getChunkSource().addTicketWithRadius(CubismMod.SEAM_SIMULATION_TICKET, ChunkPos.unpack(chunk), 2);
			}
		}
	}

	/**
	 * 原版每次给方阵分配少量区块的加载票，最近的优先。接缝加载票跳过该队列，所以尚未生成的接缝区块曾拖住方阵：
	 * 加入后玩家有 15 秒看不到周围的任何地面。接缝区块获得的加载票只延伸到方阵已加载的环之外一个区块，
	 * 使两者一起向外加载。允许落后十分之一环，这样一个加载不了的区块不会拖住接缝区块。
	 *
	 * @return 方阵各环已加载到的距离（以区块计），若中心未加载则为 -1
	 */
	private int loadedRings(ServerLevel level) {
		Long2ObjectLinkedOpenHashMap<ChunkHolder> visible = ((ChunkMapAccessor) level.getChunkSource().chunkMap).cubism$visibleChunkMap();
		int distance = this.base.viewDistance();
		ChunkPos center = this.base.center();
		int[] total = new int[distance + 1];
		int[] full = new int[distance + 1];
		this.base.forEach(pos -> {
			int ring = Math.max(Math.abs(pos.x() - center.x()), Math.abs(pos.z() - center.z()));
			if (ring <= distance && this.inBase(pos.x(), pos.z(), true)) {
				total[ring]++;
				ChunkHolder holder = visible.get(pos.pack());
				if (holder != null && holder.getLatestStatus() == ChunkStatus.FULL) {
					full[ring]++;
				}
			}
		});
		for (int ring = 0; ring <= distance; ring++) {
			if (full[ring] * 10 < total[ring] * 9) {
				return ring - 1;
			}
		}
		return distance;
	}

	public static void refreshTickets(ServerLevel level) {
		for (ServerPlayer player : level.players()) {
			if (player.getChunkTrackingView() instanceof SeamTrackingView view) {
				view.addTickets(level, player);
			}
		}
	}

	@Override
	public boolean contains(int chunkX, int chunkZ, boolean includeNeighbors) {
		return this.inBase(chunkX, chunkZ, includeNeighbors) || this.seamChunks.contains(ChunkPos.pack(chunkX, chunkZ));
	}

	private boolean inBase(int chunkX, int chunkZ, boolean includeNeighbors) {
		return chunkX >= this.regionMinX && chunkX < this.regionMaxX && chunkZ >= this.regionMinZ && chunkZ < this.regionMaxZ
			&& this.base.contains(chunkX, chunkZ, includeNeighbors);
	}

	@Override
	public void forEach(Consumer<ChunkPos> consumer) {
		this.base.forEach(pos -> {
			if (this.inBase(pos.x(), pos.z(), true)) {
				consumer.accept(pos);
			}
		});
		for (long chunk : this.seamChunks) {
			ChunkPos pos = ChunkPos.unpack(chunk);
			if (!this.inBase(pos.x(), pos.z(), true)) {
				consumer.accept(pos);
			}
		}
	}

	/** 对仅存在于两个视图之一中的区块调用 {@code onEnter} 和 {@code onLeave}。 */
	public static void difference(ChunkTrackingView from, ChunkTrackingView to, Consumer<ChunkPos> onEnter, Consumer<ChunkPos> onLeave) {
		from.forEach(pos -> {
			if (!to.contains(pos)) {
				onLeave.accept(pos);
			}
		});
		to.forEach(pos -> {
			if (!from.contains(pos)) {
				onEnter.accept(pos);
			}
		});
	}
}
