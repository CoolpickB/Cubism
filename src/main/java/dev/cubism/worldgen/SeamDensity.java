package dev.cubism.worldgen;

import dev.cubism.cube.SeamLayout;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.Direction;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.generator.DistanceToPointFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.EndIslandFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.GradientFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.NoiseFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.ShiftNoiseFunction;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * 让密度函数在存储坐标中工作。{@link CubeDensityFunctions} 的立方体改写先运行。然后每个读取坐标的节点（噪声和梯度）
 * 都获得 {@link SeamLayout} 的存储到立方体的重映射。其他所有节点保持在存储坐标中，所以插值单元、顶面搜索和结构地形
 * 适配都在直立的面坐标系中工作，与原版世界中相同。
 */
public final class SeamDensity {
	private final SeamLayout layout;
	private final DfRewriteRule cubeRule;
	private final Map<DensityFunction, DensityFunction> memo = new IdentityHashMap<>();
	private final DfRewriteRule remapRule = new DfRewriteRule() {
		@Override
		public DensityFunction rewrite(DensityFunction fn) {
			DensityFunction cached = SeamDensity.this.memo.get(fn);
			if (cached != null) {
				return cached;
			}
			DensityFunction result;
			// 地形噪声沿其 Y 轴以相隔 8 个方块的台阶取值，原版将其隐藏在单元的各层之间。若以立方体坐标读取，
			// 该轴沿四个侧面的地面延伸，每个台阶都会显示为横贯地形的条带。顶面在其坐标系中读到的值与在立方体坐标系中相同。
			if (fn instanceof BlendedNoise || stretchedNoise(fn)) {
				result = new FaceBlend(fn, SeamDensity.this.layout);
			} else {
				result = readsCoordinates(fn) ? new ToCube(fn, SeamDensity.this.layout) : fn.rewriteChildren(this);
			}
			SeamDensity.this.memo.put(fn, result);
			return result;
		}
	};

	public SeamDensity(SeamLayout layout) {
		this.layout = layout;
		// 下界的底面在最小尺寸下是一个 128 方块宽的立方体，而原版的气候在数百个方块的范围内变化：
		// 若在底面读取，六个面都只得到一两种生物群系。在洞穴半高处，立方体的一个方块对应气候地图的一个方块，
		// 与原版一样。
		int surfaceNoiseRadius = layout.nether ? layout.radius + layout.openHeight / 2 : layout.radius;
		this.cubeRule = CubeDensityFunctions.cubeRule(
			layout.centerY, layout.radius, surfaceNoiseRadius, layout.surfaceY, layout.innerBedrockRadius, layout.deepslateDepth, layout.edgeRounding(),
			layout.land(), layout.nether
		);
	}

	public synchronized DensityFunction rewrite(DensityFunction fn) {
		return this.remapRule.rewrite(this.cubeRule.rewrite(fn));
	}

	/**
	 * 沿 Y 拉伸的三维噪声，例如洞穴、含水层和矿脉的噪声。若以立方体坐标读取，其 Y 轴在四个侧面上是水平的，在底面上
	 * 是倒置的，所以洞穴会沿行星的上方而不是面的上方延伸。它需要面坐标系，如 {@link FaceBlend} 所提供的。
	 * 各方向缩放相同的噪声没有方向性，而偏移会读取位置的噪声不由此规则重映射。
	 */
	private static boolean stretchedNoise(DensityFunction fn) {
		return fn instanceof NoiseFunction noise
			&& noise.yScale() != 0.0
			&& noise.yScale() != noise.xzScale()
			&& noise.shiftX().domainAxes() == DensityFunction.NO_AXES
			&& noise.shiftY().domainAxes() == DensityFunction.NO_AXES
			&& noise.shiftZ().domainAxes() == DensityFunction.NO_AXES;
	}

	/** 直接采样其位置的节点。它们的子节点获得同一个已重映射的位置。 */
	private static boolean readsCoordinates(DensityFunction fn) {
		return fn instanceof NoiseFunction
			|| fn instanceof ShiftNoiseFunction
			|| fn instanceof GradientFunction
			|| fn instanceof EndIslandFunction
			|| fn instanceof DistanceToPointFunction
			|| fn instanceof BlendedNoise
			|| fn instanceof CubeDensityFunctions.CubeSurfaceNoiseFunction
			|| fn instanceof CubeDensityFunctions.CubeShiftNoiseFunction
			|| fn instanceof CubeDensityFunctions.CubeRadialGradientFunction
			|| fn instanceof CubeDensityFunctions.CubeCoreFloorFunction;
	}

	record ToCube(DensityFunction input, SeamLayout layout) implements DensityFunction {
		@Override
		public DensitySampler compileSampler(CompileContext context) {
			return new Sampler(this.input.compileSampler(context), this.layout);
		}

		@Override
		public DensityFunction rewriteChildren(DfRewriteRule rule) {
			DensityFunction input = rule.rewrite(this.input);
			return input == this.input ? this : new ToCube(input, this.layout);
		}

		@Override
		public Interval range() {
			return this.input.range();
		}

		@Override
		public int domainAxes() {
			return DensityFunction.ALL_AXES;
		}

		@Override
		public MapCodec<? extends DensityFunction> codec() {
			return this.input.codec();
		}
	}

	/**
	 * 在每个面的存储坐标系中读取的拉伸三维噪声或地形噪声，其竖直轴即面的上方。在立方体坐标中，噪声沿立方体 Y 轴拉伸，
	 * 而该轴在四个面上是水平的。在对角线的 {@link #BLEND} 范围内，两侧面的噪声会混合，使地形跨越棱延续。
	 */
	record FaceBlend(DensityFunction input, SeamLayout layout) implements DensityFunction {
		/** 当立方体坐标的一条轴比次大的轴大出此值时，混合结束。 */
		static final int BLEND = 16;

		@Override
		public DensitySampler compileSampler(CompileContext context) {
			return new FaceBlendSampler(this.input.compileSampler(context), this.layout);
		}

		@Override
		public DensityFunction rewriteChildren(DfRewriteRule rule) {
			DensityFunction input = rule.rewrite(this.input);
			return input == this.input ? this : new FaceBlend(input, this.layout);
		}

		@Override
		public Interval range() {
			return this.input.range();
		}

		@Override
		public int domainAxes() {
			return DensityFunction.ALL_AXES;
		}

		@Override
		public MapCodec<? extends DensityFunction> codec() {
			return this.input.codec();
		}
	}

	private record FaceBlendSampler(DensitySampler input, SeamLayout layout) implements DensitySampler {
		@Override
		public float sampleValue(SamplerContext context, int x, int y, int z) {
			int[] cube = new int[3];
			this.layout.toCube(this.layout.faceIndexAt(x), x, y, z, cube);
			int[] relative = {cube[0], cube[1] - this.layout.centerY, cube[2]};
			int largest = Math.max(Math.abs(relative[0]), Math.max(Math.abs(relative[1]), Math.abs(relative[2])));
			int[] storage = new int[3];
			float sum = 0.0F;
			int weights = 0;
			for (int axis = 0; axis < 3; axis++) {
				int weight = FaceBlend.BLEND - (largest - Math.abs(relative[axis]));
				if (weight <= 0) {
					continue;
				}
				Direction face = Direction.fromAxisAndDirection(
					Direction.Axis.VALUES[axis], relative[axis] >= 0 ? Direction.AxisDirection.POSITIVE : Direction.AxisDirection.NEGATIVE
				);
				this.layout.toStorage(SeamLayout.indexOf(face), cube[0], cube[1], cube[2], storage);
				sum += weight * this.input.sampleValue(context, storage[0], storage[1], storage[2]);
				weights += weight;
			}
			return sum / weights;
		}

		/** 某个面中远离所有对角线的体积只读取其自身面的噪声，一次调用完成。 */
		@Override
		public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
			int face = this.layout.faceIndexAt(volume.minBlockX());
			int offset = this.layout.offsetX(face);
			int across = Math.max(
				Math.max(Math.abs(volume.minBlockX() - offset), Math.abs(volume.maxBlockX() - offset)),
				Math.max(Math.abs(volume.minBlockZ()), Math.abs(volume.maxBlockZ()))
			);
			if (face == this.layout.faceIndexAt(volume.maxBlockX()) && volume.minBlockY() - this.layout.centerY - across >= FaceBlend.BLEND) {
				this.input.sampleVolume(context, output, volume);
			} else {
				DensitySampler.sampleVolumeNaive(context, output, volume, this);
			}
		}
	}

	private record Sampler(DensitySampler input, SeamLayout layout) implements DensitySampler {
		@Override
		public float sampleValue(SamplerContext context, int x, int y, int z) {
			int[] cube = new int[3];
			this.layout.toCube(this.layout.faceIndexAt(x), x, y, z, cube);
			return this.input.sampleValue(context, cube[0], cube[1], cube[2]);
		}

		/**
		 * 面旋转只对轴进行置换和取反，所以存储体积是一个轴对齐的立方体体积。在一次调用中采样该体积，以保留输入的快速
		 * 体积路径，然后重新排列结果。
		 */
		@Override
		public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
			int face = this.layout.faceIndexAt(volume.minBlockX());
			if (face != this.layout.faceIndexAt(volume.maxBlockX())) {
				DensitySampler.sampleVolumeNaive(context, output, volume, this);
				return;
			}

			int[] m = this.layout.rotation(face);
			int[] size = {volume.sizeX(), volume.sizeY(), volume.sizeZ()};
			int[] step = {volume.stepBlockX(), volume.stepBlockY(), volume.stepBlockZ()};
			int[] cubeMin = new int[3];
			this.layout.toCube(face, volume.minBlockX(), volume.minBlockY(), volume.minBlockZ(), cubeMin);
			// 对存储轴 a：它映射到的立方体轴，以及该映射的符号。
			int[] axisOf = new int[3];
			int[] signOf = new int[3];
			int[] cubeSize = new int[3];
			int[] cubeStep = new int[3];
			for (int a = 0; a < 3; a++) {
				for (int b = 0; b < 3; b++) {
					if (m[b * 3 + a] != 0) {
						axisOf[a] = b;
						signOf[a] = m[b * 3 + a];
					}
				}
				int b = axisOf[a];
				cubeSize[b] = size[a];
				cubeStep[b] = step[a];
				if (signOf[a] < 0) {
					cubeMin[b] -= (size[a] - 1) * step[a];
				}
			}

			DensityVolume cubeVolume = new DensityVolume(
				cubeSize[0], cubeSize[1], cubeSize[2], cubeMin[0], cubeMin[1], cubeMin[2], cubeStep[0], cubeStep[1], cubeStep[2]
			);
			try (ScopedDensityBuffer cubeBuffer = context.acquireBuffer(cubeVolume)) {
				this.input.sampleVolume(context, cubeBuffer, cubeVolume);
				int[] index = new int[3];
				int[] cubeIndex = new int[3];
				for (index[2] = 0; index[2] < size[2]; index[2]++) {
					for (index[0] = 0; index[0] < size[0]; index[0]++) {
						for (index[1] = 0; index[1] < size[1]; index[1]++) {
							for (int a = 0; a < 3; a++) {
								cubeIndex[axisOf[a]] = signOf[a] > 0 ? index[a] : size[a] - 1 - index[a];
							}
							output.set(
								volume.indexUnchecked(index[0], index[1], index[2]),
								cubeBuffer.get(cubeVolume.indexUnchecked(cubeIndex[0], cubeIndex[1], cubeIndex[2]))
							);
						}
					}
				}
			}
		}
	}
}
