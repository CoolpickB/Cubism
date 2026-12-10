package dev.cubism.mixin.worldgen;

import com.google.common.base.Suppliers;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.cubism.CubismMod;
import dev.cubism.core.CoreCavern;
import dev.cubism.worldgen.CubeSettings;
import dev.cubism.worldgen.FlatLayers;
import dev.cubism.worldgen.PlanetMap;
import dev.cubism.worldgen.structure.SeamFold;
import dev.cubism.cube.CubePlanetMath;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.SpawnTargetPoint;
import net.minecraft.world.level.levelgen.synth.SimplexNoise;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.densityfunction.DensitySamplerSet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.server.level.WorldGenRegion;
import org.apache.commons.lang3.mutable.MutableObject;
import org.jspecify.annotations.Nullable;

import java.util.EnumSet;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.levelgen.blending.Blender;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * 在楔形之外，面区域首先用真实的立方体地形填充，这样楔形壁附近的表面规则、含水层和
 * 雕刻器看到的相邻方块与立方体中相同。地形步骤完成后，该空间会被
 * 清空，因为它属于其他面。
 */
@Mixin(NoiseBasedChunkGenerator.class)
public abstract class NoiseBasedChunkGeneratorMixin implements CubeSettings.Holder {
	@Shadow
	@Final
	@Mutable
	public static MapCodec<NoiseBasedChunkGenerator> CODEC;

	@Unique
	private @Nullable CubeSettings cubism$settings;

	@Unique
	private volatile @Nullable SeamLayout cubism$layout;

	/** 主世界立方体的噪声列，在深核心下方会降低；为 null 时重新计算。 */
	@Unique
	private volatile @Nullable NoiseSettings cubism$column;

	@Unique
	private static final int SEA_BARRIER_RANGE = 24;

	@Unique
	private static final int SEA_SURFACE_DEPTH = 8;

	/** 含水层单元格沿面方向的宽度。 */
	@Unique
	private static final int AQUIFER_CELL_WIDTH = 16;

	/**
	 * 原版编解码器，并带有作为可选字段的立方体设置。区块生成器注册表在类初始化之后
	 * 从该字段获取编解码器，因此注册表得到的是这一个。
	 */
	@Inject(method = "<clinit>", at = @At("TAIL"))
	private static void cubism$codecWithSettings(CallbackInfo ci) {
		CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
			BiomeSource.CODEC.fieldOf("biome_source").forGetter(ChunkGenerator::getBiomeSource),
			NoiseGeneratorSettings.CODEC.fieldOf("settings").forGetter(NoiseBasedChunkGenerator::generatorSettings),
			CubeSettings.CODEC.optionalFieldOf("cubism").forGetter(g -> Optional.ofNullable(((CubeSettings.Holder) (Object) g).cubism$settings()))
		).apply(i, i.stable((biomes, settings, cube) -> {
			NoiseBasedChunkGenerator generator = new NoiseBasedChunkGenerator(biomes, settings);
			((CubeSettings.Holder) (Object) generator).cubism$setSettings(cube.orElse(null));
			return generator;
		})));
	}

	@Override
	public @Nullable CubeSettings cubism$settings() {
		return this.cubism$settings;
	}

	@Override
	public void cubism$setSettings(@Nullable CubeSettings settings) {
		this.cubism$settings = settings;
		this.cubism$column = null;
	}

	/**
	 * 在比默认列更深的核心下方，地形噪声从世界列的最低处开始，该列由其层的
	 * 维度类型设定。立方体保留其噪声设置，本模组据此识别立方体。
	 */
	@ModifyExpressionValue(
		method = {"iterateNoiseColumn", "buildTerrain", "getGenDepth", "getMinY"},
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/NoiseGeneratorSettings;noiseSettings()Lnet/minecraft/world/level/levelgen/NoiseSettings;")
	)
	private NoiseSettings cubism$deepColumn(NoiseSettings original) {
		NoiseSettings column = this.cubism$column;
		if (column == null) {
			CubeSettings settings = this.cubism$settings;
			int minY = settings == null || !((NoiseBasedChunkGenerator) (Object) this).generatorSettings().is(CubismMod.SEAM_SETTINGS)
				? original.minY()
				: Math.min(original.minY(), settings.columnMinY());
			column = minY == original.minY() ? original : NoiseSettings.create(minY, original.height() + original.minY() - minY);
			this.cubism$column = column;
		}
		return column;
	}

	/** 区块从其 {@link SeamLayout#generationFloor} 开始填充地形。其下方的噪声是白费的工作。 */
	@ModifyExpressionValue(
		method = "buildTerrain",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/NoiseSettings;clampToHeightAccessor(Lnet/minecraft/world/level/LevelHeightAccessor;)Lnet/minecraft/world/level/levelgen/NoiseSettings;")
	)
	private NoiseSettings cubism$fromWedgeFloor(NoiseSettings column, @Local(argsOnly = true) ChunkAccess chunk) {
		SeamLayout layout = SeamLayout.of((NoiseBasedChunkGenerator) (Object) this);
		int minY = layout == null ? Integer.MIN_VALUE : layout.generationFloor(chunk.getPos());
		if (minY <= column.minY()) {
			return column;
		}
		return new NoiseSettings(minY, Math.max(0, column.minY() + column.height() - minY));
	}

	/**
	 * 洞穴使用地形步骤的含水层进行雕刻，该含水层只包含列中由
	 * {@link #cubism$fromWedgeFloor} 填充的部分。其下方的洞穴会读到含水层之外，而那部分无论如何都会被清空。
	 */
	@WrapOperation(
		method = "applyCarvingMask",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/CarvingMask;visit(Lnet/minecraft/world/level/chunk/CarvingMask$Visitor;)V")
	)
	private void cubism$noCaveUnderColumn(
		CarvingMask mask, CarvingMask.Visitor visitor, Operation<Void> original, @Local(argsOnly = true) NoiseChunk noiseChunk
	) {
		int minY = noiseChunk.volume().minBlockY();
		original.call(mask, (CarvingMask.Visitor) (x, z, bottomY, topY) -> {
			if (topY >= minY) {
				visitor.visitColumn(x, z, Math.max(bottomY, minY), topY);
			}
		});
	}

	@Override
	public @Nullable SeamLayout cubism$layout() {
		return this.cubism$layout;
	}

	@Override
	public void cubism$setLayout(@Nullable SeamLayout layout) {
		this.cubism$layout = layout;
	}

	@Shadow
	@Final
	@Mutable
	private Supplier<Aquifer.FluidPicker> globalFluidPicker;

	/**
	 * 原版海洋在每个面的坐标系中是平的。在棱旁边，圆角化的地面沉到海面之下，平坦的海洋
	 * 在对角线处止于一堵水墙。在接缝世界中，一列的海平面跟随圆角化的立方体。
	 * 设置和布局只有在第一个区块生成时才知道，因此在那时做出选择。
	 * <p>
	 * 原版把存储 Y -54 以下的一切都灌满熔岩，但立方体的整个地壳都在基岩之上，因此
	 * 那将是整个深层。在主世界中，熔岩只作为基岩立方体之上的海存在，远离其棱。
	 * 在其他地方，深层采用海洋的水规则，如同原版中 -54 以上的洞穴。该规则读取立方体
	 * 坐标，因此两个面都能看到的位置从两者得到相同的结果。
	 */
	@Inject(method = "<init>", at = @At("TAIL"))
	private void cubism$roundedSea(CallbackInfo ci) {
		Supplier<Aquifer.FluidPicker> vanilla = this.globalFluidPicker;
		this.globalFluidPicker = Suppliers.memoize(() -> {
			Aquifer.FluidPicker picker = vanilla.get();
			NoiseBasedChunkGenerator generator = (NoiseBasedChunkGenerator) (Object) this;
			SeamLayout layout = SeamLayout.of(generator);
			if (layout == null) {
				return picker;
			}
			int seaLevel = generator.generatorSettings().value().seaLevel();
			BlockState fluid = generator.generatorSettings().value().defaultFluid();
			return (x, y, z) -> {
				Aquifer.FluidStatus status = picker.computeFluid(x, y, z);
				if (status.fluidType().is(Blocks.LAVA)) {
					if (layout.nether) {
						return status;
					}
					if (cubism$inLavaSea(layout, x, y, z)) {
						return new Aquifer.FluidStatus(layout.centerY + layout.innerBedrockRadius + CoreCavern.BEDROCK_TOP + CoreCavern.LAVA_SEA_HEIGHT + 1, status.fluidType());
					}
				}
				return new Aquifer.FluidStatus(layout.seaLevelAt(x, z, seaLevel), fluid);
			};
		});
	}

	/** 熔岩海的边缘沿面方向向内外游移的幅度。 */
	@Unique
	private static final float LAVA_SHORE_WOBBLE = 12.0F;

	/** 岸线摆动每一周期沿面方向的方块数。 */
	@Unique
	private static final float LAVA_SHORE_WAVELENGTH = 96.0F;

	/** 熔岩下方的岸坡在这么多格内从底面爬升到熔岩之上。 */
	@Unique
	private static final float LAVA_SHORE_RAMP_IN = 16.0F;

	/** 越过岸线后，岸坡在这么多格内再次降到底面，在立方体的棱之前结束。 */
	@Unique
	private static final float LAVA_SHORE_RAMP_OUT = 20.0F;

	@Unique
	private static final SimplexNoise LAVA_SHORE_NOISE = new SimplexNoise(RandomSource.create(0x1A7A5EAL));

	/**
	 * 对于位于基岩立方体的面之上、高度不超过 {@link CoreCavern#LAVA_SEA_HEIGHT} 且在岸线之内的
	 * 存储坐标所对应的立方体坐标，返回 true，见 {@link #cubism$pastShore}。
	 */
	@Unique
	private static boolean cubism$inLavaSea(SeamLayout layout, int x, int y, int z) {
		int[] cube = new int[3];
		layout.toCube(layout.faceIndexAt(x), x, y, z, cube);
		int half = layout.innerBedrockRadius + CoreCavern.BEDROCK_TOP;
		return cubism$top(cube, layout.centerY) - half <= CoreCavern.LAVA_SEA_HEIGHT && cubism$pastShore(cube, layout.centerY, half) <= 0.0F;
	}

	/** 立方体坐标沿其最大轴到中心的距离。 */
	@Unique
	private static int cubism$top(int[] cube, int centerY) {
		return Math.max(Math.abs(cube[0]), Math.max(Math.abs(cube[1] - centerY), Math.abs(cube[2])));
	}

	/**
	 * 立方体坐标越过熔岩海岸线多远，朝向基岩立方体的面的最近一条棱。最近的棱位于
	 * 两个非面轴的立方体轴中较大的那一个方向上。岸线位于距棱约
	 * {@link CoreCavern#LAVA_SEA_EDGE_MARGIN} 的内侧并会游移，这样它不会作为直线横穿
	 * 大型立方体的开阔洞穴。摆动读取基岩立方体上的位置，因此看到同一位置的两个面
	 * 结果一致，且底面以上的高度不会使岸线倾斜。
	 */
	@Unique
	private static float cubism$pastShore(int[] cube, int centerY, int half) {
		int a = Math.abs(cube[0]);
		int b = Math.abs(cube[1] - centerY);
		int c = Math.abs(cube[2]);
		int top = Math.max(a, Math.max(b, c));
		int across = a + b + c - top - Math.min(a, Math.min(b, c));
		double k = (double) half / Math.max(1, top) / LAVA_SHORE_WAVELENGTH;
		float wobble = LAVA_SHORE_NOISE.get(cube[0] * k, (cube[1] - centerY) * k, cube[2] * k) * LAVA_SHORE_WOBBLE;
		return across - (half - CoreCavern.LAVA_SEA_EDGE_MARGIN) + wobble;
	}

	/**
	 * 熔岩海按每个含水层单元格决定一次，因此它在其边缘附近止于单元格线，形成前方没有岸坡的
	 * 笔直熔岩墙。现在一道石质岸坡在熔岩下方升起，在岸线处高出熔岩表面，
	 * 并在其后再次下降，那里开阔的洞穴延伸到核心的底面。单元格中越过
	 * 岸线的熔岩变为空气。对岸坡返回 null，对被切掉的熔岩返回空气，否则返回含水层的状态。
	 */
	@Unique
	private static @Nullable BlockState cubism$lavaShore(SeamLayout layout, int x, int y, int z, @Nullable BlockState state) {
		int half = layout.innerBedrockRadius + CoreCavern.BEDROCK_TOP;
		// 存储坐标系的面轴是 Y，因此高于此值的方块在每个坐标系中都位于该带之上。
		if (y - layout.centerY > half + CoreCavern.LAVA_SEA_HEIGHT + 1 || half <= CoreCavern.LAVA_SEA_EDGE_MARGIN) {
			return state;
		}
		int[] cube = new int[3];
		layout.toCube(layout.faceIndexAt(x), x, y, z, cube);
		int height = cubism$top(cube, layout.centerY) - half;
		if (height < 1 || height > CoreCavern.LAVA_SEA_HEIGHT + 1) {
			return state;
		}
		float past = cubism$pastShore(cube, layout.centerY, half);
		float crest = CoreCavern.LAVA_SEA_HEIGHT + 1;
		float bank = past <= 0.0F ? crest * (1.0F + past / LAVA_SHORE_RAMP_IN) : crest * (1.0F - past / LAVA_SHORE_RAMP_OUT);
		if (height <= bank) {
			return null;
		}
		return past > 0.0F && state != null && state.is(Blocks.LAVA) ? Blocks.AIR.defaultBlockState() : state;
	}

	/**
	 * 在海洋越过圆角棱弯折的地方，其水位逐列下降，但含水层按每个含水层单元格取一次
	 * 水位。于是海面在每个单元格上都是平的，单元格之间出现水的悬崖和空气囊，
	 * 寒冷海洋的冰把它们显示为破碎的台阶。它还会在一个单元格的水与下一个单元格的空气之间
	 * 建起石质屏障，在开阔海面中形成一道脊。在圆角带中，海面附近的开阔空间
	 * 采用其自身所在列的海洋。海洋附近的屏障在距该带向内至多一个含水层单元格的范围内也变为海水：
	 * 中心越过棱的单元格没有海洋，而在圆角较小时其屏障立在面上、在带之前，
	 * 成为沿对角线的条状陆地。
	 */
	@WrapOperation(
		method = "doFill",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/Aquifer;computeSubstance(IIID)Lnet/minecraft/world/level/block/state/BlockState;")
	)
	private @Nullable BlockState cubism$seaInsteadOfBarrier(Aquifer aquifer, int x, int y, int z, double density, Operation<BlockState> original) {
		BlockState state = original.call(aquifer, x, y, z, density);
		if (density > 0.0) {
			return state;
		}
		NoiseBasedChunkGenerator generator = (NoiseBasedChunkGenerator) (Object) this;
		SeamLayout layout = SeamLayout.of(generator);
		if (layout == null) {
			return state;
		}
		if (!layout.nether) {
			BlockState shore = cubism$lavaShore(layout, x, y, z, state);
			if (shore != state) {
				return shore;
			}
		}
		if (state != null && state.is(Blocks.LAVA)) {
			return state;
		}
		if (state == null) {
			if (!layout.nearEdge(x, z, layout.edgeRounding() + AQUIFER_CELL_WIDTH)) {
				return state;
			}
			Aquifer.FluidStatus sea = this.globalFluidPicker.get().computeFluid(x, y, z);
			return Math.abs(y - sea.fluidLevel()) <= SEA_BARRIER_RANGE ? sea.at(y) : state;
		}
		// 棱处的含水层单元格从该带向内延伸一个单元格，其较低的水位曾在那里的海面下留下空气。
		if (!layout.nearEdge(x, z, layout.edgeRounding() + AQUIFER_CELL_WIDTH)) {
			return state;
		}
		Aquifer.FluidStatus sea = this.globalFluidPicker.get().computeFluid(x, y, z);
		// 在平坦海平面之上且深于表层的地方，含水层保留其自身的水和干燥洞穴。
		return y >= sea.fluidLevel() - SEA_SURFACE_DEPTH && y < generator.generatorSettings().value().seaLevel() ? sea.at(y) : state;
	}

	/**
	 * 原版会从原点起最远搜索 2048 格寻找陆地，这会进入其他面区域以及楔形之间的
	 * 空间。这里的搜索保持在出生面中心附近，远离各棱的山脉边缘。
	 * 适宜度采用原版的。
	 */
	@WrapOperation(
		method = "getOrigin",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/NoiseSpawnFinder;findSpawnPosition(Ljava/util/List;Lnet/minecraft/world/level/levelgen/densityfunction/DensitySamplerSet;)Lnet/minecraft/core/BlockPos;")
	)
	private BlockPos cubism$spawnOnTopFace(List<SpawnTargetPoint> targets, DensitySamplerSet samplers, Operation<BlockPos> original) {
		SeamLayout layout = SeamLayout.of((NoiseBasedChunkGenerator) (Object) this);
		if (layout == null) {
			return original.call(targets, samplers);
		}
		// 超过 Huge 时，搜索保持在面中心附近：Planetary 面有十亿个候选列。
		int limit = Math.min(layout.radius / 2, 1024);
		int offset = layout.offsetX(CubeSettings.of((ChunkGenerator) (Object) this).spawnFaceIndex());
		BlockPos best = new BlockPos(offset, 0, 0);
		long bestFitness = Long.MAX_VALUE;
		for (int x = -limit; x <= limit; x += 16) {
			for (int z = -limit; z <= limit; z += 16) {
				long fitness = Long.MAX_VALUE;
				for (SpawnTargetPoint target : targets) {
					fitness = Math.min(fitness, target.sampleFitness(samplers, offset + x, 0, z));
				}
				fitness = fitness * 2048L * 2048L + (long) x * x + (long) z * z;
				if (fitness < bestFitness) {
					bestFitness = fitness;
					best = new BlockPos(offset + x, 0, z);
				}
			}
		}
		return best;
	}

	/**
	 * 结构从地形密度的这一列获取高度，这发生在楔形之外的空间被清空之前。在棱之外，
	 * 该空间容纳的是下一个面，它像一堵墙一样立到立方体顶部，放在上面的村庄
	 * 会漂浮在那个面的天空中。该列在那里读取为空气，与生成的区块一致。
	 */
	@WrapOperation(
		method = "iterateNoiseColumn",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/Aquifer;computeSubstance(IIID)Lnet/minecraft/world/level/block/state/BlockState;")
	)
	private @Nullable BlockState cubism$airOutsideWedge(Aquifer aquifer, int x, int y, int z, double density, Operation<BlockState> original) {
		SeamLayout layout = SeamLayout.of((NoiseBasedChunkGenerator) (Object) this);
		if (layout != null && !layout.insideWedge(x, y, z)) {
			return Blocks.AIR.defaultBlockState();
		}
		return original.call(aquifer, x, y, z, density);
	}

	/**
	 * 结构在其所在面的平面上布局，棱之外的平面部分折叠到相邻面上
	 * （见 {@link SeamFold}）。该部分的地面是相邻面在折叠后列上的地面。
	 */
	@WrapMethod(method = "iterateNoiseColumn")
	private OptionalInt cubism$foldedColumn(
		LevelHeightAccessor heights, RandomState randomState, int x, int z, @Nullable MutableObject<NoiseColumn> column,
		@Nullable Predicate<BlockState> tester, Operation<OptionalInt> original
	) {
		SeamLayout layout = SeamLayout.of((NoiseBasedChunkGenerator) (Object) this);
		if (layout != null && !PlanetMap.SAMPLING.get()) {
			SeamFold.Fold fold = layout.foldOfColumn(x, z);
			if (fold != null) {
				return original.call(heights, randomState, fold.x(x, z), fold.z(x, z), column, tester);
			}
		}
		return original.call(heights, randomState, x, z, column, tester);
	}

	/** 太空以及每个面区域之外的区块没有地形，见 {@code SpaceChunksMixin}。 */
	@Inject(method = "buildTerrain", at = @At("HEAD"), cancellable = true)
	private void cubism$noTerrainInEmptyChunks(
		ChunkAccess chunk, Blender blender, RandomState randomState, StructureManager structureManager, BiomeManager biomeManager,
		@Nullable WorldGenRegion carverRegion, Set<Holder<Biome>> possibleBiomes, CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir
	) {
		SeamLayout layout = SeamLayout.of((NoiseBasedChunkGenerator) (Object) this);
		if (layout != null && layout.emptyChunk(chunk.getPos())) {
			cir.setReturnValue(CompletableFuture.completedFuture(chunk));
		}
	}

	@Inject(method = "spawnOriginalMobs", at = @At("HEAD"), cancellable = true)
	private void cubism$noMobsInEmptyChunks(WorldGenRegion region, CallbackInfo ci) {
		SeamLayout layout = SeamLayout.of((NoiseBasedChunkGenerator) (Object) this);
		if (layout != null && layout.emptyChunk(region.getCenter())) {
			ci.cancel();
		}
	}

	@ModifyReturnValue(method = "buildTerrain", at = @At("RETURN"))
	private CompletableFuture<ChunkAccess> cubism$clearOutsideWedge(CompletableFuture<ChunkAccess> future) {
		SeamLayout layout = SeamLayout.of((NoiseBasedChunkGenerator) (Object) this);
		if (layout == null) {
			return future;
		}
		return future.thenApply(chunk -> {
			if (layout.flat() != null) {
				fillFlat(chunk, layout, layout.flat());
			}
			clearOutsideWedge(chunk, layout);
			return chunk;
		});
	}

	/** 平坦立方体跳过表面规则和洞穴：{@link #fillFlat} 会设置每个方块。 */
	@Inject(method = {"buildSurface", "generateCarvers"}, at = @At("HEAD"), cancellable = true)
	private void cubism$flatSkips(CallbackInfo ci) {
		SeamLayout layout = SeamLayout.of((NoiseBasedChunkGenerator) (Object) this);
		if (layout != null && layout.flat() != null) {
			ci.cancel();
		}
	}

	/** 按深度设置平坦立方体的每个方块，这也会移除含水层放在地面之上的水。 */
	private static void fillFlat(ChunkAccess chunk, SeamLayout layout, FlatLayers flat) {
		int minX = chunk.getPos().getMinBlockX();
		int minZ = chunk.getPos().getMinBlockZ();
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				if (!layout.inRegion(minX + x, minZ + z)) {
					continue;
				}
				for (int y = chunk.getMinY(); y < chunk.getMaxY(); y++) {
					BlockState state = flat.at(layout.depthAt(minX + x, y, minZ + z), layout.deepslateDepth, layout.coreDepth - CoreCavern.BEDROCK_TOP);
					LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(y));
					if (section.getBlockState(x, y & 15, z) != state) {
						section.setBlockState(x, y & 15, z, state, false);
					}
				}
			}
		}
		EnumSet<Heightmap.Types> types = EnumSet.noneOf(Heightmap.Types.class);
		for (var entry : chunk.getHeightmaps()) {
			types.add(entry.getKey());
			chunk.setHeightmap(entry.getKey(), new long[entry.getValue().getRawData().length]);
		}
		Heightmap.primeHeightmaps(chunk, types);
	}

	/**
	 * 列中位于其楔形之内的最低存储 Y，否则为区块顶部。楔形向上变宽，因此一列在某个高度
	 * 以下位于楔形之外，在其以上位于楔形之内。该高度约等于到面中线的距离，
	 * 对角线上的平局由楔形测试裁决。
	 */
	private static int wedgeBottom(ChunkAccess chunk, SeamLayout layout, int x, int z) {
		if (!layout.inRegion(x, z)) {
			return chunk.getMaxY() + 1;
		}
		int across = Math.max(Math.abs(x - layout.offsetX(layout.faceIndexAt(x))), Math.abs(z));
		int y = Math.clamp(layout.centerY + across, chunk.getMinY(), chunk.getMaxY() + 1);
		while (y > chunk.getMinY() && layout.insideWedge(x, y - 1, z)) {
			y--;
		}
		while (y <= chunk.getMaxY() && !layout.insideWedge(x, y, z)) {
			y++;
		}
		return y;
	}

	private static void clearOutsideWedge(ChunkAccess chunk, SeamLayout layout) {
		BlockState air = Blocks.AIR.defaultBlockState();
		int minX = chunk.getPos().getMinBlockX();
		int minZ = chunk.getPos().getMinBlockZ();
		boolean changed = false;
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				int wedgeBottom = wedgeBottom(chunk, layout, minX + x, minZ + z);
				for (int y = chunk.getMinY(); y < wedgeBottom; y++) {
					LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(y));
					if (section.hasOnlyAir()) {
						y |= 15;
						continue;
					}
					if (!section.getBlockState(x, y & 15, z).isAir()) {
						section.setBlockState(x, y & 15, z, air, false);
						changed = true;
					}
				}
			}
		}
		if (changed) {
			EnumSet<Heightmap.Types> types = EnumSet.noneOf(Heightmap.Types.class);
			for (var entry : chunk.getHeightmaps()) {
				types.add(entry.getKey());
				chunk.setHeightmap(entry.getKey(), new long[entry.getValue().getRawData().length]);
			}
			Heightmap.primeHeightmaps(chunk, types);
		}
	}
}
