package dev.cubism.mixin.structure;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.structure.WholeRooms;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/**
 * 拼图结构在其所在面的平面上布局，越过棱的部分折叠到下一个面上
 * （见 {@link dev.cubism.worldgen.structure.FoldedStarts}）。折叠会在棱的上方张开一道缝隙，因此横跨棱两侧的房屋
 * 会显示出切口。放置器不接受这样的部件，而是为该连接器尝试另一个部件。平坦的部件，
 * 如道路或田地，会越过棱弯折而不产生切口，因而保留。地下结构在其第一个部件的深度处绕对角线折叠
 * （见 {@link dev.cubism.worldgen.structure.SeamFold.Fold#atDepth}），而
 * 下界洞穴中的结构在每个部件自身的高度处折叠。其通道会穿过
 * 对角线，而房间必须完整地位于一个面上（见 {@link WholeRooms#refusesChild}）。每个部件都会拒绝角落。
 * Lithostitched 有自己的放置器副本，见 {@link dev.cubism.compat.lithostitched.mixin.StructurePoolGeneratorMixin}。
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement$Placer")
public abstract class JigsawPlacerMixin {
	@Shadow
	@Final
	private ChunkGenerator chunkGenerator;

	@Shadow
	@Final
	private List<? super PoolElementStructurePiece> pieces;

	@WrapOperation(
		method = "tryPlacingChildren",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/shapes/Shapes;joinIsNotEmpty(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Z")
	)
	private boolean cubism$refuseSplitPiece(
		VoxelShape free, VoxelShape piece, BooleanOp op, Operation<Boolean> original,
		@Local(ordinal = 2) BoundingBox template, @Local(ordinal = 3) BoundingBox placed, @Local(ordinal = 1) StructurePoolElement element
	) {
		SeamLayout layout = SeamLayout.of(this.chunkGenerator);
		if (layout != null && WholeRooms.refusesChild(layout, element, placed, template, ((StructurePiece) this.pieces.getFirst()).getBoundingBox())) {
			return true;
		}
		return original.call(free, piece, op);
	}
}
