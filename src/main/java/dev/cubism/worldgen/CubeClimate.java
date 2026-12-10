package dev.cubism.worldgen;

import com.mojang.datafixers.util.Pair;
import dev.cubism.cube.CubePlanetMath;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;

/**
 * 带有面生物群系集合或带极地气候的立方体的生物群系选择。原版选取气候参数与某位置噪声最接近的生物群系。
 * 带集合的面只从其集合中选取，所以生物群系的形状仍跟随噪声。
 *
 * <p>地形不变，所以面上的水保留：在原版选择海洋、河流或沙滩之处，面保留适合其集合温度的水，若集合中有水域
 * 生物群系则使用它们。洞穴生物群系保持原版的选择。
 *
 * <p>平坦立方体没有水，所以在那里面只从其集合中选取，水域和陆地都一样。
 */
public final class CubeClimate {
	/**
	 * 极地气候在赤道和两极处的温度偏移，以气候噪声的单位表示。太阳绕 (1, 1, 1) 对角线旋转，所以两极是立方体的
	 * 两个相对的角，赤道穿过六条棱的中点。
	 */
	private static final float EQUATOR_SHIFT = 0.45F;
	private static final float POLE_SHIFT = -0.75F;
	private static final float INV_SQRT_3 = 0.57735027F;
	private static final long SURFACE_DEPTH = Climate.quantizeCoord(0.0F);
	private static final long SURFACE_DEEP_DEPTH = Climate.quantizeCoord(1.0F);

	private final Climate.ParameterList<Holder<Biome>> all;
	private final SeamLayout layout;
	private final boolean poles;
	private final boolean flat;
	private final @Nullable FaceRule[] faces;
	/** 每个水域生物群系的种类。水只会变为同种类的水，所以海洋不会变成岸边。 */
	private final Map<Holder<Biome>, Water> water = new HashMap<>();
	private final Set<Holder<Biome>> caves = new HashSet<>();

	private CubeClimate(Climate.ParameterList<Holder<Biome>> all, SeamLayout layout, CubeSettings settings) {
		this.all = all;
		this.layout = layout;
		this.poles = settings.climate() == CubeSettings.ClimateMode.POLES;
		this.flat = settings.flat().isPresent();
		for (Pair<Climate.ParameterPoint, Holder<Biome>> entry : all.values()) {
			Water kind = Water.of(entry.getSecond());
			if (kind != null) {
				this.water.put(entry.getSecond(), kind);
			}
		}
		this.caves.addAll(caveBiomes(all));
		this.faces = new FaceRule[SeamLayout.FACES.length];
		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			List<ResourceKey<Biome>> keys = settings.faceBiomes().get(SeamLayout.FACES[face]);
			if (keys != null && !keys.isEmpty()) {
				this.faces[face] = this.rule(Set.copyOf(keys));
			}
		}
	}

	/** 设置中的规则；立方体按原版方式选择生物群系时为 null。 */
	public static @Nullable CubeClimate of(CubeSettings settings, Climate.ParameterList<Holder<Biome>> biomes, SeamLayout layout) {
		if (settings.climate() == CubeSettings.ClimateMode.EVEN && settings.faceBiomes().values().stream().allMatch(List::isEmpty)) {
			return null;
		}
		return new CubeClimate(biomes, layout, settings);
	}

	/** 只有洞穴层才有的生物群系，面集合不会改变它们。 */
	public static Set<Holder<Biome>> caveBiomes(Climate.ParameterList<Holder<Biome>> biomes) {
		Set<Holder<Biome>> surface = new HashSet<>();
		Set<Holder<Biome>> caves = new HashSet<>();
		for (Pair<Climate.ParameterPoint, Holder<Biome>> entry : biomes.values()) {
			(isSurface(entry.getFirst()) ? surface : caves).add(entry.getSecond());
		}
		caves.removeAll(surface);
		return caves;
	}

	/** level 中某四分位置处的生物群系，即原版为 {@code target} 选择它的位置。 */
	public Holder<Biome> atStorage(int quartX, int quartY, int quartZ, Climate.TargetPoint target) {
		int x = QuartPos.toBlock(quartX) + 2;
		int z = QuartPos.toBlock(quartZ) + 2;
		int[] cube = new int[3];
		this.layout.toCube(this.layout.faceIndexAt(x), x, QuartPos.toBlock(quartY) + 2, z, cube);
		return this.atCube(cube[0], cube[1], cube[2], target);
	}

	/** 某立方体坐标处的生物群系（Y 按 level 中的方式计数），即原版为 {@code target} 选择它的位置。 */
	public Holder<Biome> atCube(int x, int y, int z, Climate.TargetPoint target) {
		if (this.poles) {
			target = this.poles(x, y - this.layout.centerY, z, target);
		}
		Holder<Biome> vanilla = this.all.findValue(target);
		FaceRule rule = this.faces[this.layout.ownerFace(x, y, z)];
		if (rule == null || this.caves.contains(vanilla)) {
			return vanilla;
		}
		if (this.flat && rule.exact != null) {
			return rule.exact.findValue(target);
		}
		Water kind = this.water.get(vanilla);
		if (kind != null) {
			Climate.ParameterList<Holder<Biome>> list = rule.water.get(kind);
			return list == null || rule.waterBiomes.contains(vanilla) ? vanilla : list.findValue(target);
		}
		return rule.landList == null || rule.land.contains(vanilla) ? vanilla : rule.landList.findValue(target);
	}

	private Climate.TargetPoint poles(int x, int y, int z, Climate.TargetPoint target) {
		// 该位置上方地表点的纬度，按气候噪声的读取方式。位置本身的方向会随深度向角偏移，
		// 因而温带河流曾在其自身表面以下很深处结冰。
		double[] surface = new double[3];
		CubePlanetMath.roundedCubeSurfacePoint(x, y, z, this.layout.radius, this.layout.edgeRounding(), surface);
		double length = Math.sqrt(surface[0] * surface[0] + surface[1] * surface[1] + surface[2] * surface[2]);
		if (length == 0.0) {
			return target;
		}
		// 纬度的正弦：赤道上为 0，极点处为 1。
		float pole = (float) (Math.abs(surface[0] + surface[1] + surface[2]) * INV_SQRT_3 / length);
		float shift = EQUATOR_SHIFT + (POLE_SHIFT - EQUATOR_SHIFT) * pole;
		return new Climate.TargetPoint(
			target.temperature() + Climate.quantizeCoord(shift), target.humidity(), target.continentalness(), target.erosion(), target.depth(),
			target.weirdness()
		);
	}

	private FaceRule rule(Set<ResourceKey<Biome>> keys) {
		List<Pair<Climate.ParameterPoint, Holder<Biome>>> land = new ArrayList<>();
		List<Pair<Climate.ParameterPoint, Holder<Biome>>> chosenWater = new ArrayList<>();
		long minTemperature = Long.MAX_VALUE;
		long maxTemperature = Long.MIN_VALUE;
		for (Pair<Climate.ParameterPoint, Holder<Biome>> entry : this.all.values()) {
			Holder<Biome> biome = entry.getSecond();
			if (biome.unwrapKey().filter(keys::contains).isEmpty() || this.caves.contains(biome)) {
				continue;
			}
			if (this.water.containsKey(biome)) {
				chosenWater.add(entry);
			} else if (isSurface(entry.getFirst())) {
				land.add(entry);
				minTemperature = Math.min(minTemperature, entry.getFirst().temperature().min());
				maxTemperature = Math.max(maxTemperature, entry.getFirst().temperature().max());
			}
		}
		Map<Water, Climate.ParameterList<Holder<Biome>>> water = new EnumMap<>(Water.class);
		Set<Holder<Biome>> waterBiomes = new HashSet<>();
		for (Water kind : Water.values()) {
			// 集合中的水域生物群系优先。集合缺少的种类取适合其陆地的水。
			List<Pair<Climate.ParameterPoint, Holder<Biome>>> entries = this.ofKind(chosenWater, kind);
			if (entries.isEmpty() && !land.isEmpty()) {
				entries = this.suited(kind, minTemperature, maxTemperature);
			}
			if (!entries.isEmpty()) {
				water.put(kind, new Climate.ParameterList<>(entries));
				entries.forEach(entry -> waterBiomes.add(entry.getSecond()));
			}
		}
		Set<Holder<Biome>> landBiomes = new HashSet<>();
		land.forEach(entry -> landBiomes.add(entry.getSecond()));
		List<Pair<Climate.ParameterPoint, Holder<Biome>>> exact = new ArrayList<>(land);
		exact.addAll(chosenWater);
		return new FaceRule(
			landBiomes, land.isEmpty() ? null : new Climate.ParameterList<>(land), waterBiomes, water, exact.isEmpty() ? null : new Climate.ParameterList<>(exact)
		);
	}

	/**
	 * 某种类中具有集合陆地温度的水，使冰冻海洋位于冰原旁、暖水海洋位于沙漠旁。若该种类没有具有这些温度的水，
	 * 则取温度最接近的水。
	 */
	private List<Pair<Climate.ParameterPoint, Holder<Biome>>> suited(Water kind, long min, long max) {
		List<Pair<Climate.ParameterPoint, Holder<Biome>>> water = this.ofKind(this.all.values(), kind);
		long nearest = Long.MAX_VALUE;
		for (Pair<Climate.ParameterPoint, Holder<Biome>> entry : water) {
			nearest = Math.min(nearest, gap(entry.getFirst().temperature(), min, max));
		}
		long best = nearest;
		return water.stream().filter(entry -> gap(entry.getFirst().temperature(), min, max) == best).toList();
	}

	/** 某范围在 [min, max] 之外的距离：两者共享的不只是一个端点时为 0。 */
	private static long gap(Climate.Parameter range, long min, long max) {
		if (range.max() > min && range.min() < max) {
			return 0;
		}
		return range.max() <= min ? min - range.max() + 1 : range.min() - max + 1;
	}

	private List<Pair<Climate.ParameterPoint, Holder<Biome>>> ofKind(List<Pair<Climate.ParameterPoint, Holder<Biome>>> entries, Water kind) {
		return entries.stream().filter(entry -> this.water.get(entry.getSecond()) == kind).toList();
	}

	/** 原版为每个地表生物群系在深度 0 和深度 1 各给一个点。洞穴生物群系的范围介于两者之间。 */
	private static boolean isSurface(Climate.ParameterPoint point) {
		Climate.Parameter depth = point.depth();
		return depth.min() == depth.max() && (depth.min() == SURFACE_DEPTH || depth.min() == SURFACE_DEEP_DEPTH);
	}

	private enum Water {
		OCEAN, DEEP_OCEAN, RIVER, BEACH, SHORE;

		static @Nullable Water of(Holder<Biome> biome) {
			String path = biome.unwrapKey().map(key -> key.identifier().getPath()).orElse("");
			boolean vanilla = biome.unwrapKey().filter(key -> key.identifier().getNamespace().equals(Identifier.DEFAULT_NAMESPACE)).isPresent();
			if (biome.is(BiomeTags.IS_DEEP_OCEAN) || vanilla && path.startsWith("deep_") && path.endsWith("ocean")) {
				return DEEP_OCEAN;
			}
			if (biome.is(BiomeTags.IS_OCEAN) || vanilla && path.endsWith("ocean")) {
				return OCEAN;
			}
			if (biome.is(BiomeTags.IS_RIVER) || vanilla && path.endsWith("river")) {
				return RIVER;
			}
			if (biome.is(BiomeTags.IS_BEACH) || vanilla && path.endsWith("beach")) {
				return BEACH;
			}
			return vanilla && path.equals("stony_shore") ? SHORE : null;
		}
	}

	/**
	 * 一个面的生物群系。没有陆地生物群系的集合让该面的陆地保持原版的选择。
	 *
	 * @param landList 面的陆地不受限制时为 null
	 * @param water 每种水可以变成的水域生物群系。没有列表的种类保持原版的选择
	 * @param exact 集合中的每个地表生物群系，平坦面从中选取
	 */
	private record FaceRule(
		Set<Holder<Biome>> land, Climate.@Nullable ParameterList<Holder<Biome>> landList, Set<Holder<Biome>> waterBiomes,
		Map<Water, Climate.ParameterList<Holder<Biome>>> water, Climate.@Nullable ParameterList<Holder<Biome>> exact
	) {}

	/** 由 mixin 实现在多噪声生物群系源上，之后它通过这些规则选择生物群系。 */
	public interface Source {
		@Nullable CubeClimate cubism$climate();

		void cubism$setClimate(@Nullable CubeClimate climate);

		Climate.ParameterList<Holder<Biome>> cubism$parameters();
	}
}
