package dev.cubism.worldgen;

import dev.cubism.cube.CubePlanetMath;
import dev.cubism.cube.SeamLayout;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 立方体表面的粗略图像，用于太空视图：每个面一个单元格网格，记录每个单元格中部的地面高于面的高度及其颜色。
 * 地形在每个面的存储坐标系中从生成器读取，所以与世界一致，且不会生成到区块中。
 *
 * <p>网格在面上有 {@link #CELLS} 个单元格，并在开放高度上每条棱之外再有 {@link #extraCells} 个：一个面的地形
 * 越过其棱一直延续到对角线，向外延伸的距离与其高度相同。
 *
 * <p>数据布局：对每个面的每个单元格（u 为外层，v 为内层），先是一个 short 表示高于面顶部的高度，然后是三个字节的
 * 颜色，再是一个字节，生物群系冷到会下雪时为 1。单元格的边界为 {@link #bounds}，在面的每条轴上相同。
 */
public final class PlanetMap {
	public static final int CELLS = 64;
	public static final int BYTES_PER_CELL = 6;
	private static final int MAX_EXTRA_CELLS = 16;
	/** 地图越过棱延伸的距离：超过棱附近最高的地面，且远低于开放高度。 */
	private static final int REACH = 128;
	/** 地图字节变化时递增，使世界中的副本重新生成。 */
	private static final int VERSION = 4;
	private static final int SNOW_ABOVE = 110;
	/**
	 * 顶层不是草的生物群系的地面。地面按生物群系而非高度决定，因为 Tectonic 等地形模组会把森林抬到远高于海面的地方，
	 * 并让多石的海岸保持低矮。
	 */
	private static final Map<String, Integer> GROUND = Map.of(
		"minecraft:stony_shore", 0x8A8A8A, "minecraft:stony_peaks", 0x8A8A8A, "minecraft:windswept_gravelly_hills", 0x8A8A8A,
		"minecraft:desert", 0xD8C690, "minecraft:beach", 0xD8C690,
		"minecraft:badlands", 0xB0623A, "minecraft:eroded_badlands", 0xB0623A, "minecraft:wooded_badlands", 0xA07850,
		"minecraft:mushroom_fields", 0x8C7A8C);
	/** 生物群系在此温度及以下会下雪，与光影包的雪地生物群系一致。 */
	private static final float COLD = 0.15F;
	/** 每个核心一个线程，优先级低于区块工作线程，使新世界先加载其出生点。 */
	private static final ExecutorService WORKER = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors(), task -> {
		Thread thread = new Thread(task, "Cubism planet map");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	});
	private static final Logger LOGGER = LoggerFactory.getLogger("cubism");
	/**
	 * 在采样地图的线程上为 true。此时越过棱的列读取实际立在那里的方块，而不是结构折叠到的相邻面的地面
	 * （见 NoiseBasedChunkGeneratorMixin）。
	 */
	public static final ThreadLocal<Boolean> SAMPLING = ThreadLocal.withInitial(() -> false);
	private static @Nullable CompletableFuture<byte[]> pending;

	private PlanetMap() {}

	/** 每条棱之外的单元格，宽度与面上的单元格大致相同。 */
	public static int extraCells(SeamLayout layout) {
		return Math.clamp(Math.ceilDiv(reach(layout) * CELLS, 2 * layout.radius), 1, MAX_EXTRA_CELLS);
	}

	private static int reach(SeamLayout layout) {
		return Math.min(REACH, layout.openHeight);
	}

	/** 沿面的某条轴、从面中心算起的单元格边界。 */
	public static double[] bounds(SeamLayout layout) {
		int extra = extraCells(layout);
		int radius = layout.radius;
		double[] bounds = new double[CELLS + 2 * extra + 1];
		for (int k = 0; k < extra; k++) {
			bounds[k] = -radius - (double) reach(layout) * (extra - k) / extra;
			bounds[CELLS + 2 * extra - k] = -bounds[k];
		}
		for (int i = 0; i <= CELLS; i++) {
			bounds[extra + i] = -radius + 2.0 * radius * i / CELLS;
		}
		return bounds;
	}

	/**
	 * 服务端主世界的地图。它在工作线程上生成一次并保存在世界中，因为它来自生成器且不会改变。
	 */
	public static synchronized CompletableFuture<byte[]> of(ServerLevel level) {
		if (pending == null) {
			SeamLayout layout = SeamLayout.of(level);
			Path file = level.getServer().getWorldPath(LevelResource.ROOT).resolve("data").resolve("cubism_planet.bin");
			byte[] kept = read(file, layout);
			if (kept != null) {
				pending = CompletableFuture.completedFuture(kept);
			} else {
				pending = build(level, layout).thenApply(map -> {
					write(file, layout, map);
					return map;
				});
			}
		}
		return pending;
	}

	/** 保存在世界中的地图；没有此版本和尺寸的地图时为 null。 */
	private static byte @Nullable [] read(Path file, SeamLayout layout) {
		if (!Files.isRegularFile(file)) {
			return null;
		}
		try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
			if (in.readInt() != VERSION || in.readInt() != layout.radius || in.readInt() != layout.edgeRounding() || in.readInt() != bounds(layout).length) {
				return null;
			}
			byte[] map = new byte[in.readInt()];
			in.readFully(map);
			return map;
		} catch (IOException e) {
			LOGGER.warn("Could not read the planet map {}", file, e);
			return null;
		}
	}

	private static void write(Path file, SeamLayout layout, byte[] map) {
		try {
			Files.createDirectories(file.getParent());
			try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file)))) {
				out.writeInt(VERSION);
				out.writeInt(layout.radius);
				out.writeInt(layout.edgeRounding());
				out.writeInt(bounds(layout).length);
				out.writeInt(map.length);
				out.write(map);
			}
		} catch (IOException e) {
			LOGGER.warn("Could not keep the planet map {}", file, e);
		}
	}

	public static synchronized void clear() {
		pending = null;
	}

	private static CompletableFuture<byte[]> build(ServerLevel level, SeamLayout layout) {
		long start = System.nanoTime();
		double[] bounds = bounds(layout);
		int cells = bounds.length - 1;
		byte[] map = new byte[SeamLayout.FACES.length * cells * cells * BYTES_PER_CELL];
		// 每行一个任务，使高耸地形的面不会拖住其余部分。
		List<CompletableFuture<Void>> rows = new ArrayList<>();
		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			for (int i = 0; i < cells; i++) {
				int f = face, row = i;
				rows.add(CompletableFuture.runAsync(() -> row(level, layout, bounds, f, row, map), WORKER));
			}
		}
		return CompletableFuture.allOf(rows.toArray(CompletableFuture[]::new)).thenApply(done -> {
			LOGGER.info("Planet map made in {} ms", (System.nanoTime() - start) / 1_000_000L);
			return map;
		});
	}

	private static void row(ServerLevel level, SeamLayout layout, double[] bounds, int face, int i, byte[] map) {
		ChunkGenerator generator = level.getChunkSource().getGenerator();
		RandomState random = level.getChunkSource().randomState();
		// 采样器的缓存不在线程之间共享。
		BiomeResolver biomes = generator.getBiomeSource().createResolver(random.createClimateSampler(SamplerContext.builder().enableCaches().build()));
		int sea = generator.getSeaLevel();
		int cells = bounds.length - 1;
		int at = (face * cells + i) * cells * BYTES_PER_CELL;
		int x = layout.offsetX(face) + (int) Math.floor((bounds[i] + bounds[i + 1]) / 2.0);
		SAMPLING.set(true);
		try {
			for (int j = 0; j < cells; j++) {
				int z = (int) Math.floor((bounds[j] + bounds[j + 1]) / 2.0);
				int floor = generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
				// 海洋随地形在每条棱上弯曲，越过其弯曲处就没有海洋了。
				int localSea = layout.seaLevelAt(x, z, sea);
				boolean water = floor <= localSea;
				int top = water ? localSea : floor;
				Holder<Biome> biome = biomes.getNoiseBiome(x >> 2, top >> 2, z >> 2);
				// 雪按沿圆角立方体高于海面的高度决定，这在海洋的弯曲处之外依然成立。
				int aboveSea = (int) CubePlanetMath.roundedCubeDistance(x - layout.offsetX(face), top - layout.centerY, z, layout.radius, layout.edgeRounding())
					- (sea - layout.surfaceY);
				int rgb = color(biome, x, z, aboveSea, water, localSea - floor);
				int height = top - layout.surfaceY;
				map[at++] = (byte) (height >> 8);
				map[at++] = (byte) height;
				map[at++] = (byte) (rgb >> 16);
				map[at++] = (byte) (rgb >> 8);
				map[at++] = (byte) rgb;
				map[at++] = (byte) (biome.value().getBaseTemperature() <= COLD ? 1 : 0);
			}
		} finally {
			SAMPLING.set(false);
		}
	}

	/** 节点的颜色，格式为 0xRRGGBB。 */
	private static int color(Holder<Biome> holder, int x, int z, int aboveSea, boolean water, int depth) {
		Biome biome = holder.value();
		float temperature = biome.getBaseTemperature();
		if (water) {
			float shade = Mth.clamp(1.0F - depth / 60.0F, 0.35F, 1.0F);
			return scale(temperature <= 0.0F && depth < 4 ? 0xA8C8E8 : biome.getWaterColor() & 0xFFFFFF, shade);
		}
		if (aboveSea > SNOW_ABOVE || temperature <= COLD) {
			return 0xF2F6F8;
		}
		Integer ground = GROUND.get(holder.getRegisteredName());
		if (ground != null) {
			return ground;
		}
		return biome.getGrassColor(x, z) & 0xFFFFFF;
	}

	private static int scale(int rgb, float factor) {
		int r = (int) (((rgb >> 16) & 0xFF) * factor);
		int g = (int) (((rgb >> 8) & 0xFF) * factor);
		int b = (int) ((rgb & 0xFF) * factor);
		return r << 16 | g << 8 | b;
	}
}
