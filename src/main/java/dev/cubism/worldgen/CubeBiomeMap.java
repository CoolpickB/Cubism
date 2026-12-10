package dev.cubism.worldgen;

import dev.cubism.cube.CubePlanetMath;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * 某个种子下立方体世界的生物群系，无需生成任何地形，用于自定义界面的预览。气候来自与生成器相同、并为立方体
 * 改写过的噪声路由器，所以地图与世界一致。
 *
 * <p>每个面是一个单元格网格，从立方体外部观察：单元格 (s, t) 位于距中心 {@code a * u + b * v + n * r} 处，
 * u 随 s 增大，v 随 t 增大，a、b 来自 {@link CubePregen#viewAxes}。单元格的地表生物群系以深度 0 选取，即地形
 * 表面处的深度。洞穴生物群系来自表面以下两个层，使用更粗的网格。
 */
public final class CubeBiomeMap {
	/** 洞穴层，以原版世界的高度表示。立方体将其地壳映射到原版高度上。 */
	private static final int[] CAVE_LAYERS_VANILLA_Y = {0, -40};
	private static final int CAVE_STEP = 4;

	public final int cells;
	/** 每个面和单元格的地表生物群系，位于索引 {@code s * cells + t}。 */
	public final Holder<Biome>[][] surface;
	/** 地表或洞穴层中的每个生物群系。 */
	public final Set<Holder<Biome>> present;
	/** 每个面上 {@link #present} 中的生物群系，按面索引排列。搜索未采样的面为空。 */
	public final List<Set<Holder<Biome>>> presentOnFace;

	private CubeBiomeMap(int cells, Holder<Biome>[][] surface, Set<Holder<Biome>> present, List<Set<Holder<Biome>>> presentOnFace) {
		this.cells = cells;
		this.surface = surface;
		this.present = present;
		this.presentOnFace = presentOnFace;
	}

	/** 地图布置某个面时所用的两条轴。 */
	public static Vec3i[] axes(int face) {
		Vec3i[] view = CubePregen.viewAxes(SeamLayout.FACES[face]);
		return new Vec3i[] {view[0], view[1]};
	}

	/** 一个种子的气候。创建它会构建该种子的所有噪声，所以搜索为它尝试的每个种子各创建一个。 */
	public static final class Sampler {
		private final MultiNoiseBiomeSource biomes;
		private final RandomState randomState;
		private final long seed;
		private final Climate.Sampler climate;
		private final SeamLayout layout;
		private final @Nullable CubeClimate rules;

		public Sampler(
			HolderGetter<NormalNoise> noises, NoiseGeneratorSettings settings, MultiNoiseBiomeSource biomes, CubeSettings cube, long seed
		) {
			this.biomes = biomes;
			this.seed = seed;
			this.layout = SeamLayout.of(cube);
			this.rules = CubeClimate.of(cube, ((CubeClimate.Source) biomes).cubism$parameters(), this.layout);
			RandomState state = RandomState.create(
				noises, seed, settings.useLegacyRandomSource(), settings.defaultBlock(), settings.seaLevel(),
				CubeDensityFunctions.rewriteRouter(
					CubeDensityFunctions.withClimateShift(settings.noiseRouter(), cube.temperature(), cube.humidity()),
					this.layout.centerY, this.layout.radius, CubePlanetMath.TOP_SURFACE_Y, this.layout.innerBedrockRadius, this.layout.deepslateDepth, this.layout.edgeRounding(), this.layout.land()
				)
			);
			this.randomState = state;
			this.climate = state.createClimateSampler(SamplerContext.EMPTY_UNCACHED);
		}

		public RandomState randomState() {
			return this.randomState;
		}

		public long seed() {
			return this.seed;
		}

		/** level 中某方块位置的地表生物群系，以立方体坐标表示，立方体以其中心高度为中心。 */
		public Holder<Biome> surfaceBiomeAt(int x, int y, int z) {
			return this.surfaceBiome(new int[] {x, y, z});
		}

		/**
		 * 沿每条面棱以 {@code cells} 个单元格采样立方体。{@code stop} 变为 true 时返回 null。
		 * 给定 {@code wanted} 时，采样在最后一个所需生物群系出现的面之后结束：搜索不需要更多，
		 * 而它得到的地图在该面之后没有地表。
		 */
		@SuppressWarnings("unchecked")
		public @Nullable CubeBiomeMap sample(int cells, @Nullable Set<Holder<Biome>> wanted, BooleanSupplier stop) {
			Holder<Biome>[][] surface = new Holder[SeamLayout.FACES.length][cells * cells];
			Set<Holder<Biome>> present = new HashSet<>();
			List<Set<Holder<Biome>>> presentOnFace = new ArrayList<>();
			Set<Holder<Biome>> missing = wanted == null ? null : new HashSet<>(wanted);
			double step = 2.0 * this.layout.radius / cells;
			for (int face = 0; face < SeamLayout.FACES.length; face++) {
				if (stop.getAsBoolean()) {
					return null;
				}
				Vec3i n = SeamLayout.FACES[face].getUnitVec3i();
				Vec3i[] axes = axes(face);
				Set<Holder<Biome>> onFace = new HashSet<>();
				presentOnFace.add(onFace);
				for (int s = 0; s < cells; s++) {
					double u = -this.layout.radius + (s + 0.5) * step;
					for (int t = 0; t < cells; t++) {
						double v = -this.layout.radius + (t + 0.5) * step;
						Holder<Biome> biome = this.surfaceBiome(point(axes, n, u, v, this.layout.radius));
						surface[face][s * cells + t] = biome;
						onFace.add(biome);
						if (s % CAVE_STEP == 0 && t % CAVE_STEP == 0) {
							for (int vanillaY : CAVE_LAYERS_VANILLA_Y) {
								onFace.add(this.caveBiome(point(axes, n, u, v, this.layout.radius - this.crustDepth(vanillaY))));
							}
						}
					}
				}
				present.addAll(onFace);
				if (missing != null && missing.removeIf(present::contains) && missing.isEmpty()) {
					break;
				}
			}
			while (presentOnFace.size() < SeamLayout.FACES.length) {
				presentOnFace.add(Set.of());
			}
			return new CubeBiomeMap(cells, surface, present, presentOnFace);
		}

		private float crustDepth(int vanillaY) {
			return CubePlanetMath.crustDepth(CubePlanetMath.TOP_SURFACE_Y - vanillaY, this.layout.deepslateDepth, this.layout.coreDepth);
		}

		/**
		 * level 中某地表位置下方的洞穴生物群系，位于 {@link #sample} 查看的那些层上。法线是该位置所在面的法线。
		 */
		public List<Holder<Biome>> caveBiomesBelow(int[] surface, Vec3i normal) {
			List<Holder<Biome>> found = new ArrayList<>();
			for (int vanillaY : CAVE_LAYERS_VANILLA_Y) {
				float depth = this.crustDepth(vanillaY);
				found.add(this.caveBiome(new int[] {
					(int) Math.floor(surface[0] - normal.getX() * depth),
					(int) Math.floor(surface[1] - normal.getY() * depth),
					(int) Math.floor(surface[2] - normal.getZ() * depth)
				}));
			}
			return found;
		}

		private Holder<Biome> caveBiome(int[] p) {
			Climate.TargetPoint target = this.climate.sample(p[0] >> 2, p[1] >> 2, p[2] >> 2);
			return this.rules == null ? this.biomes.getNoiseBiome(target) : this.rules.atCube(p[0], p[1], p[2], target);
		}

		private Holder<Biome> surfaceBiome(int[] p) {
			Climate.Sampler c = this.climate;
			Climate.TargetPoint target = Climate.target(
				c.temperature().sampleValue(p[0], p[1], p[2]),
				c.humidity().sampleValue(p[0], p[1], p[2]),
				c.continentalness().sampleValue(p[0], p[1], p[2]),
				c.erosion().sampleValue(p[0], p[1], p[2]),
				0.0F,
				c.weirdness().sampleValue(p[0], p[1], p[2])
			);
			return this.rules == null ? this.biomes.getNoiseBiome(target) : this.rules.atCube(p[0], p[1], p[2], target);
		}

		/** level 中距立方体中心 {@code a * u + b * v + n * height} 处的方块位置。 */
		private int[] point(Vec3i[] axes, Vec3i n, double u, double v, double height) {
			Vec3i a = axes[0];
			Vec3i b = axes[1];
			return new int[] {
				(int) Math.floor(a.getX() * u + b.getX() * v + n.getX() * height),
				(int) Math.floor(a.getY() * u + b.getY() * v + n.getY() * height) + this.layout.centerY,
				(int) Math.floor(a.getZ() * u + b.getZ() * v + n.getZ() * height)
			};
		}
	}
}
