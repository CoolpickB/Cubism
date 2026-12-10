package dev.cubism.client.debug;

import dev.cubism.client.gui.CubeLoadingView;
import dev.cubism.debug.LoadTrace;
import dev.cubism.worldgen.CubePregen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.server.level.progress.ChunkLoadStatusView;
import net.minecraft.util.Util;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** {@link LoadTrace} 的客户端部分：帧时间、加载界面显示的内容，以及其后的区块渲染。 */
public final class LoadTraceClient {
	/** 加载界面关闭后追踪继续运行多长时间。 */
	private static final long AFTER_LOADING_MS = 120_000L;
	private static final long LOADING_SAMPLE_MS = 500L;
	private static final long SAMPLE_MS = 1000L;
	private static final long SLOW_FRAME_NANOS = 50_000_000L;

	public static final AtomicInteger CHUNK_PACKETS = new AtomicInteger();
	public static final AtomicInteger COMPILED = new AtomicInteger();
	private static final Map<String, AtomicInteger> COUNTS = new ConcurrentHashMap<>();

	/** 加载界面最后绘制的内容，由该界面设置。 */
	public static String view = "none";
	public static CubePregen.@Nullable Progress viewProgress;
	public static @Nullable ChunkLoadStatusView viewStatus;
	public static float bar;
	public static float serverProgress;
	private static boolean playerSectionLogged;

	private static long lastFrame;
	private static long lastSample;
	private static int frames;
	private static long frameNanos;
	private static long maxFrameNanos;
	private static int slowFrames;

	private LoadTraceClient() {
	}

	/** 在某个名称下计数一次事件。每秒的采样行会列出这些计数并重新开始计数。 */
	public static void count(String name) {
		if (LoadTrace.active()) {
			COUNTS.computeIfAbsent(name, key -> new AtomicInteger()).incrementAndGet();
		}
	}

	public static void begin(String why) {
		LoadTrace.begin(why);
		reset();
	}

	public static void beginIfIdle(String why) {
		if (!LoadTrace.active()) {
			begin(why);
		}
	}

	private static void reset() {
		view = "none";
		viewProgress = null;
		viewStatus = null;
		bar = 0.0F;
		serverProgress = 0.0F;
		playerSectionLogged = false;
		lastFrame = 0L;
		lastSample = Util.getMillis();
		frames = 0;
		frameNanos = 0L;
		maxFrameNanos = 0L;
		slowFrames = 0;
		CHUNK_PACKETS.set(0);
		COMPILED.set(0);
	}

	public static void loadingScreenClosed() {
		LoadTrace.event("client: loading screen closed");
		LoadTrace.endAfter(AFTER_LOADING_MS);
	}

	/** 一旦玩家所在的区段有了网格，原版跟踪器就允许界面关闭。每次追踪记录一次。 */
	public static void playerSectionReady() {
		if (!playerSectionLogged) {
			playerSectionLogged = true;
			LoadTrace.event("client: section of the player compiled");
		}
	}

	/** 在每帧开始时调用。 */
	public static void frame(Minecraft minecraft) {
		if (!LoadTrace.active()) {
			return;
		}
		LoadTrace.checkEnd();
		LoadTrace.clientFrameStart();
		long now = Util.getNanos();
		if (lastFrame != 0L) {
			long nanos = now - lastFrame;
			frames++;
			frameNanos += nanos;
			maxFrameNanos = Math.max(maxFrameNanos, nanos);
			DebugTrace.frame(nanos);
			if (nanos >= SLOW_FRAME_NANOS) {
				slowFrames++;
			}
		}
		lastFrame = now;
		Screen screen = minecraft.gui.screen();
		long millis = Util.getMillis();
		if (millis - lastSample < (screen instanceof LevelLoadingScreen ? LOADING_SAMPLE_MS : SAMPLE_MS) || frames == 0) {
			return;
		}
		float seconds = (millis - lastSample) / 1000.0F;
		lastSample = millis;
		StringBuilder line = new StringBuilder(String.format(Locale.ROOT, "client fps=%.0f frame avg=%.1f max=%.1f ms slow=%d screen=%s",
			frames / seconds, frameNanos / 1e6 / frames, maxFrameNanos / 1e6, slowFrames, screen == null ? "none" : screen.getClass().getSimpleName()));
		frames = 0;
		frameNanos = 0L;
		maxFrameNanos = 0L;
		slowFrames = 0;
		if (screen instanceof LevelLoadingScreen) {
			line.append(String.format(Locale.ROOT, " | view=%s bar=%.3f serverProgress=%.3f", view, bar, serverProgress));
			if (viewProgress != null) {
				line.append(String.format(Locale.ROOT, " pregen=%d/%d fold=%.2f shown=%s",
					viewProgress.pregenDone, viewProgress.pregenTotal, CubeLoadingView.lastFold, LoadTrace.histogram(CubeLoadingView.shownCounts(viewProgress))));
			} else if (viewStatus != null) {
				line.append(" shown=").append(LoadTrace.histogram(counts(viewStatus)));
			}
		}
		if (minecraft.level != null) {
			SectionRenderDispatcher dispatcher = minecraft.levelRenderer.sectionRenderDispatcher();
			line.append(" | chunks=").append(minecraft.level.getChunkSource().getLoadedChunksCount())
				.append(" chunkPackets=").append(CHUNK_PACKETS.getAndSet(0))
				.append(" compiled=").append(COMPILED.getAndSet(0))
				.append(" compileQueue=").append(dispatcher == null ? -1 : dispatcher.getCompileQueueSize())
				.append(" visibleSections=").append(minecraft.levelRenderer.visibleSections().size())
				.append(" allRendered=").append(minecraft.levelRenderer.hasRenderedAllSections());
			if (minecraft.player != null) {
				line.append(" player=").append(minecraft.player.blockPosition().toShortString());
			}
		}
		if (!COUNTS.isEmpty()) {
			Map<String, Integer> sorted = new TreeMap<>();
			COUNTS.forEach((name, value) -> sorted.put(name, value.getAndSet(0)));
			sorted.values().removeIf(value -> value == 0);
			line.append(" counts=").append(sorted);
		}
		line.append(' ').append(LoadTrace.memory());
		LoadTrace.event(line.toString());
	}

	private static int[] counts(ChunkLoadStatusView status) {
		int[] counts = new int[ChunkStatus.getStatusList().size() + 1];
		int diameter = status.radius() * 2 + 1;
		for (int x = 0; x < diameter; x++) {
			for (int z = 0; z < diameter; z++) {
				ChunkStatus value = status.get(x, z);
				counts[value == null ? 0 : value.getIndex() + 1]++;
			}
		}
		return counts;
	}
}
