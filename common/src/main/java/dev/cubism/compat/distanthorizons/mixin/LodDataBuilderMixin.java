package dev.cubism.compat.distanthorizons.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiBlockMaterial;
import com.seibel.distanthorizons.common.wrappers.block.BlockStateWrapper;
import com.seibel.distanthorizons.core.dataObjects.transformers.LodDataBuilder;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.chunk.IChunkWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.misc.IMutableBlockPosWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.ILevelWrapper;
import dev.cubism.cube.SeamLayout;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A face holds only air past its wedge, so DH built the columns along an edge with their bottoms on the diagonal and drew
 * their sides and bottoms there as steps, and the sides of the sea as walls. Past the wedge a column now repeats its
 * block at the diagonal, so DH leaves those sides out, and the draw drops the faces of the blocks past the diagonal
 * (DhFaces, IrisDhRegionMixin). A column that ends in water fills with stone: DH merges four columns into one for its
 * far LODs by the most common block, and a repeated sea outnumbered the seabed beside it, so the far LODs showed no
 * seabed along the edges. Air there left the sides of the sea open, as walls and as boxes at the borders of the LODs.
 */
@Mixin(value = LodDataBuilder.class, remap = false)
abstract class LodDataBuilderMixin {
	/** The cube of the chunk being built and its first block X and Z, or a null cube. */
	@Unique
	private static final ThreadLocal<Built> BUILT = new ThreadLocal<>();

	@Unique
	private record Built(@Nullable SeamLayout layout, int minX, int minZ, IBlockStateWrapper stone, IBlockStateWrapper water, IBlockStateWrapper air) {}

	/**
	 * DH reads a chunk only down to its lowest section that holds a block. Near an edge the storage past the wedge is
	 * air, so water that reaches the bottom of that section would end in the open, with nothing under it for the fill.
	 * One more section lets the fill put a block under it.
	 */
	@WrapOperation(method = "createFromChunk", at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/core/wrapperInterfaces/chunk/IChunkWrapper;getMinNonEmptyHeight()I"))
	private static int cubism$oneSectionLower(IChunkWrapper chunk, Operation<Integer> original) {
		int min = original.call(chunk);
		Built built = BUILT.get();
		return built == null || built.layout() == null ? min : Math.max(chunk.getInclusiveMinBuildHeight(), min - 16);
	}

	@Inject(method = "createFromChunk", at = @At("HEAD"))
	private static void cubism$holdLayout(ILevelWrapper level, IChunkWrapper chunk, CallbackInfoReturnable<?> cir) {
		SeamLayout layout = level.getWrappedMcObject() instanceof Level mcLevel ? SeamLayout.of(mcLevel) : null;
		BUILT.set(new Built(layout, chunk.getChunkPos().getX() << 4, chunk.getChunkPos().getZ() << 4,
			BlockStateWrapper.fromBlockState(Blocks.STONE.defaultBlockState(), level),
			BlockStateWrapper.fromBlockState(Blocks.WATER.defaultBlockState(), level),
			BlockStateWrapper.fromBlockState(Blocks.AIR.defaultBlockState(), level)));
	}

	@WrapOperation(method = "createFromChunk", at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/core/wrapperInterfaces/chunk/IChunkWrapper;getBlockState(IIILcom/seibel/distanthorizons/core/wrapperInterfaces/misc/IMutableBlockPosWrapper;Lcom/seibel/distanthorizons/core/wrapperInterfaces/block/IBlockStateWrapper;)Lcom/seibel/distanthorizons/core/wrapperInterfaces/block/IBlockStateWrapper;"))
	private static IBlockStateWrapper cubism$fillPastWedge(IChunkWrapper chunk, int x, int y, int z, IMutableBlockPosWrapper pos, IBlockStateWrapper last,
			Operation<IBlockStateWrapper> original) {
		int source = cubism$sourceY(x, y, z);
		if (source == y) {
			return original.call(chunk, x, y, z, pos, last);
		}
		IBlockStateWrapper fill = original.call(chunk, x, source, z, pos, last);
		if (fill.isAir()) {
			return fill;
		}
		// The fill stands for the next face, whose blocks DH cannot read. Right under the column it is air under land and
		// water under the sea, which the next face mostly holds there, so the block beside it, a step closer to the middle,
		// keeps its face toward the next face. Deeper, land repeats itself and the sea turns to stone: DH merges four
		// columns into one for its far LODs by the most common block, and a deep sea there outnumbered the seabed.
		boolean wet = fill.getMaterialId() == EDhApiBlockMaterial.WATER.index || fill.isWaterlogged();
		if (!wet && fill.isFullBlock()) {
			return y == source - 1 ? BUILT.get().air() : fill;
		}
		// Kelp and seagrass at the diagonal are waterlogged and not full, so DH drew the water beside them as steps too.
		return wet && y == source - 1 ? BUILT.get().water() : BUILT.get().stone();
	}

	/**
	 * The fill takes the light of the block at the diagonal: the air past the wedge has no light that the faces beside it
	 * should show.
	 */
	@WrapOperation(method = "createFromChunk", at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/core/wrapperInterfaces/chunk/IChunkWrapper;getDhBlockLight(III)I"))
	private static int cubism$fillBlockLight(IChunkWrapper chunk, int x, int y, int z, Operation<Integer> original) {
		return original.call(chunk, x, cubism$sourceY(x, y, z), z);
	}

	/**
	 * The air right under a column of land stands for the next face, which is often lit there, as the sea is. DH lights
	 * the faces beside a block with its light, and the dark of the land over it left the next face black along the seam.
	 * DH gives each block the light of the block over it, so the light read at {@code y} is the one of the block at
	 * {@code y - 1}.
	 */
	@WrapOperation(method = "createFromChunk", at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/core/wrapperInterfaces/chunk/IChunkWrapper;getDhSkyLight(III)I"))
	private static int cubism$fillSkyLight(IChunkWrapper chunk, int x, int y, int z, Operation<Integer> original) {
		if (cubism$sourceY(x, y - 1, z) == y) {
			IBlockStateWrapper fill = chunk.getBlockState(x, y, z);
			if (!fill.isAir() && fill.isFullBlock() && fill.getMaterialId() != EDhApiBlockMaterial.WATER.index && !fill.isWaterlogged()) {
				return 15;
			}
		}
		return original.call(chunk, x, cubism$sourceY(x, y, z), z);
	}

	/**
	 * The height whose block stands at chunk column {@code x z}, height {@code y}: {@code y} in the wedge, else the lowest
	 * block of the column in the wedge.
	 */
	@Unique
	private static int cubism$sourceY(int x, int y, int z) {
		Built built = BUILT.get();
		SeamLayout layout = built == null ? null : built.layout();
		if (layout == null) {
			return y;
		}
		int sx = built.minX() + x, sz = built.minZ() + z;
		if (!layout.inRegion(sx, sz) || layout.insideWedge(sx, y, sz)) {
			return y;
		}
		int floor = layout.centerY + Math.max(Math.abs(sx - layout.offsetX(layout.faceIndexAt(sx))), Math.abs(sz));
		// On the diagonal the faces share their blocks in the order Y, X, Z, so the lowest one may be a block higher.
		int lowest = layout.insideWedge(sx, floor, sz) ? floor : floor + 1;
		return Math.max(y, lowest);
	}
}
