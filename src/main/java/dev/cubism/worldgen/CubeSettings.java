package dev.cubism.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.cubism.cube.CubePlanetMath;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 一个立方体世界的设置，在自定义界面中设定。主世界生成器保存它们，所以它们随世界保存在 {@code level.dat} 中。
 * 每个字段都会写入，所以对预设的更改不会改变旧世界。
 *
 * @param pregen 第一个玩家加入前要生成的内容
 * @param temperature 气候温度的偏移，以其范围的百分之一为单位：100 表示热出一整个范围
 * @param humidity 气候湿度的偏移，以其范围的百分之一为单位
 * @param land 陆地占据海洋的程度，从 -100（全是海洋）到 100（全是陆地），见 {@link CubeDensityFunctions#land}
 * @param extraItemSources 交易、赠礼和掉落是否给出有限立方体可能缺少的物品，见 {@code DESIGN.md}
 * @param deepslateDepth 从地表到深板岩顶部的方块数，见 {@link #layerDepths}
 * @param coreDepth 从地表到基岩核心顶部的方块数，见 {@link #layerDepths}
 * @param climate 温度在立方体上如何变化，见 {@link CubeClimate}
 * @param faceBiomes 每个面可以选用的生物群系。没有生物群系的面按原版方式选择
 * @param flat 平坦立方体的方块；使用噪声地形时为空
 */
public record CubeSettings(
	int diameterChunks, int edgeRounding, Direction spawnFace, Pregen pregen, int temperature, int humidity, int land, boolean extraItemSources,
	int deepslateDepth, int coreDepth, ClimateMode climate, Map<Direction, List<ResourceKey<Biome>>> faceBiomes,
	Optional<FlatLayers> flat
) {
	public static final int MIN_CLIMATE_SHIFT = -100;
	public static final int MAX_CLIMATE_SHIFT = 100;

	/** 这些设置出现之前所创建世界的立方体。新世界从世界预设中获取其值。 */
	public static final CubeSettings DEFAULT = new CubeSettings(
		CubePlanetMath.TINY_DIAMETER_CHUNKS, CubePlanetMath.DEFAULT_EDGE_ROUNDING, Direction.UP, Pregen.OFF, 0, 0, 0, false,
		CubePlanetMath.DEFAULT_DEEPSLATE_DEPTH, CubePlanetMath.DEFAULT_CORE_DEPTH, ClimateMode.EVEN, Map.of(), Optional.empty()
	);

	/** 以其范围的百分之一为单位的气候偏移。各预设共享它。 */
	public static final Codec<Integer> CLIMATE_SHIFT_CODEC = Codec.intRange(MIN_CLIMATE_SHIFT, MAX_CLIMATE_SHIFT);
	public static final Codec<Map<Direction, List<ResourceKey<Biome>>>> FACE_BIOMES_CODEC =
		Codec.unboundedMap(Direction.CODEC, ResourceKey.codec(Registries.BIOME).listOf());

	public static final Codec<CubeSettings> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.intRange(CubePlanetMath.MIN_DIAMETER_CHUNKS, CubePlanetMath.MAX_DIAMETER_CHUNKS)
			.fieldOf("diameter_chunks").forGetter(CubeSettings::diameterChunks),
		Codec.intRange(CubePlanetMath.MIN_EDGE_ROUNDING, CubePlanetMath.MAX_EDGE_ROUNDING)
			.fieldOf("edge_rounding").forGetter(CubeSettings::edgeRounding),
		Direction.CODEC.fieldOf("spawn_face").forGetter(CubeSettings::spawnFace),
		// 预生成只在创建世界时运行，所以没有该字段的世界不会损失什么。
		Pregen.CODEC.optionalFieldOf("pregen", Pregen.OFF).forGetter(CubeSettings::pregen),
		// 没有这些字段的世界使用原版噪声的气候。
		CLIMATE_SHIFT_CODEC.optionalFieldOf("temperature", 0).forGetter(CubeSettings::temperature),
		CLIMATE_SHIFT_CODEC.optionalFieldOf("humidity", 0).forGetter(CubeSettings::humidity),
		CLIMATE_SHIFT_CODEC.optionalFieldOf("land", 0).forGetter(CubeSettings::land),
		// 没有该字段的世界保留原版的交易、赠礼和掉落。
		Codec.BOOL.optionalFieldOf("extra_item_sources", false).forGetter(CubeSettings::extraItemSources),
		Codec.intRange(1, CubePlanetMath.MAX_CRUST_DEPTH)
			.optionalFieldOf("deepslate_depth", CubePlanetMath.DEFAULT_DEEPSLATE_DEPTH).forGetter(CubeSettings::deepslateDepth),
		Codec.intRange(1, CubePlanetMath.MAX_CRUST_DEPTH)
			.optionalFieldOf("core_depth", CubePlanetMath.DEFAULT_CORE_DEPTH).forGetter(CubeSettings::coreDepth),
		ClimateMode.CODEC.optionalFieldOf("climate", ClimateMode.EVEN).forGetter(CubeSettings::climate),
		FACE_BIOMES_CODEC.optionalFieldOf("face_biomes", Map.of()).forGetter(CubeSettings::faceBiomes),
		// 没有该字段的世界使用噪声地形。
		FlatLayers.CODEC.optionalFieldOf("flat").forGetter(CubeSettings::flat)
	).apply(i, CubeSettings::new));

	public CubeSettings {
		faceBiomes = Map.copyOf(faceBiomes);
	}

	public enum ClimateMode implements StringRepresentable {
		/** 噪声的气候，与原版相同。 */
		EVEN("even"),
		/** 在太阳绕之旋转的两个角处寒冷，在两者之间的中部温暖。 */
		POLES("poles");

		public static final Codec<ClimateMode> CODEC = StringRepresentable.fromEnum(ClimateMode::values);
		private final String name;

		ClimateMode(String name) {
			this.name = name;
		}

		@Override
		public String getSerializedName() {
			return this.name;
		}
	}

	public enum Pregen implements StringRepresentable {
		OFF("off"),
		/** 出生面及其每条棱之外 {@link CubePregen#SPAWN_FACE_MARGIN} 个区块。 */
		SPAWN_FACE("spawn_face"),
		WHOLE_CUBE("whole_cube");

		public static final Codec<Pregen> CODEC = StringRepresentable.fromEnum(Pregen::values);
		private final String name;

		Pregen(String name) {
			this.name = name;
		}

		@Override
		public String getSerializedName() {
			return this.name;
		}
	}

	public CubeSettings withDiameterChunks(int diameterChunks) {
		return new CubeSettings(diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withEdgeRounding(int edgeRounding) {
		return new CubeSettings(this.diameterChunks, edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withPregen(Pregen pregen) {
		return new CubeSettings(this.diameterChunks, this.edgeRounding, this.spawnFace, pregen, this.temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withTemperature(int temperature) {
		return new CubeSettings(this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withHumidity(int humidity) {
		return new CubeSettings(this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, humidity, this.land, this.extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withLand(int land) {
		return new CubeSettings(this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, land, this.extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withExtraItemSources(boolean extraItemSources) {
		return new CubeSettings(this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withLayerDepths(int deepslateDepth, int coreDepth) {
		return new CubeSettings(
			this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, this.extraItemSources, deepslateDepth, coreDepth, this.climate,
			this.faceBiomes, this.flat
		);
	}

	public CubeSettings withClimate(ClimateMode climate) {
		return new CubeSettings(
			this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth,
			this.coreDepth, climate, this.faceBiomes, this.flat
		);
	}

	public CubeSettings withFlat(Optional<FlatLayers> flat) {
		return new CubeSettings(
			this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth,
			this.coreDepth, this.climate, this.faceBiomes, flat
		);
	}

	public CubeSettings withFaceBiomes(Map<Direction, List<ResourceKey<Biome>>> faceBiomes) {
		return new CubeSettings(
			this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth,
			this.coreDepth, this.climate, faceBiomes, this.flat
		);
	}

	/**
	 * 适合此立方体的深板岩和基岩核心深度，形式为 {deepslate, core}。核心半径至少为 1，所以至少 3 个方块宽，且其上方
	 * 至少有一个方块的石头和一个方块的深板岩。默认层不适合比 Tiny 更小的立方体。在那里，它们按与 Tiny 上相同的半径
	 * 比例取值，与旧世界保存的一致。新世界则改为保存 {@link #defaultLayerDepths}。
	 */
	public int[] layerDepths() {
		int r = CubePlanetMath.getRadiusBlocks(this.diameterChunks);
		int tinyR = CubePlanetMath.getRadiusBlocks(CubePlanetMath.TINY_DIAMETER_CHUNKS);
		int deepslateDepth = this.deepslateDepth;
		int coreDepth = this.coreDepth;
		if (r < tinyR && deepslateDepth == CubePlanetMath.DEFAULT_DEEPSLATE_DEPTH && coreDepth == CubePlanetMath.DEFAULT_CORE_DEPTH) {
			deepslateDepth = Math.max(1, deepslateDepth * r / tinyR);
			coreDepth = coreDepth * r / tinyR;
		}
		int core = Math.clamp(coreDepth, 2, r - 1);
		return new int[] {Math.clamp(deepslateDepth, 1, core - 1), core};
	}

	/**
	 * 自定义界面给此尺寸新立方体的层深度。比 Tiny 更小的立方体保留最小的核心（5 个方块宽），深板岩从到核心的半程
	 * 处开始。世界将这些保存为数字，所以 {@link #layerDepths} 读取较旧小世界默认层的深度时仍与以前一样。
	 */
	public static int[] defaultLayerDepths(int diameterChunks) {
		int core = Math.min(CubePlanetMath.DEFAULT_CORE_DEPTH, CubePlanetMath.getRadiusBlocks(diameterChunks) - 1);
		return new int[] {Math.min(CubePlanetMath.DEFAULT_DEEPSLATE_DEPTH, core / 2), core};
	}

	/** 主世界列底部的存储 Y，它延伸到这些层的核心之下。 */
	public int columnMinY() {
		return CubePlanetMath.columnMinY(this.layerDepths()[1]);
	}

	/** 气候与原版噪声不同时为 true。 */
	public boolean shiftsClimate() {
		return this.temperature != 0 || this.humidity != 0;
	}

	/** 出生面在 {@link SeamLayout#FACES} 中的索引。 */
	public int spawnFaceIndex() {
		return Arrays.asList(SeamLayout.FACES).indexOf(this.spawnFace);
	}

	/** 接缝世界生成器的设置。其他生成器返回默认值。 */
	public static CubeSettings of(ChunkGenerator generator) {
		CubeSettings settings = generator instanceof Holder holder ? holder.cubism$settings() : null;
		return settings != null ? settings : DEFAULT;
	}

	/** 由 mixin 实现在噪声生成器上。 */
	public interface Holder {
		@Nullable CubeSettings cubism$settings();

		void cubism$setSettings(@Nullable CubeSettings settings);

		/** 此生成器的立方体，在其 level 创建随机状态时设置。在此之前以及对其他生成器为 null。 */
		@Nullable SeamLayout cubism$layout();

		void cubism$setLayout(@Nullable SeamLayout layout);
	}
}
