package dev.cubism.worldgen;

import dev.cubism.cube.SeamLayout;
import dev.cubism.mixin.tracking.ChunkMapAccessor;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;

/**
 * 在第一个玩家加入前生成新立方体世界的区块，离出生点最近的优先。它还记录立方体每个区块列的生成状态，
 * 由同一游戏的加载界面绘制。
 */
public final class CubePregen {
	/**
	 * 将区块保持在方块刻级别直到其就绪，并将其邻居保持在 full 状态。之后加载票被移除，区块卸载。原版只在区块开始
	 * 执行刻时才进行生成的后处理（流体和植物的形状更新）。在 full 级别下，这些工作会留在区块中，直到玩家首次靠近
	 * 时才运行，使首次访问变慢。
	 */
	public static final TicketType TICKET = new TicketType(0L, TicketType.FLAG_LOADING);
	private static final int TICKET_RADIUS = 1;
	/** 同一时间持有加载票的区块数。整个 Tiny 立方体在 96 时耗时 88 秒，192 时 93 秒，48 时 98 秒，512 时 139 秒。 */
	private static final int IN_FLIGHT = 96;

	private static volatile @Nullable Progress progress;

	private final ServerLevel level;
	private final long[] order;
	private int next;
	private final Deque<ChunkPos> inFlight = new ArrayDeque<>();
	/** 已就绪且不再持有此类加载票的区块，直到它们被卸载。 */
	private final Deque<ChunkPos> unloading = new ArrayDeque<>();
	private @Nullable CompletableFuture<Void> written;
	private int ready;
	private int done;

	/**
	 * 预生成运行期间为 true。此时打开的区域文件不会把每次写入同步到磁盘。在 Windows 上，原版会同步每次区块写入，
	 * 一次预生成约 10000 次写入曾耗时超过一分钟。预生成结束时写入会刷新到磁盘。文件在不同步的状态下保持打开，
	 * 直到服务端关闭它们，就像在 Linux 和 macOS 上那样，原版在那里不同步。
	 */
	public static volatile boolean unsyncedWrites;

	private CubePregen(ServerLevel level, long[] order) {
		this.level = level;
		this.order = order;
	}

	/**
	 * 会进行预生成并在加载界面上显示其区块的最大立方体。界面为立方体的每个区块列保存一个字节，更大的出生面在首次
	 * 加入前生成需要太长时间。
	 */
	public static final int MAX_DIAMETER_CHUNKS = 128;

	public static boolean supports(CubeSettings settings) {
		return settings.diameterChunks() <= MAX_DIAMETER_CHUNKS;
	}

	/** {@link CubeSettings.Pregen#SPAWN_FACE} 还会生成的、出生面每条棱之外的区块数。 */
	public static final int SPAWN_FACE_MARGIN = 4;

	/** 开始为加载界面记录新接缝 level 的区块状态。 */
	public static Progress track(ServerLevel level, SeamLayout layout, CubeSettings settings) {
		Progress tracked = new Progress(level, layout, settings);
		progress = tracked;
		return tracked;
	}

	public static void stopTracking() {
		progress = null;
	}

	public static @Nullable Progress progress() {
		return progress;
	}

	/** 设置所要求的预生成；不需要时为 null。 */
	public static @Nullable CubePregen start(ServerLevel level, SeamLayout layout, CubeSettings settings, ChunkPos spawn) {
		if (settings.pregen() == CubeSettings.Pregen.OFF || !supports(settings)) {
			return null;
		}
		return new CubePregen(level, columns(layout, settings.pregen(), layout.faceIndexAt(spawn.getMiddleBlockX())));
	}

	/** 使用这些设置的新世界最先生成的列。 */
	public static int count(CubeSettings settings) {
		if (settings.pregen() == CubeSettings.Pregen.OFF || !supports(settings)) {
			return 0;
		}
		SeamLayout layout = SeamLayout.of(settings);
		int face = settings.spawnFaceIndex();
		return columns(layout, settings.pregen(), face).length;
	}

	/**
	 * 具有此出生面的立方体在加载界面视图中的轴：向右的 x 为 {@code a}，屏幕向下的 y 为 {@code -b}，出生面朝向观察者。
	 */
	public static Vec3i[] viewAxes(Direction spawnFace) {
		Vec3i n = spawnFace.getUnitVec3i();
		Vec3i a = Arrays.stream(Direction.values()).map(Direction::getUnitVec3i)
			.filter(axis -> axis.getX() * n.getX() + axis.getY() * n.getY() + axis.getZ() * n.getZ() == 0).findFirst().orElseThrow();
		return new Vec3i[] {a, a.cross(n)};
	}

	/**
	 * 要生成的面区域的列，像原版加载地图那样从中间向外以方形螺旋排列。对于出生面，若某列的地表点最多比出生面平面
	 * 低一个边距，则该列被包含在内：即出生面本身，以及每个相邻面沿共享棱的一条带。这些列最先生成，按加载界面视图
	 * （各条带已展开）中的螺旋顺序。整个立方体的其余部分随后逐面生成。
	 */
	private static long[] columns(SeamLayout layout, CubeSettings.Pregen pregen, int spawnFace) {
		int side = layout.spacing / 16;
		int[] out = new int[3];
		Vec3i normal = SeamLayout.FACES[spawnFace].getUnitVec3i();
		Vec3i[] axes = viewAxes(SeamLayout.FACES[spawnFace]);
		int r = layout.radius;
		int minHeight = r - SPAWN_FACE_MARGIN * 16;
		LongArrayList columns = new LongArrayList();
		LongArrayList keys = new LongArrayList();
		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			int minX = Math.floorDiv(layout.offsetX(face) - layout.spacing / 2, 16);
			int minZ = Math.floorDiv(-layout.spacing / 2, 16);
			for (int i = 0; i < side; i++) {
				for (int j = 0; j < side; j++) {
					int chunkX = minX + i;
					int chunkZ = minZ + j;
					double[] point = surfacePoint(layout, face, chunkX * 16 + 8, chunkZ * 16 + 8, out);
					double height = dot(point, normal);
					if (pregen == CubeSettings.Pregen.SPAWN_FACE && height < minHeight) {
						continue;
					}
					long key;
					if (height >= minHeight) {
						// 视图将相邻面越过共享棱展开到出生面的平面中。越过其面棱的列在这里保持自己的位置，
						// 使它与周围的单元格一起生成。
						layout.toCube(face, chunkX * 16 + 8, layout.centerY + r, chunkZ * 16 + 8, out);
						double[] place = {out[0], out[1] - layout.centerY, out[2]};
						double placeHeight = dot(place, normal);
						double u = dot(place, axes[0]);
						double v = dot(place, axes[1]);
						u += Math.abs(u) >= r ? Math.signum(u) * (r - placeHeight) : 0.0;
						v += Math.abs(v) >= r ? Math.signum(v) * (r - placeHeight) : 0.0;
						key = spiral(0, Math.floorDiv((int) Math.round(u), 16), Math.floorDiv((int) Math.round(-v), 16));
					} else {
						int rank = face == spawnFace ? 0 : SeamLayout.FACES[face] == SeamLayout.FACES[spawnFace].getOpposite() ? 2 : 1;
						key = spiral(1 + rank * SeamLayout.FACES.length + face, i - side / 2, j - side / 2);
					}
					columns.add(ChunkPos.pack(chunkX, chunkZ));
					keys.add(key);
				}
			}
		}
		Integer[] sorted = new Integer[columns.size()];
		Arrays.setAll(sorted, i -> i);
		Arrays.sort(sorted, Comparator.comparingLong(keys::getLong));
		long[] order = new long[sorted.length];
		for (int i = 0; i < sorted.length; i++) {
			order[i] = columns.getLong(sorted[i]);
		}
		return order;
	}

	/**
	 * 存储列下方立方体表面上的点，以相对于立方体中心的立方体坐标表示。越过其面棱、位于楔形大气中的列取该面上最近的点，
	 * 使其随棱一起生成。
	 */
	private static double[] surfacePoint(SeamLayout layout, int face, int sx, int sz, int[] out) {
		int r = layout.radius;
		int x = Math.clamp(sx - layout.offsetX(face), -r, r);
		int z = Math.clamp(sz, -r, r);
		layout.toCube(face, layout.offsetX(face) + x, layout.centerY + r, z, out);
		return new double[] {out[0], out[1] - layout.centerY, out[2]};
	}

	private static double dot(double[] point, Vec3i axis) {
		return point[0] * axis.getX() + point[1] * axis.getY() + point[2] * axis.getZ();
	}

	/**
	 * 组中单元格 ({@code x}, {@code y}) 的排序键，组的中间位于单元格 -1 和 0 之间。单元格按方环从中间向外排列，
	 * 每环内从屏幕顶部开始顺时针排列。
	 */
	private static long spiral(int group, int x, int y) {
		int dx = 2 * x + 1;
		int dy = 2 * y + 1;
		long ring = Math.max(Math.abs(dx), Math.abs(dy));
		double angle = Math.atan2(dx, -dy);
		long turn = Math.round((angle < 0.0 ? angle + 2.0 * Math.PI : angle) / (2.0 * Math.PI) * ((1 << 20) - 1));
		return ((long) group << 40) | (ring << 20) | turn;
	}

	public int total() {
		return this.order.length;
	}

	/** 已生成并就绪、尚未卸载和保存的列。 */
	public int ready() {
		return this.ready;
	}

	public int done() {
		return this.done;
	}

	/** 队列的状态，用于加载跟踪。 */
	public String describe() {
		return "pregen ready=" + this.ready + " done=" + this.done + "/" + this.order.length + " ticketed=" + this.next + " inFlight=" + this.inFlight.size()
			+ " unloading=" + this.unloading.size() + (this.written == null ? "" : " waitingForDiskWrites");
	}

	/**
	 * 添加加载票直至 {@link #IN_FLIGHT}，并移除已就绪区块的加载票。区块被卸载（即被保存）时算作完成。
	 * 所有区块都已完成并写入磁盘时为 true。
	 */
	public boolean tick() {
		ServerChunkCache chunks = this.level.getChunkSource();
		ChunkMapAccessor chunkMap = (ChunkMapAccessor) chunks.chunkMap;
		this.inFlight.removeIf(pos -> {
			ChunkHolder holder = chunks.chunkMap.getUpdatingChunkIfPresent(pos.pack());
			if (holder != null && holder.getTickingChunk() != null) {
				chunks.removeTicketWithRadius(TICKET, pos, TICKET_RADIUS);
				Progress tracked = progress;
				if (tracked != null) {
					tracked.markFull(pos);
				}
				this.unloading.add(pos);
				this.ready++;
				return true;
			}
			return false;
		});
		this.unloading.removeIf(pos -> {
			if (chunks.chunkMap.getUpdatingChunkIfPresent(pos.pack()) == null && !chunkMap.cubism$pendingUnloads().containsKey(pos.pack())) {
				this.done++;
				return true;
			}
			return false;
		});
		while (this.inFlight.size() < IN_FLIGHT && this.next < this.order.length) {
			ChunkPos pos = ChunkPos.unpack(this.order[this.next++]);
			chunks.addTicketWithRadius(TICKET, pos, TICKET_RADIUS);
			this.inFlight.add(pos);
		}
		chunks.tick(() -> true, false);
		if (!this.inFlight.isEmpty() || !this.unloading.isEmpty() || this.next < this.order.length
			|| !chunkMap.cubism$pendingUnloads().isEmpty() || !chunkMap.cubism$unloadQueue().isEmpty() || !chunkMap.cubism$toDrop().isEmpty()) {
			return false;
		}
		// 此后仍在等待保存的区块曾拖住服务端，第一个玩家的区块加载也排在它们后面等待。
		if (this.written == null) {
			this.written = chunks.chunkMap.synchronize(true);
		}
		return this.written.isDone();
	}

	/** 立方体每个区块列见到的最高生成状态，按面排列。 */
	public static final class Progress {
		private final ServerLevel level;
		public final SeamLayout layout;
		public final CubeSettings settings;
		public final int side;
		/** {@link ChunkStatus#getIndex} 加一，尚未开始的列为 0。 */
		private final byte[][] status;
		/** 预生成中已生成的列，用于进度条。世界没有预生成时总数为 0。 */
		public volatile int pregenDone;
		public volatile int pregenTotal;
		/** 预生成的区块也已保存时设置。此时加载界面上的立方体会折叠起来。 */
		public volatile boolean pregenFinished;
		private long lastPoll;
		private static final long POLL_INTERVAL_MS = 100L;

		private Progress(ServerLevel level, SeamLayout layout, CubeSettings settings) {
			this.level = level;
			this.layout = layout;
			this.settings = settings;
			this.side = layout.spacing / 16;
			this.status = new byte[SeamLayout.FACES.length][this.side * this.side];
		}

		/**
		 * 读取每个具有区块持有者的列的状态。加载界面在渲染线程上调用它。它读取服务端向其他线程公开的区块持有者，
		 * 与原版加载地图一样，所以在服务端线程等待区块时（例如在出生点搜索中）它也能运行。
		 */
		public void poll() {
			long now = Util.getMillis();
			if (now - this.lastPoll < POLL_INTERVAL_MS) {
				return;
			}
			this.lastPoll = now;
			ServerChunkCache chunks = this.level.getChunkSource();
			int minZ = Math.floorDiv(-this.layout.spacing / 2, 16);
			for (int face = 0; face < this.status.length; face++) {
				int minX = Math.floorDiv(this.layout.offsetX(face) - this.layout.spacing / 2, 16);
				byte[] faceStatus = this.status[face];
				for (int i = 0; i < this.side; i++) {
					for (int j = 0; j < this.side; j++) {
						ChunkStatus latest = chunks.chunkMap.getLatestStatus(ChunkPos.pack(minX + i, minZ + j));
						if (latest != null) {
							int index = i * this.side + j;
							faceStatus[index] = (byte) Math.max(faceStatus[index], latest.getIndex() + 1);
						}
					}
				}
			}
		}

		/**
		 * 记录预生成已完成的一列。区块可能在两次轮询之间达到 full 状态并卸载，此时加载界面曾永久地以较低状态显示该列。
		 */
		void markFull(ChunkPos pos) {
			int face = this.layout.faceIndexAt(pos.getMiddleBlockX());
			int i = pos.x() - Math.floorDiv(this.layout.offsetX(face) - this.layout.spacing / 2, 16);
			int j = pos.z() - Math.floorDiv(-this.layout.spacing / 2, 16);
			if (i >= 0 && j >= 0 && i < this.side && j < this.side) {
				this.status[face][i * this.side + j] = (byte) (ChunkStatus.FULL.getIndex() + 1);
			}
		}

		/** 距面区域低角偏移 ({@code i}, {@code j}) 个区块处的列的状态，或 null。 */
		public @Nullable ChunkStatus get(int face, int i, int j) {
			if (i < 0 || j < 0 || i >= this.side || j >= this.side) {
				return null;
			}
			int value = this.status[face][i * this.side + j];
			return value == 0 ? null : ChunkStatus.getStatusList().get(value - 1);
		}
	}
}
