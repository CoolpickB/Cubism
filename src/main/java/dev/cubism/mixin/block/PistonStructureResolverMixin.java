package dev.cubism.mixin.block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.seam.SeamContact;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.seam.SeamStates;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 活塞要推动越过接缝的方块必须能够立在下一个面上。无法旋转 90 度的方块，或未加载的下一个面，
 * 都会导致方块丢失，因此活塞将其视为不可移动。
 */
@Mixin(PistonStructureResolver.class)
public abstract class PistonStructureResolverMixin {
	@WrapOperation(
		method = "*",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/piston/PistonBaseBlock;isPushable(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;ZLnet/minecraft/core/Direction;)Z")
	)
	private boolean cubism$staysWholeAcrossSeam(
		BlockState state, Level level, BlockPos pos, Direction direction, boolean allowDestroyable, Direction connectionDirection, Operation<Boolean> original
	) {
		boolean pushable = original.call(state, level, pos, direction, allowDestroyable, connectionDirection);
		// 被推动时会掉落的方块不会移动。
		if (!pushable || state.isAir() || allowDestroyable && state.getPistonPushReaction() == PushReaction.POPPED
			|| !(level instanceof ServerLevel serverLevel)) {
			return pushable;
		}
		SeamLayout layout = SeamLayout.of(serverLevel);
		if (layout == null) {
			return true;
		}
		BlockPos destination = pos.relative(direction);
		BlockPos owner = SeamInteraction.loadedOwner(serverLevel, layout, destination);
		if (owner == destination) {
			return true;
		}
		return owner != null && !SeamStates.unturnable(layout, state, layout.faceIndexAt(destination.getX()), layout.faceIndexAt(owner.getX()));
	}

	/**
	 * 越过接缝且无法旋转的方块读取为空气，因此活塞会把推动线推入其中，越过接缝的移动被拒绝，
	 * 被移动的方块随之丢失。活塞将其视为不可移动的方块。在原版中会掉落的方块也会阻挡活塞：
	 * 不会从另一个面使其掉落。
	 */
	@WrapOperation(
		method = "*",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;")
	)
	private BlockState cubism$unturnableBlocks(Level level, BlockPos pos, Operation<BlockState> original) {
		BlockState read = original.call(level, pos);
		return read.isAir() && !SeamContact.touched(level, pos, read).isAir() ? Blocks.OBSIDIAN.defaultBlockState() : read;
	}
}
