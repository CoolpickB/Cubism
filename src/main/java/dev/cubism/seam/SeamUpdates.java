package dev.cubism.seam;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.redstone.Orientation;
import org.jspecify.annotations.Nullable;

/**
 * 到达楔形外某位置的邻居更新会转到拥有该位置的面的方块，并处于该面的坐标系中。那里的方块照原版方式响应，
 * 并通过 {@link SeamStates} 的旋转状态读取接缝对面的邻居。
 */
public final class SeamUpdates {
	private SeamUpdates() {}

	public static void neighborChanged(
		Level level, BlockState state, BlockPos pos, Block changed, @Nullable Orientation orientation, boolean movedByPiston,
		Operation<Void> original
	) {
		SeamLayout layout = level instanceof ServerLevel serverLevel ? SeamLayout.of(serverLevel) : null;
		BlockPos owner = layout == null ? pos : SeamInteraction.owner(layout, pos);
		if (owner == pos) {
			original.call(level, state, pos, changed, orientation, movedByPiston);
			return;
		}
		if (SeamInteraction.loadedOwner((ServerLevel) level, layout, pos) != null) {
			// 实验性红石的朝向处于源面的坐标系中，所以所有者不获得朝向。
			original.call(level, level.getBlockState(owner), owner, changed, null, movedByPiston);
		}
	}

	public static void shapeUpdate(
		LevelAccessor level, Direction direction, BlockPos pos, BlockPos neighborPos, BlockState neighborState, int flags, int limit,
		Operation<Void> original
	) {
		SeamLayout layout = level instanceof ServerLevel serverLevel ? SeamLayout.of(serverLevel) : null;
		BlockPos owner = layout == null ? pos : SeamInteraction.owner(layout, pos);
		if (owner == pos) {
			original.call(level, direction, pos, neighborPos, neighborState, flags, limit);
			return;
		}
		if (SeamInteraction.loadedOwner((ServerLevel) level, layout, pos) == null) {
			return;
		}
		int from = layout.faceIndexAt(pos.getX());
		int to = layout.faceIndexAt(owner.getX());
		Direction turned = SeamInteraction.rotate(layout.motion(from, to), direction);
		original.call(level, turned, owner, owner.relative(turned), SeamStates.turn(layout, neighborState, from, to), flags, limit);
	}
}
