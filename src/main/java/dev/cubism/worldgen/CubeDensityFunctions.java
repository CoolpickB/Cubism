package dev.cubism.worldgen;

import com.mojang.serialization.MapCodec;
import dev.cubism.core.CoreCavern;
import dev.cubism.cube.CubePlanetMath;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Interval;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.Noises;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.generator.ConstantFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.GradientFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.NoiseFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.ShiftNoiseFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.CacheFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.LerpFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.SliceFunction;
import net.minecraft.world.level.levelgen.synth.Noise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

public final class CubeDensityFunctions {
	private CubeDensityFunctions() {}

	/**
	 * 在温度和湿度（路由器称之为 vegetation）上加了偏移的路由器。偏移以气候范围的百分之一为单位。生物群系搜索取最近的
	 * 生物群系，所以超出范围的气候会给出最极端的生物群系。
	 */
	public static NoiseRouter withClimateShift(NoiseRouter router, int temperature, int humidity) {
		if (temperature == 0 && humidity == 0) {
			return router;
		}
		return new NoiseRouter(
			shifted(router.temperature(), temperature),
			shifted(router.vegetation(), humidity),
			router.continents(),
			router.erosion(),
			router.depth(),
			router.ridges(),
			router.chunkSurfaceLevel(),
			router.finalDensity()
		);
	}

	private static DensityFunction shifted(DensityFunction function, int hundredths) {
		return hundredths == 0 ? function : DensityFunctions.add(function, DensityFunctions.constant(hundredths / 100.0F));
	}

	public static NoiseRouter rewriteRouter(
		NoiseRouter router, int centerY, int radiusBlocks, int surfaceY, int innerBedrockRadius, int deepslateDepth, int rounding, int land
	) {
		DfRewriteRule rule = cubeRule(centerY, radiusBlocks, radiusBlocks, surfaceY, innerBedrockRadius, deepslateDepth, rounding, land, false);
		return new NoiseRouter(
			rule.rewrite(router.temperature()),
			rule.rewrite(router.vegetation()),
			rule.rewrite(router.continents()),
			rule.rewrite(router.erosion()),
			rule.rewrite(router.depth()),
			rule.rewrite(router.ridges()),
			rule.rewrite(router.chunkSurfaceLevel()),
			rule.rewrite(router.finalDensity())
		);
	}

	/**
	 * 改写密度函数，使其在世界坐标中作用于立方体。该规则带记忆化且非线程安全。
	 * 二维噪声（如气候）在 {@code surfaceNoiseRadius} 处的立方体表面上读取。启用
	 * {@code squareFloor} 时，结束于 {@link #SQUARE_FLOOR_TOP} 以下的梯度从未圆角化的立方体测量高度。
	 */
	public static DfRewriteRule cubeRule(
		int centerY, int radiusBlocks, int surfaceNoiseRadius, int surfaceY, int innerBedrockRadius, int deepslateDepth, int rounding,
		int land, boolean squareFloor
	) {
		Map<DensityFunction, DensityFunction> memo = new IdentityHashMap<>();
		return new DfRewriteRule() {
			@Override
			public DensityFunction rewrite(DensityFunction fn) {
				DensityFunction cached = memo.get(fn);
				if (cached != null) {
					return cached;
				}

				DensityFunction unwrapped = fn;
				DensityFunction next = DfRewriteRule.INLINE_REFERENCE.rewrite(unwrapped);
				while (next != unwrapped) {
					unwrapped = next;
					next = DfRewriteRule.INLINE_REFERENCE.rewrite(unwrapped);
				}

				// 剥离 2D/1D SliceFunction 包装，使 Y 在到达三维立方体采样器之前绝不会被置零
				if (unwrapped instanceof SliceFunction) {
					DensityFunction[] childRef = new DensityFunction[1];
					unwrapped.rewriteChildren(child -> {
						childRef[0] = child;
						return child;
					});
					if (childRef[0] != null) {
						DensityFunction res = this.rewrite(childRef[0]);
						memo.put(fn, res);
						return res;
					}
				}

				if (unwrapped.getClass().getName().equals(TECTONIC_NOISE)) {
					DensityFunction res = this.rewrite(tectonicNoise(unwrapped));
					memo.put(fn, res);
					return res;
				}

				Holder<NormalNoise> autoShiftYNoise = null;
				if (unwrapped instanceof NoiseFunction nf && nf.yScale() == 0.0) {
					DensityFunction rawShiftX = unwrapReferences(nf.shiftX());
					DensityFunction rawShiftY = unwrapReferences(nf.shiftY());
					if (rawShiftX instanceof ShiftNoiseFunction snf && rawShiftY.domainAxes() == DensityFunction.NO_AXES) {
						autoShiftYNoise = snf.offsetNoise();
					}
				}

				DensityFunction rewrittenChildren = unwrapped.rewriteChildren(this);
				DensityFunction transformed = transformNode(
					rewrittenChildren, autoShiftYNoise, centerY, radiusBlocks, surfaceNoiseRadius, surfaceY, innerBedrockRadius, deepslateDepth, rounding,
					land, squareFloor
				);
				memo.put(fn, transformed);
				return transformed;
			}
		};
	}

	/**
	 * Tectonic 的二维噪声：{@code noise(x * scale + shiftX, 0, z * scale + shiftZ) * multiplier + offset}。它不是
	 * 原版噪声，所以立方体规则没有在立方体表面上读取它。每个面在其自身的存储 X 和 Z 处读取，各面无法衔接，
	 * 在侧面上还呈条纹状。
	 */
	private static final String TECTONIC_NOISE = "dev.worldgen.tectonic.worldgen.densityfunction.ConfigNoise";

	/** 与 Tectonic 噪声作用相同的原版二维噪声，使规则能像其他噪声一样改写它。 */
	@SuppressWarnings("unchecked")
	private static DensityFunction tectonicNoise(DensityFunction fn) {
		try {
			Map<String, Object> parts = new HashMap<>();
			for (RecordComponent component : fn.getClass().getRecordComponents()) {
				parts.put(component.getName(), component.getAccessor().invoke(fn));
			}
			DensityFunction noise = new NoiseFunction(
				(Holder<NormalNoise>) parts.get("noise"), (Float) parts.get("scale"), 0.0,
				(DensityFunction) parts.get("shiftX"), DensityFunctions.zero(), (DensityFunction) parts.get("shiftZ")
			);
			return DensityFunctions.add(
				DensityFunctions.mul(noise, DensityFunctions.constant((Float) parts.get("multiplier"))),
				DensityFunctions.constant((Float) parts.get("offset"))
			);
		} catch (ReflectiveOperationException | ClassCastException e) {
			throw new IllegalStateException("Unknown shape of the Tectonic noise " + fn, e);
		}
	}

	private static DensityFunction unwrapReferences(DensityFunction fn) {
		DensityFunction cur = fn;
		DensityFunction next = DfRewriteRule.INLINE_REFERENCE.rewrite(cur);
		while (next != cur) {
			cur = next;
			next = DfRewriteRule.INLINE_REFERENCE.rewrite(cur);
		}
		return cur;
	}

	private static DensityFunction transformNode(
		DensityFunction fn,
		Holder<NormalNoise> autoShiftYNoise,
		int centerY,
		int radiusBlocks,
		int surfaceNoiseRadius,
		int surfaceY,
		int innerBedrockRadius,
		int deepslateDepth,
		int rounding,
		int land,
		boolean squareFloor
	) {
		if (fn instanceof NoiseFunction nf && nf.yScale() == 0.0) {
			DensityFunction shiftY = autoShiftYNoise != null
				? new CubeShiftNoiseFunction(autoShiftYNoise, ShiftAxis.Y, centerY, surfaceNoiseRadius, rounding, nf.shiftX().range())
				: nf.shiftY();

			return new CubeSurfaceNoiseFunction(
				nf.noise(),
				nf.xzScale(),
				nf.shiftX(),
				shiftY,
				nf.shiftZ(),
				centerY,
				surfaceNoiseRadius,
				rounding,
				land,
				surfaceOnly(nf.shiftX()) && surfaceOnly(shiftY) && surfaceOnly(nf.shiftZ()),
				nf.range()
			);
		}

		if (fn instanceof ShiftNoiseFunction snf) {
			ShiftAxis axis = (snf instanceof ShiftNoiseFunction.ShiftB) ? ShiftAxis.Z : ShiftAxis.X;
			return new CubeShiftNoiseFunction(snf.offsetNoise(), axis, centerY, surfaceNoiseRadius, rounding, snf.range());
		}

		// 世界底部之上的过渡将密度渐变为一个固体常量。在斑块中则改为渐变为空气。
		if (fn instanceof LerpFunction lerp && lerp.alpha() instanceof CubeRadialGradientFunction slide && slide.fromCoordinate() == -64 && slide.toCoordinate() == -40
			&& lerp.first() instanceof ConstantFunction solid) {
			return new LerpFunction(lerp.alpha(), new CubeCoreFloorFunction(solid.value(), centerY, innerBedrockRadius + CoreCavern.BEDROCK_TOP), lerp.second());
		}

		if (fn instanceof GradientFunction gf && gf.axis() == Direction.Axis.Y) {
			return new CubeRadialGradientFunction(
				gf.fromCoordinate(),
				gf.toCoordinate(),
				gf.fromValue(),
				gf.toValue(),
				centerY,
				radiusBlocks,
				surfaceY,
				innerBedrockRadius,
				deepslateDepth,
				rounding,
				squareFloor && Math.max(gf.fromCoordinate(), gf.toCoordinate()) <= SQUARE_FLOOR_TOP,
				gf.range()
			);
		}

		return fn;
	}

	/** 沿面轴线在方形立方体之上的高度，即存储中的高度。 */
	private static double squareCubeDistance(int x, int y, int z, int r) {
		return Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) - r;
	}

	/**
	 * 下界底部梯度的最高原版 Y。圆角立方体位于方形立方体之外，所以在圆角底面上，棱附近的地面会沉到存储 Y 0 以下，
	 * 熔岩便淹没那里的基岩。方形底面使地面保持在基岩处，而顶部仍在每条棱上弯曲。
	 */
	private static final int SQUARE_FLOOR_TOP = 64;

	public enum ShiftAxis {
		X, Y, Z
	}

	public record CubeSurfaceNoiseFunction(
		Holder<NormalNoise> noise,
		double scale,
		DensityFunction shiftX,
		DensityFunction shiftY,
		DensityFunction shiftZ,
		int centerY,
		int radiusBlocks,
		int rounding,
		int land,
		/** 当偏移也只取决于地表点、因而整个值都只取决于地表点时为 true。 */
		boolean surfaceShifts,
		Interval range
	) implements DensityFunction {
		@Override
		public DensitySampler compileSampler(CompileContext context) {
			Noise compiledNoise = context.createNoiseSampler(this.noise);
			boolean surfaceShifts = this.surfaceShifts;
			ThreadLocal<SurfaceCache> cache = ThreadLocal.withInitial(SurfaceCache::new);
			DensitySampler sxSampler = this.shiftX.compileSampler(context);
			DensitySampler sySampler = this.shiftY.compileSampler(context);
			DensitySampler szSampler = this.shiftZ.compileSampler(context);
			double s = this.scale;
			int cy = this.centerY;
			double r = this.radiusBlocks;
			int rounding = this.rounding;
			int land = this.land;
			boolean continentalness = this.noise.is(Noises.CONTINENTALNESS) || this.noise.is(Noises.CONTINENTALNESS_LARGE);

			return new DensitySampler() {
				@Override
				public void sampleVolume(SamplerContext ctx, DensityBuffer buffer, DensityVolume volume) {
					if (surfaceShifts) {
						sampleBySurface(ctx, buffer, volume, cy, r, rounding, cache.get(), this::value);
					} else {
						DensitySampler.sampleVolumeNaive(ctx, buffer, volume, this);
					}
				}

				@Override
				public float sampleValue(SamplerContext ctx, int x, int y, int z) {
					double[] surface = new double[3];
					CubePlanetMath.roundedCubeSurfacePoint(x, y - cy, z, r, rounding, surface);
					return surfaceShifts ? cache.get().get(ctx, x, y, z, surface, this::value) : this.value(ctx, x, y, z, surface);
				}

				private float value(SamplerContext ctx, int x, int y, int z, double[] surface) {
					double nx = surface[0] * s + sxSampler.sampleValue(ctx, x, y, z);
					double ny = surface[1] * s + sySampler.sampleValue(ctx, x, y, z);
					double nz = surface[2] * s + szSampler.sampleValue(ctx, x, y, z);
					float value = (float) compiledNoise.get(nx, ny, nz);
					return continentalness ? CubeDensityFunctions.land(value, land) + edgeLandBias(surface, r, rounding) : value;
				}
			};
		}

		@Override
		public DensityFunction rewriteChildren(DfRewriteRule rule) {
			DensityFunction nx = rule.rewrite(this.shiftX);
			DensityFunction ny = rule.rewrite(this.shiftY);
			DensityFunction nz = rule.rewrite(this.shiftZ);
			if (nx == this.shiftX && ny == this.shiftY && nz == this.shiftZ) {
				return this;
			}
			return new CubeSurfaceNoiseFunction(
				this.noise, this.scale, nx, ny, nz, this.centerY, this.radiusBlocks, this.rounding, this.land, this.surfaceShifts, this.range
			);
		}

		@Override
		public int domainAxes() {
			return DensityFunction.ALL_AXES;
		}

		@Override
		public MapCodec<? extends DensityFunction> codec() {
			return NoiseFunction.CODEC;
		}
	}

	/** 作为立方体偏移噪声或常量的偏移（无论外面套了什么缓存）只取决于地表点。 */
	private static boolean surfaceOnly(DensityFunction fn) {
		DensityFunction f = unwrapReferences(fn);
		while (f instanceof CacheFunction cache) {
			f = unwrapReferences(cache.input());
		}
		return f instanceof CubeShiftNoiseFunction || f instanceof ConstantFunction;
	}

	private interface SurfaceValue {
		float get(SamplerContext ctx, int x, int y, int z, double[] surface);
	}

	/**
	 * 按地表点存储的某函数的值，每个线程一份。在棱的圆角之外，一个面列只有一个地表点，原版每列只读取一次其二维噪声。
	 * 若按位置采样（例如生物群系的每个 4 方块小段），这些噪声曾占生成时间的四分之一。每个槽保留最后哈希到它的点。
	 */
	private static final class SurfaceCache {
		private static final int SLOTS = 2048;
		/** 距离小于此值的地表点共享一个值。沿一个面列，它们只相差舍入误差。 */
		private static final double SAME_POINT = 1.0e-6;
		private final double[] points = new double[SLOTS * 3];
		private final float[] values = new float[SLOTS];

		SurfaceCache() {
			Arrays.fill(this.points, Double.NaN);
		}

		float get(SamplerContext ctx, int x, int y, int z, double[] surface, SurfaceValue value) {
			long hash = Math.round(surface[0] * 4.0) * 0x9E3779B97F4A7C15L
				^ Math.round(surface[1] * 4.0) * 0xC2B2AE3D27D4EB4FL
				^ Math.round(surface[2] * 4.0) * 0x165667B19E3779F9L;
			int slot = (int) (hash >>> 40) & (SLOTS - 1);
			int at = slot * 3;
			if (Math.abs(this.points[at] - surface[0]) < SAME_POINT && Math.abs(this.points[at + 1] - surface[1]) < SAME_POINT
				&& Math.abs(this.points[at + 2] - surface[2]) < SAME_POINT) {
				return this.values[slot];
			}
			float result = value.get(ctx, x, y, z, surface);
			this.points[at] = surface[0];
			this.points[at + 1] = surface[1];
			this.points[at + 2] = surface[2];
			this.values[slot] = result;
			return result;
		}
	}

	/** 通过缓存采样一个只取决于每个位置下方地表点的值。 */
	private static void sampleBySurface(
		SamplerContext ctx, DensityBuffer buffer, DensityVolume volume, int centerY, double r, int rounding, SurfaceCache cache, SurfaceValue value
	) {
		double[] surface = new double[3];
		int index = 0;
		for (int z = 0; z < volume.sizeZ(); z++) {
			int blockZ = volume.blockZ(z);
			for (int x = 0; x < volume.sizeX(); x++) {
				int blockX = volume.blockX(x);
				for (int y = 0; y < volume.sizeY(); y++) {
					int blockY = volume.blockY(y);
					CubePlanetMath.roundedCubeSurfacePoint(blockX, blockY - centerY, blockZ, r, rounding, surface);
					buffer.set(index++, cache.get(ctx, blockX, blockY, blockZ, surface, value));
				}
			}
		}
	}

	/** 大陆性低于 -0.19 为海洋，高于 -0.11 为陆地。 */
	private static final float ALL_SEA_CENTER = -0.62F;
	private static final float ALL_SEA_TOP = -0.22F;
	private static final float ALL_LAND_CENTER = 0.5F;
	private static final float ALL_LAND_BOTTOM = 0.05F;
	/** 在设置两端保留多少噪声变化，使海底和丘陵不会是平的。 */
	private static final float END_VARIATION = 0.4F;

	/**
	 * 陆地设置下的大陆性，取值 -100 到 100。在两端，每个值都是海洋或陆地，并保留部分噪声变化，这也保留了深海和浅海。
	 * 在两端之间，噪声按设置的比例向该端移动，使在以海洋为主的立方体上只有最内陆的地面仍是陆地。
	 */
	public static float land(float value, int land) {
		if (land == 0) {
			return value;
		}
		float end = land < 0
			? Math.min(ALL_SEA_TOP, value * END_VARIATION + ALL_SEA_CENTER)
			: Math.max(ALL_LAND_BOTTOM, value * END_VARIATION + ALL_LAND_CENTER);
		return Mth.lerp(Math.abs(land) / 100.0F, value, end);
	}

	/**
	 * 棱处大陆性的提升幅度。内陆从约 0.03 开始，海洋低于 -0.19。目前关闭，使地形只由种子决定。
	 * 将来的棱重力设置可以把它带回来。
	 */
	private static final float EDGE_LAND_BIAS = 0.0f;
	/** 棱偏置越过圆角肩部向面内延伸的距离，以方块计。 */
	private static final int EDGE_LAND_WIDTH = 48;

	/**
	 * 提升立方体棱附近的大陆性。圆角肩部的地面沉到面平面以下，那里的海洋会以薄层覆盖斜坡并在棱上弯曲。
	 * 有了偏置，肩部成为陆地，海洋向面中心汇聚，这是真实立方体重力会形成的碗状的温和版本。
	 */
	private static float edgeLandBias(double[] surface, double r, int rounding) {
		double ax = Math.abs(surface[0]);
		double ay = Math.abs(surface[1]);
		double az = Math.abs(surface[2]);
		// 沿面到最近棱的距离：最大的坐标是面轴，次大的是棱。
		double second = Math.max(Math.min(ax, ay), Math.min(Math.max(ax, ay), az));
		double width = rounding + EDGE_LAND_WIDTH;
		double t = Mth.clamp(1.0 - (r - second) / width, 0.0, 1.0);
		return (float) (EDGE_LAND_BIAS * t * t * (3.0 - 2.0 * t));
	}

	public record CubeShiftNoiseFunction(
		Holder<NormalNoise> offsetNoise,
		ShiftAxis axis,
		int centerY,
		int radiusBlocks,
		int rounding,
		Interval range
	) implements DensityFunction {
		@Override
		public DensitySampler compileSampler(CompileContext context) {
			Noise compiledNoise = context.createNoiseSampler(this.offsetNoise);
			ShiftAxis ax = this.axis;
			int cy = this.centerY;
			double r = this.radiusBlocks;
			int rounding = this.rounding;
			ThreadLocal<SurfaceCache> cache = ThreadLocal.withInitial(SurfaceCache::new);

			return new DensitySampler() {
				private final SurfaceValue value = (c, x, y, z, surface) -> this.value(surface);

				@Override
				public void sampleVolume(SamplerContext ctx, DensityBuffer buffer, DensityVolume volume) {
					sampleBySurface(ctx, buffer, volume, cy, r, rounding, cache.get(), this.value);
				}

				@Override
				public float sampleValue(SamplerContext ctx, int x, int y, int z) {
					double[] surface = new double[3];
					CubePlanetMath.roundedCubeSurfacePoint(x, y - cy, z, r, rounding, surface);
					return cache.get().get(ctx, x, y, z, surface, this.value);
				}

				private float value(double[] surface) {
					double sx = surface[0] * 0.25;
					double sy = surface[1] * 0.25;
					double sz = surface[2] * 0.25;

					float raw = switch (ax) {
						case X -> compiledNoise.get(sx, sy, sz);
						case Y -> compiledNoise.get(sy, sz, sx);
						case Z -> compiledNoise.get(sz, sx, sy);
					};
					return raw * 4.0f;
				}
			};
		}

		@Override
		public DensityFunction rewriteChildren(DfRewriteRule rule) {
			return this;
		}

		@Override
		public int domainAxes() {
			return DensityFunction.ALL_AXES;
		}

		@Override
		public MapCodec<? extends DensityFunction> codec() {
			return ShiftNoiseFunction.ShiftA.CODEC;
		}
	}

	/** 在此噪声高于 {@link #PATCH_THRESHOLD} 之处，底部过渡渐变为空气，基岩立方体向洞穴敞开。 */
	private static final double PATCH_THRESHOLD = 0.22;
	private static final double PATCH_FADE = 0.1;
	private static final int PATCH_OCTAVE = -7;
	/** 比此值窄的基岩面会得到更细的斑块，使小立方体也有一些各种斑块。 */
	private static final double PATCH_MIN_FACE_WIDTH = 256.0;
	/** 斑块中过渡渐变到的密度。正值为固体。 */
	private static final float PATCH_DENSITY = -0.4f;

	/**
	 * 底部过渡渐变到的密度。它是原版的固体常量，而在噪声的斑块中为 {@link #PATCH_DENSITY}。噪声在该位置下方
	 * 基岩立方体上的点处以立方体坐标读取，所以它在每个面上都相同，跨越对角线保持完整，且不随高度变化。
	 */
	public record CubeCoreFloorFunction(float solid, int centerY, int bedrockHalf) implements DensityFunction {
		@Override
		public DensitySampler compileSampler(CompileContext context) {
			Noise noise = NormalNoise.builder().setBaseOctave(PATCH_OCTAVE).setOctaveCount(3).build()
				.create(context.createRandom(Identifier.fromNamespaceAndPath("cubism", "core_patches")));
			float solid = this.solid;
			int cy = this.centerY;
			double half = this.bedrockHalf;
			double scale = Math.max(1.0, PATCH_MIN_FACE_WIDTH / (2.0 * half));
			return new DensitySampler() {
				@Override
				public void sampleVolume(SamplerContext ctx, DensityBuffer buffer, DensityVolume volume) {
					DensitySampler.sampleVolumeNaive(ctx, buffer, volume, this);
				}

				@Override
				public float sampleValue(SamplerContext ctx, int x, int y, int z) {
					int dy = y - cy;
					double k = scale * half / Math.max(1, Math.max(Math.abs(x), Math.max(Math.abs(dy), Math.abs(z))));
					float patch = Mth.clamp((float) ((noise.get(x * k, dy * k, z * k) - PATCH_THRESHOLD) / PATCH_FADE), 0.0f, 1.0f);
					return solid + patch * (PATCH_DENSITY - solid);
				}
			};
		}

		@Override
		public DensityFunction rewriteChildren(DfRewriteRule rule) {
			return this;
		}

		@Override
		public Interval range() {
			return Interval.of(Math.min(PATCH_DENSITY, this.solid), Math.max(PATCH_DENSITY, this.solid));
		}

		@Override
		public int domainAxes() {
			return DensityFunction.ALL_AXES;
		}

		@Override
		public MapCodec<ConstantFunction> codec() {
			return ConstantFunction.CODEC;
		}
	}

	public record CubeRadialGradientFunction(
		int fromCoordinate,
		int toCoordinate,
		float fromValue,
		float toValue,
		int centerY,
		int radiusBlocks,
		int surfaceY,
		int innerBedrockRadius,
		int deepslateDepth,
		int rounding,
		boolean squareFloor,
		Interval range
	) implements DensityFunction {
		@Override
		public DensitySampler compileSampler(CompileContext context) {
			int fromC = this.fromCoordinate;
			float invSpan = 1.0f / (float) (this.toCoordinate - this.fromCoordinate);
			float fromV = this.fromValue;
			float deltaV = this.toValue - this.fromValue;
			int cy = this.centerY;
			int r = this.radiusBlocks;
			int innerR = this.innerBedrockRadius;
			int rounding = this.rounding;
			boolean squareFloor = this.squareFloor;
			float surface = this.surfaceY;
			int core = r - innerR;
			int deepslate = this.deepslateDepth;

			return new DensitySampler() {
				@Override
				public void sampleVolume(SamplerContext ctx, DensityBuffer buffer, DensityVolume volume) {
					DensitySampler.sampleVolumeNaive(ctx, buffer, volume, this);
				}

				@Override
				public float sampleValue(SamplerContext ctx, int x, int y, int z) {
					float height = (float) (squareFloor ? squareCubeDistance(x, y - cy, z, r) : CubePlanetMath.roundedCubeDistance(x, y - cy, z, r, rounding));
					// 直到内层基岩的地壳逐层占用地表以下 128 个原版高度。
					float vanillaY = height >= 0.0f ? surface + height
						: height <= -core ? surface - 128.0f
						: surface - CubePlanetMath.vanillaDepth(-height, deepslate, core);

					float t = Mth.clamp((vanillaY - fromC) * invSpan, 0.0f, 1.0f);
					return fromV + t * deltaV;
				}
			};
		}

		@Override
		public DensityFunction rewriteChildren(DfRewriteRule rule) {
			return this;
		}

		@Override
		public int domainAxes() {
			return DensityFunction.ALL_AXES;
		}

		@Override
		public MapCodec<? extends DensityFunction> codec() {
			return GradientFunction.CODEC;
		}
	}
}
