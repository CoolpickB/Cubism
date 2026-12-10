package dev.cubism.mixin.structure;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.core.CoreCavern;
import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.VanillaHeights;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import net.minecraft.world.level.levelgen.structure.pools.DimensionPadding;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.pools.alias.PoolAliasLookup;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 投影到高度图的结构起点把其起始高度视为原版中相对于地面的偏移。
 * <p>
 * 远古城市从其生物群系所在处开始。原版把起点放在某个高度，深暗之域就在那里。在立方体
 * 世界中，深暗之域开始得低得多，因此城市几乎在任何地方都找不到其生物群系。起点向下移动到
 * 生物群系匹配的第一个高度，而列中完全没有其生物群系的城市不会生成。
 * <p>
 * 之后，如果城市触及基岩核心上方的熔岩海，就会从熔岩海中升起（#47）。原版让其地面保持在
 * 深处熔岩之上几格。在立方体上，原版起始高度受到层拉伸的影响，因此当深板岩与核心之间的
 * 带很薄时，它会落在熔岩海和基岩中。其生物群系仍在起点处检查，即找到它的地方。
 * 试炼密室以同样的方式升起，因为它们的原版深度同样受到拉伸的影响。
 */
@Mixin(JigsawStructure.class)
public abstract class JigsawStructureMixin {
	/** 中心部件在其起点下方所需的空间：它向下延伸 24 格，最低的 8 格保持空闲。 */
	private static final int FLOOR_MARGIN = 32;
	private static final int STEP = 4;
	/** 升起的结构的地面与熔岩海顶部之间的岩石格数。原版在其熔岩之上保留 2 格。 */
	@Unique
	private static final int LAVA_CLEARANCE = 4;
	/** 升起的结构在立方体表面之下保留的岩石格数。 */
	@Unique
	private static final int SURFACE_COVER = 16;
	/** 原版城市的部件在其起点上下延伸的距离。 */
	@Unique
	private static final int CITY_BELOW_START = 25;
	@Unique
	private static final int CITY_ABOVE_START = 17;

	@WrapOperation(
		method = "findGenerationPoint",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/heightproviders/HeightProvider;sample(Lnet/minecraft/util/RandomSource;Lnet/minecraft/world/level/levelgen/WorldGenerationContext;)I")
	)
	private int cubism$startInBiome(
		HeightProvider provider, RandomSource random, WorldGenerationContext heights, Operation<Integer> original,
		@Local(argsOnly = true) Structure.GenerationContext context
	) {
		// 有高度图时，起始高度是相对于地面的距离，而不是原版 Y，因此立方体的层
		// 不会移动它。若被移动，村庄或模组高塔的起点会因 Y 0 处的拉伸而悬在空中。
		if (((JigsawStructureAccessor) this).cubism$projectStartToHeightmap().isPresent()) {
			VanillaHeights vanilla = (VanillaHeights) heights;
			SeamLayout layout = vanilla.cubism$layout();
			vanilla.cubism$setLayout(null);
			try {
				return original.call(provider, random, heights);
			} finally {
				vanilla.cubism$setLayout(layout);
			}
		}
		int height = original.call(provider, random, heights);
		if (SeamLayout.of(context.chunkGenerator()) == null || !BuiltinStructures.ANCIENT_CITY.equals(this.cubism$key(context))) {
			return height;
		}
		int x = QuartPos.fromBlock(context.chunkPos().getMinBlockX());
		int z = QuartPos.fromBlock(context.chunkPos().getMinBlockZ());
		for (int y = height; y >= context.heightAccessor().getMinY() + FLOOR_MARGIN; y -= STEP) {
			if (context.validBiome().test(context.biomeResolver().getNoiseBiome(x, QuartPos.fromBlock(y), z))) {
				return y;
			}
		}
		return height;
	}

	@WrapOperation(
		method = "findGenerationPoint",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/structure/pools/JigsawPlacement;addPieces(Lnet/minecraft/world/level/levelgen/structure/Structure$GenerationContext;Lnet/minecraft/core/Holder;Ljava/util/Optional;ILnet/minecraft/core/BlockPos;ZLjava/util/Optional;Lnet/minecraft/world/level/levelgen/structure/structures/JigsawStructure$MaxDistance;Lnet/minecraft/world/level/levelgen/structure/pools/alias/PoolAliasLookup;Lnet/minecraft/world/level/levelgen/structure/pools/DimensionPadding;Lnet/minecraft/world/level/levelgen/structure/templatesystem/LiquidSettings;)Ljava/util/Optional;")
	)
	private Optional<Structure.GenerationStub> cubism$clearOfTheLavaSea(
		Structure.GenerationContext context, Holder<StructureTemplatePool> pool, Optional<Identifier> startJigsaw, int maxDepth, BlockPos start,
		boolean expansionHack, Optional<Heightmap.Types> heightmap, JigsawStructure.MaxDistance maxDistance, PoolAliasLookup aliases,
		DimensionPadding padding, LiquidSettings liquids, Operation<Optional<Structure.GenerationStub>> original
	) {
		SeamLayout layout = SeamLayout.of(context.chunkGenerator());
		ResourceKey<Structure> key = layout == null || layout.nether ? null : this.cubism$key(context);
		boolean city = BuiltinStructures.ANCIENT_CITY.equals(key);
		if (!city && !BuiltinStructures.TRIAL_CHAMBERS.equals(key)) {
			return original.call(context, pool, startJigsaw, maxDepth, start, expansionHack, heightmap, maxDistance, aliases, padding, liquids);
		}
		// 含水层在此 Y 之下填充熔岩海，见 NoiseBasedChunkGeneratorMixin。
		int floor = layout.centerY + layout.innerBedrockRadius + CoreCavern.BEDROCK_TOP + CoreCavern.LAVA_SEA_HEIGHT + 1 + LAVA_CLEARANCE;
		int ceiling = layout.surfaceY - SURFACE_COVER;
		// 部件在升起后的起点处拼接。若在低处拼接，位于列底部以下的部件会被丢弃，只剩下
		// 中心部件。
		int lift = city ? cubism$lift(start.getY() - CITY_BELOW_START, start.getY() + CITY_ABOVE_START, floor, ceiling) : 0;
		Optional<Structure.GenerationStub> stub = original.call(
			context, pool, startJigsaw, maxDepth, start.above(lift), expansionHack, heightmap, maxDistance, aliases, padding, liquids
		);
		Optional<Consumer<StructurePiecesBuilder>> pieces = stub.flatMap(s -> s.generator().left());
		if (pieces.isEmpty()) {
			return stub;
		}
		// 生物群系在桩点位置检查，因此它保持在找到该生物群系的地方。
		return Optional.of(new Structure.GenerationStub(stub.get().position().below(lift), builder -> {
			pieces.get().accept(builder);
			BoundingBox box = builder.getBoundingBox();
			int rest = cubism$lift(box.minY(), box.maxY(), floor, ceiling);
			if (rest > 0) {
				builder.offsetPiecesVertically(rest);
			}
		}));
	}

	/** 从 {@code bottom} 到 {@code top} 的城市要升高多少才能立于 {@code floor} 之上，且其顶部不超过 {@code ceiling}。 */
	@Unique
	private static int cubism$lift(int bottom, int top, int floor, int ceiling) {
		return Math.max(0, Math.min(floor - bottom, ceiling - top));
	}

	@Unique
	private @Nullable ResourceKey<Structure> cubism$key(Structure.GenerationContext context) {
		return context.registryAccess().lookupOrThrow(Registries.STRUCTURE).getResourceKey((Structure) (Object) this).orElse(null);
	}
}
