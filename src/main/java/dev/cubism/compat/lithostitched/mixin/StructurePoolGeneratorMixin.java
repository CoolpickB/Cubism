package dev.cubism.compat.lithostitched.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.structure.WholeRooms;
import dev.worldgen.lithostitched.impl.worldgen.structure.BoxOctree;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/**
 * Lithostitched 使用其自己的原版放置器副本来生成拼图结构，例如当 CTOV 这样的模组通过它更改村庄时。该副本采用
 * 与原版放置器相同的规则，见 {@link dev.cubism.mixin.structure.JigsawPlacerMixin}：没有它时，房屋会在棱处被切断。
 */
@Mixin(targets = "dev.worldgen.lithostitched.impl.worldgen.structure.AlternateJigsawGenerator$StructurePoolGenerator", remap = false)
public abstract class StructurePoolGeneratorMixin {
	@Shadow
	@Final
	private ChunkGenerator chunkGenerator;

	@Shadow
	@Final
	private List<? super PoolElementStructurePiece> piecesToPlace;

	@WrapOperation(
		method = "findValidChildPiece",
		at = @At(value = "INVOKE", target = "Ldev/worldgen/lithostitched/impl/worldgen/structure/BoxOctree;withinBoundsButNotIntersectingChildren(Lnet/minecraft/world/phys/AABB;)Z")
	)
	private boolean cubism$refuseSplitPiece(
		BoxOctree octree, AABB box, Operation<Boolean> original,
		@Local(ordinal = 1) BoundingBox template, @Local(ordinal = 2) BoundingBox placed, @Local StructurePoolElement element
	) {
		SeamLayout layout = SeamLayout.of(this.chunkGenerator);
		if (layout != null && WholeRooms.refusesChild(layout, element, placed, template, ((StructurePiece) this.piecesToPlace.getFirst()).getBoundingBox())) {
			return false;
		}
		return original.call(octree, box);
	}
}
