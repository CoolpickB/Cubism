package dev.cubism.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.math.OctahedralGroup;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 在楔形之外，面区域只有被清空的空气，因此对角线附近的实体会在越过到下一个面之前失去地面。
 * 那里的碰撞会从拥有该位置的面读取方块。太空区域中的碰撞也是如此，棱附近高地形上的实体就在那里移动。
 *
 * <p>碰撞形状来自所有者坐标，并随面的运动旋转，因此下一个面上的台阶在这里是一个侧向台阶，与接缝渲染显示的一致。
 */
@Mixin(BlockCollisions.class)
public abstract class BlockCollisionsMixin {
	@Shadow @Final private CollisionGetter collisionGetter;

	@Unique private @Nullable SeamLayout layout;
	@Unique private boolean layoutResolved;
	@Unique private final int[] owner = new int[3];
	/** 从所有者面到此区域的旋转，用于最近一次越过接缝读取的方块，否则为 null。 */
	@Unique private @Nullable OctahedralGroup ownerRotation;

	@WrapOperation(
		method = "computeNext",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/BlockGetter;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;")
	)
	private BlockState cubism$collideAcrossSeam(BlockGetter chunk, BlockPos pos, Operation<BlockState> original) {
		if (!this.layoutResolved) {
			this.layout = this.collisionGetter instanceof Level level && !SeamInteraction.SMOKE_COLLISION.get() ? SeamLayout.of(level) : null;
			this.layoutResolved = true;
		}
		SeamLayout layout = this.layout;
		this.ownerRotation = null;
		if (layout == null || layout.insideWedge(pos.getX(), pos.getY(), pos.getZ())) {
			return original.call(chunk, pos);
		}
		int region;
		if (layout.ownerStorage(pos.getX(), pos.getY(), pos.getZ(), this.owner)) {
			region = layout.faceIndexAt(pos.getX());
		} else if (layout.spaceOwnerStorage(pos.getX(), pos.getY(), pos.getZ(), this.owner)) {
			// 放置在太空中的方块保留在太空区块中。没有方块的地方，面的地形是实心的。
			BlockState placed = original.call(chunk, pos);
			if (!placed.isAir()) {
				return placed;
			}
			region = SeamLayout.SPACE;
		} else {
			return original.call(chunk, pos);
		}
		// 布局只为 Level 设置。它的 getChunkForCollisions 会在服务端线程上等待，直到仍在生成的区块完成：
		// 玩家加入后，接缝附近的一次生物生成检测曾让服务端停顿数秒。
		BlockGetter ownerChunk = ((Level) this.collisionGetter).getChunkSource().getChunkNow(
			SectionPos.blockToSectionCoord(this.owner[0]), SectionPos.blockToSectionCoord(this.owner[2])
		);
		if (ownerChunk == null) {
			return original.call(chunk, pos);
		}
		this.ownerRotation = layout.blockRotation(layout.faceIndexAt(this.owner[0]), region);
		return ownerChunk.getBlockState(new BlockPos(this.owner[0], this.owner[1], this.owner[2]));
	}

	@WrapOperation(
		method = "computeNext",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/shapes/CollisionContext;getCollisionShape(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/CollisionGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;")
	)
	private VoxelShape cubism$ownerShape(
		CollisionContext context, BlockState state, CollisionGetter getter, BlockPos pos, Operation<VoxelShape> original
	) {
		if (this.ownerRotation == null) {
			return original.call(context, state, getter, pos);
		}
		VoxelShape shape = original.call(context, state, getter, new BlockPos(this.owner[0], this.owner[1], this.owner[2]));
		return shape == Shapes.block() || shape.isEmpty() ? shape : Shapes.rotate(shape, this.ownerRotation);
	}
}
