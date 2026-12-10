package dev.cubism.compat.voxyworldgenv3;

import dev.cubism.cube.SeamLayout;
import dev.cubism.cube.SeamPaths;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongPredicate;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Voxygen 的票据引擎访问立方体世界区块的顺序：按沿立方体表面的距离由近及远。它自己的遍历在存储中一圈圈向外扩展，
 * 而六个面在存储中排成一行，因此它会按存储顺序加载各面，先加载底面，再加载玩家旁边的一些侧面。
 */
public final class CubeWalk {
	/** 玩家每移动 2 个区块，Voxygen 就会重新开始遍历。如此频繁地重新排序立方体代价过高。 */
	private static final int REBUILD_CHUNKS = 8;

	private @Nullable SeamLayout layout;
	private long @Nullable [] order;
	private int buildX;
	private int buildZ;
	private @Nullable CompletableFuture<long @Nullable []> pending;
	private int pendingX;
	private int pendingZ;
	private int centerX;
	private int centerZ;
	private int next;

	/**
	 * 跟随 Voxygen 遍历的中心：当 Voxygen 移动其中心时重新开始顺序，当中心移动很远或移动到另一个面时在后台重新
	 * 排序立方体。对整个立方体排序耗时太长，无法在一个服务端刻内完成。在该立方体尚无顺序时返回 false：此时
	 * Voxygen 按其自己的顺序遍历。
	 */
	public boolean follow(SeamLayout layout, int centerX, int centerZ, int radius) {
		if (this.pending != null && this.pending.isDone()) {
			long[] order = this.pending.join();
			this.pending = null;
			this.layout = order == null ? null : layout;
			this.order = order;
			this.buildX = this.pendingX;
			this.buildZ = this.pendingZ;
			this.next = 0;
		}
		if (this.layout != layout) {
			this.order = null;
		}
		if (this.centerX != centerX || this.centerZ != centerZ) {
			this.centerX = centerX;
			this.centerZ = centerZ;
			this.next = 0;
		}
		boolean stale = this.order == null || layout.faceIndexAt(this.buildX * 16) != layout.faceIndexAt(centerX * 16)
			|| Math.max(Math.abs(this.buildX - centerX), Math.abs(this.buildZ - centerZ)) >= REBUILD_CHUNKS;
		if (stale && this.pending == null) {
			this.pendingX = centerX;
			this.pendingZ = centerZ;
			this.pending = CompletableFuture.supplyAsync(() -> build(layout, centerX, centerZ, radius));
		}
		return this.ready();
	}

	/** 下一个要访问的区块，结束时为 {@link Long#MIN_VALUE}，与 Voxygen 自己的遍历返回值相同。 */
	public long next() {
		return this.next < this.order.length ? this.order[this.next++] : Long.MIN_VALUE;
	}

	public boolean done() {
		return this.order != null && this.next >= this.order.length;
	}

	public boolean ready() {
		return this.order != null;
	}

	/** 顺序中尚未完成的区块。 */
	public int missing(LongPredicate done) {
		int missing = 0;
		for (long chunk : this.order) {
			if (!done.test(chunk)) {
				missing++;
			}
		}
		return missing;
	}

	/** 沿表面距中心 {@code radius} 个区块以内的每个面的区块，由近及远。 */
	private static long @Nullable [] build(SeamLayout layout, int centerX, int centerZ, int radius) {
		if (!layout.inRegion(centerX * 16 + 8, centerZ * 16 + 8)) {
			return null;
		}
		Vec3 from = new Vec3(centerX * 16 + 8, layout.surfaceY, centerZ * 16 + 8);
		int half = layout.spacing / 2;
		int side = layout.spacing / 16;
		double reach = radius * 16.0;
		LongArrayList chunks = new LongArrayList();
		LongArrayList keys = new LongArrayList();
		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			// 从本面看到的中心，用于在立方体过大无法完整遍历时限定可能在范围内的区块。
			Vec3 seen = SeamPaths.aim(layout, new Vec3(layout.offsetX(face), layout.surfaceY, 0.0), from);
			int minX = Math.floorDiv(layout.offsetX(face) - half, 16);
			int minZ = Math.floorDiv(-half, 16);
			int x0 = Math.max(minX, (int) Math.floor((seen.x - reach) / 16.0));
			int x1 = Math.min(minX + side - 1, (int) Math.floor((seen.x + reach) / 16.0));
			int z0 = Math.max(minZ, (int) Math.floor((seen.z - reach) / 16.0));
			int z1 = Math.min(minZ + side - 1, (int) Math.floor((seen.z + reach) / 16.0));
			for (int x = x0; x <= x1; x++) {
				for (int z = z0; z <= z1; z++) {
					double distance = SeamPaths.distance(layout, from, new Vec3(x * 16 + 8, layout.surfaceY, z * 16 + 8));
					if (distance >= 0.0 && distance <= reach) {
						keys.add((long) distance << 32 | chunks.size());
						chunks.add(ChunkPos.pack(x, z));
					}
				}
			}
		}
		long[] sorted = keys.toLongArray();
		Arrays.sort(sorted);
		long[] order = new long[sorted.length];
		for (int i = 0; i < sorted.length; i++) {
			order[i] = chunks.getLong((int) sorted[i]);
		}
		return order;
	}
}
