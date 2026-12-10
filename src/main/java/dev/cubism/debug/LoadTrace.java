package dev.cubism.debug;

import dev.cubism.mixin.tracking.ChunkMapAccessor;
import dev.cubism.seam.SeamTrackingView;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.PrintWriter;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 一次世界加载的时间线，从点击“创建世界”开始，直到加载界面关闭后的一段时间。它写入单独的文件
 * {@code logs/cubism-load-<time>.log}，每行带有自开始以来的时间。客户端和服务端都会写入：
 * 事件发生时写入事件，每秒写入一次采样。
 */
public final class LoadTrace {
	private static final Logger LOGGER = LoggerFactory.getLogger("cubism");
	private static final long SERVER_SAMPLE_MS = 1000L;
	/** 持续这么长或更长的服务端刻会作为单独的事件记录。 */
	private static final long SLOW_TICK_MS = 100L;

	public static final AtomicInteger LOADS = new AtomicInteger();
	public static final AtomicInteger TERRAIN = new AtomicInteger();
	public static final AtomicInteger FEATURES = new AtomicInteger();
	public static final AtomicInteger LIGHT = new AtomicInteger();
	public static final AtomicInteger FULL = new AtomicInteger();
	public static final AtomicInteger SAVES = new AtomicInteger();

	private static volatile @Nullable PrintWriter out;
	private static long startNanos;
	/** 跟踪关闭的时间（按 {@link Util#getMillis}），跟踪仍在运行时为 0。 */
	private static volatile long endAt;

	/** 运行这么长的服务端刻会在跟踪中记录服务端线程的堆栈，之后每隔一个间隔再记录一次。 */
	private static final long STACK_AFTER_MS = 1000L;
	private static final long STACK_INTERVAL_MS = 2000L;
	private static final int STACK_DEPTH = 40;
	/** 运行这么长的客户端帧会在跟踪中记录渲染线程的堆栈，最多 {@link #MAX_FRAME_STACKS} 次。 */
	private static final long FRAME_STACK_MS = 80L;
	private static final int MAX_FRAME_STACKS = 300;

	private static long lastServerSample;
	/** 正在运行的服务端刻的开始时间，或服务端线程处于两刻之间时上一刻的结束时间（按 {@link Util#getNanos}）。 */
	private static volatile long tickStart;
	/**
	 * 服务端线程处于两刻之间时为 true。在两刻之间它会运行排队的任务（例如区块任务），直到下一刻到期。
	 * 在那里的长时间停顿不计入任何刻的时间。
	 */
	private static volatile boolean betweenTicks;
	private static volatile @Nullable Thread serverThread;
	private static @Nullable Thread watchdog;
	private static volatile @Nullable Thread renderThread;
	/** 正在运行的客户端帧的开始时间（按 {@link Util#getNanos}），第一帧之前为 0。 */
	private static volatile long frameStart;
	private static int frameStacks;
	private static int ticks;
	private static long tickNanos;
	private static long maxTickNanos;

	/**
	 * 默认关闭，除非客户端选项 {@code traceLoads} 或 JVM 参数 {@code -Dcubism.loadTrace=true} 将其开启，
	 * 因为每次加载都会写入一个文件并启动一个看门狗线程。
	 */
	public static boolean enabled = Boolean.getBoolean("cubism.loadTrace");

	private LoadTrace() {
	}

	public static boolean active() {
		return out != null;
	}

	/** 开始一个新的跟踪文件。仍在运行的跟踪会先结束。 */
	public static synchronized void begin(String why) {
		if (!enabled) {
			return;
		}
		end("a new trace started");
		String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
		Path file = FabricLoader.getInstance().getGameDir().resolve("logs").resolve("cubism-load-" + time + ".log");
		try {
			Files.createDirectories(file.getParent());
			out = new PrintWriter(Files.newBufferedWriter(file, StandardCharsets.UTF_8), true);
		} catch (IOException e) {
			LOGGER.warn("Could not open the load trace {}", file, e);
			return;
		}
		startNanos = Util.getNanos();
		endAt = 0L;
		lastServerSample = 0L;
		ticks = 0;
		tickNanos = 0L;
		maxTickNanos = 0L;
		for (AtomicInteger counter : List.of(LOADS, TERRAIN, FEATURES, LIGHT, FULL, SAVES)) {
			counter.set(0);
		}
		LOGGER.info("Writing the load trace to {}", file);
		event("trace start: " + why);
	}

	/** 如果没有正在运行的跟踪，则开始一个。 */
	public static synchronized void beginIfIdle(String why) {
		if (out == null) {
			begin(why);
		}
	}

	public static synchronized void end(String why) {
		if (out != null) {
			event("trace end: " + why);
			out.close();
			out = null;
		}
	}

	/** 让跟踪再运行这么长时间，然后结束它。 */
	public static void endAfter(long ms) {
		endAt = Util.getMillis() + ms;
	}

	/** 当来自 {@link #endAfter} 的时间用完时结束跟踪。 */
	public static void checkEnd() {
		if (endAt != 0L && Util.getMillis() >= endAt) {
			end("time is over");
		}
	}

	public static synchronized void event(String message) {
		if (out != null) {
			long micros = (Util.getNanos() - startNanos) / 1000L;
			out.printf(Locale.ROOT, "%4d.%03d [%s] %s%n", micros / 1_000_000L, micros / 1000L % 1000L, Thread.currentThread().getName(), message);
		}
	}

	/** 服务端刻开始时调用。看门狗线程会记录长刻把时间花在了哪里。 */
	public static synchronized void serverTickStart() {
		if (out == null) {
			return;
		}
		serverThread = Thread.currentThread();
		betweenTicks = false;
		tickStart = Util.getNanos();
		if (watchdog == null) {
			watchdog = new Thread(LoadTrace::watch, "Cubism load trace watchdog");
			watchdog.setDaemon(true);
			watchdog.start();
		}
	}

	/** 在每个客户端帧开始时调用。看门狗会记录长帧把时间花在了哪里。 */
	public static void clientFrameStart() {
		renderThread = Thread.currentThread();
		frameStart = Util.getNanos();
	}

	private static void watch() {
		long watched = 0L;
		long nextDumpMs = STACK_AFTER_MS;
		while (out != null) {
			try {
				Thread.sleep(100L);
			} catch (InterruptedException e) {
				break;
			}
			sampleRenderThread();
			long start = tickStart;
			boolean between = betweenTicks;
			Thread thread = serverThread;
			if (start == 0L || thread == null) {
				continue;
			}
			if (start != watched) {
				watched = start;
				nextDumpMs = STACK_AFTER_MS;
			}
			long ms = (Util.getNanos() - start) / 1_000_000L;
			if (ms >= nextDumpMs) {
				nextDumpMs += STACK_INTERVAL_MS;
				StringBuilder stack = new StringBuilder((between ? "server thread between ticks for " : "server tick runs for ") + ms + " ms, at:");
				StackTraceElement[] frames = thread.getStackTrace();
				for (int i = 0; i < Math.min(frames.length, STACK_DEPTH); i++) {
					stack.append("\n        at ").append(frames[i]);
				}
				event(stack.toString());
			}
		}
		synchronized (LoadTrace.class) {
			watchdog = null;
		}
	}

	private static void sampleRenderThread() {
		long start = frameStart;
		Thread thread = renderThread;
		if (start == 0L || thread == null || frameStacks >= MAX_FRAME_STACKS) {
			return;
		}
		long ms = (Util.getNanos() - start) / 1_000_000L;
		if (ms < FRAME_STACK_MS) {
			return;
		}
		frameStacks++;
		StringBuilder stack = new StringBuilder("client frame runs for " + ms + " ms, at:");
		StackTraceElement[] frames = thread.getStackTrace();
		for (int i = 0; i < Math.min(frames.length, STACK_DEPTH); i++) {
			stack.append("\n        at ").append(frames[i]);
		}
		event(stack.toString());
	}

	/** 记录一个服务端刻。第一个玩家加入之前的刻只来自预生成循环。 */
	public static void serverTick(ServerLevel level, long nanos) {
		betweenTicks = true;
		tickStart = Util.getNanos();
		if (out == null) {
			return;
		}
		ticks++;
		tickNanos += nanos;
		maxTickNanos = Math.max(maxTickNanos, nanos);
		if (nanos >= SLOW_TICK_MS * 1_000_000L) {
			event(String.format(Locale.ROOT, "slow server tick %.1f ms", nanos / 1e6));
		}
		serverSample(level, "running", null);
	}

	/** 当上一次采样已过去一秒时写入一次服务端采样。 */
	public static void serverSample(ServerLevel level, String phase, @Nullable String extra) {
		if (out == null) {
			return;
		}
		checkEnd();
		long now = Util.getMillis();
		if (now - lastServerSample < SERVER_SAMPLE_MS) {
			return;
		}
		lastServerSample = now;
		ChunkMapAccessor chunkMap = (ChunkMapAccessor) level.getChunkSource().chunkMap;
		List<ChunkStatus> statuses = ChunkStatus.getStatusList();
		int[] counts = new int[statuses.size() + 1];
		int holders = 0;
		for (ChunkHolder holder : chunkMap.cubism$visibleChunkMap().values()) {
			ChunkStatus latest = holder.getLatestStatus();
			counts[latest == null ? 0 : latest.getIndex() + 1]++;
			holders++;
		}
		StringBuilder line = new StringBuilder("server ").append(phase);
		if (extra != null) {
			line.append(" | ").append(extra);
		}
		line.append(" | holders=").append(holders).append(' ').append(histogram(counts));
		line.append(" pendingUnloads=").append(chunkMap.cubism$pendingUnloads().size()).append(" toDrop=").append(chunkMap.cubism$toDrop().size());
		line.append(" | per s: loadsScheduled=").append(LOADS.getAndSet(0)).append(" terrain=").append(TERRAIN.getAndSet(0))
			.append(" features=").append(FEATURES.getAndSet(0)).append(" light=").append(LIGHT.getAndSet(0))
			.append(" full=").append(FULL.getAndSet(0)).append(" saved=").append(SAVES.getAndSet(0));
		if (ticks > 0) {
			line.append(String.format(Locale.ROOT, " | ticks=%d mspt avg=%.1f max=%.1f", ticks, tickNanos / 1e6 / ticks, maxTickNanos / 1e6));
		}
		for (ServerPlayer player : level.players()) {
			if (player.getChunkTrackingView() instanceof SeamTrackingView view) {
				int[] base = new int[2];
				int[] seam = new int[2];
				Long2ObjectLinkedOpenHashMap<ChunkHolder> visible = chunkMap.cubism$visibleChunkMap();
				view.forEach(pos -> {
					int[] tally = view.seamChunks().contains(pos.pack()) ? seam : base;
					tally[0]++;
					ChunkHolder holder = visible.get(pos.pack());
					if (holder != null && holder.getLatestStatus() == ChunkStatus.FULL) {
						tally[1]++;
					}
				});
				line.append(" | tracked full/total base=").append(base[1]).append('/').append(base[0]).append(" seam=").append(seam[1]).append('/').append(seam[0])
					.append(" viewDistance=").append(view.base().viewDistance());
			}
		}
		line.append(" players=").append(level.getServer().getPlayerCount()).append(' ').append(memory());
		ticks = 0;
		tickNanos = 0L;
		maxTickNanos = 0L;
		event(line.toString());
	}

	/** 按状态计数，索引为 {@link ChunkStatus#getIndex} 加一，0 表示无状态。没有计数的状态会被省略。 */
	public static String histogram(int[] counts) {
		List<ChunkStatus> statuses = ChunkStatus.getStatusList();
		StringBuilder line = new StringBuilder("[");
		for (int i = 0; i < counts.length; i++) {
			if (counts[i] > 0) {
				if (line.length() > 1) {
					line.append(' ');
				}
				line.append(i == 0 ? "none" : statuses.get(i - 1).getName().replace("minecraft:", "")).append('=').append(counts[i]);
			}
		}
		return line.append(']').toString();
	}

	/** 已使用的堆内存，以及自 JVM 启动以来垃圾回收的总次数和总时间。 */
	public static String memory() {
		Runtime runtime = Runtime.getRuntime();
		long collections = 0L;
		long collectionMs = 0L;
		for (GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans()) {
			collections += Math.max(collector.getCollectionCount(), 0L);
			collectionMs += Math.max(collector.getCollectionTime(), 0L);
		}
		return "mem=" + (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024) + "/" + runtime.maxMemory() / (1024 * 1024) + "MB"
			+ " gc=" + collections + "/" + collectionMs + "ms";
	}
}
