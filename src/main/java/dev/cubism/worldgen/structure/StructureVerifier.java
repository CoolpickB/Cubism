package dev.cubism.worldgen.structure;

import com.mojang.logging.LogUtils;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.storage.LevelStorageSource;
import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.CubeSettings;
import dev.cubism.worldgen.SeamRandomState;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * 通过在某个区块上运行立方体世界的生成器，判断一个结构集是否真的会在该区块中生成结构。"自定义"地图只根据放置方式和生物群系
 * 找到位置。地形、棱和面的楔形决定其余部分，而只有生成器知道这些。
 *
 * <p>验证器拥有自己的带接缝的噪声状态，与服务器创建的相同，因此其答案与具有相同设置和种子的世界一致。它运行的代码从
 * {@link SeamLayout#active()} 读取布局，验证器为自己的线程设置该值，因此不同尺寸的搜索可以同时运行。
 */
public final class StructureVerifier {
	private static final Logger LOGGER = LogUtils.getLogger();

	private final SeamLayout layout;
	private final NoiseBasedChunkGenerator generator;
	private final ChunkGeneratorStructureState state;
	private final RegistryAccess registries;
	private final StructureTemplateManager templates;
	private final LevelHeightAccessor heights;
	private volatile boolean failed;

	public StructureVerifier(
		RegistryAccess registries, Holder<NoiseGeneratorSettings> settings, HolderGetter<NormalNoise> noises, MultiNoiseBiomeSource biomes,
		HolderLookup<StructureSet> sets, CubeSettings cube, long seed, StructureTemplateManager templates, LevelHeightAccessor heights
	) {
		this.layout = SeamLayout.of(cube);
		this.registries = registries;
		this.templates = templates;
		this.heights = heights;
		// 生成器是新建的，因为它会保留它看到的第一个布局的海平面。
		this.generator = new NoiseBasedChunkGenerator(biomes, settings);
		RandomState random = RandomState.create(noises, seed, settings.value());
		SeamRandomState.setUp(random, cube, this.layout, settings.value(), biomes);
		this.state = ChunkGeneratorStructureState.createForNormal(random, seed, ChunkPos.ZERO, biomes, sets);
		StructureMargins.register(this.state, this.layout);
	}

	/**
	 * 来自新世界数据包的模板，供读取它们的结构使用。找不到的模板会加载为空，这时模组的拼图结构可能无限生长（#55）。
	 */
	public static StructureTemplateManager templates(RegistryAccess registries, WorldDataConfiguration packs) throws IOException {
		Path directory = Files.createTempDirectory("cubism-verify");
		try (LevelStorageSource.LevelStorageAccess access = LevelStorageSource.createDefault(directory).createAccess("verify")) {
			// 世界的仓库，与服务器创建的相同。Fabric 只向这种仓库添加模组的数据包。
			PackRepository repository = ServerPacksSource.createPackRepository(access);
			ResourceManager data = new WorldLoader.PackConfig(repository, packs, false, false).createResourceManager().getSecond();
			return new StructureTemplateManager(
				data,
				access, DataFixers.getDataFixer(), registries.lookupOrThrow(Registries.BLOCK)
			);
		} finally {
			try (Stream<Path> files = Files.walk(directory)) {
				files.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
			}
		}
	}

	/** 该结构集是否在区块中生成有效结构。当生成器失败时，答案为是，使地图保持原样。 */
	public boolean generates(Holder<StructureSet> set, int chunkX, int chunkZ) {
		if (this.failed) {
			return true;
		}
		try {
			return SeamLayout.withActive(this.layout, () -> {
				Climate.Sampler climate = this.state.randomState().createClimateSampler(SamplerContext.builder().enableCaches().build());
				return FoldedStarts.startOf(set, this.generator, this.registries, this.state, this.templates, Level.OVERWORLD, this.heights, climate, chunkX, chunkZ) != null;
			});
		} catch (RuntimeException e) {
			LOGGER.error("Cannot check structures with the generator, so the map shows where they can start", e);
			this.failed = true;
			return true;
		}
	}
}
