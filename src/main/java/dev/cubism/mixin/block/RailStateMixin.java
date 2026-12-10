package dev.cubism.mixin.block;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamCrossing;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RailState;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 铁轨根据其相邻的铁轨决定形状。越过棱的铁轨无法旋转 90 度，读取为空气，因此棱处的铁轨会忽略下一个面的铁轨。
 * 在这里，当它能接受连接时，它会被视为相邻铁轨；放置后，该铁轨会使另一侧的铁轨转向指向棱。
 * 每条铁轨都保留它自己所在面的形状。
 */
@Mixin(RailState.class)
public abstract class RailStateMixin {
	@Shadow @Final private Level level;
	@Shadow @Final private BlockPos pos;
	@Shadow private BlockState state;
	@Shadow @Final private List<BlockPos> connections;

	@Shadow
	private boolean hasConnection(BlockPos railPos) {
		throw new AssertionError();
	}

	/** 此铁轨所在的服务端维度的布局，或 null：越过棱的铁轨只在服务端连接。 */
	@Unique
	private @Nullable SeamLayout cubism$layout() {
		return this.level instanceof ServerLevel serverLevel ? SeamLayout.of(serverLevel) : null;
	}

	/**
	 * 原版会丢弃每个没有被反向连接的连接，然后让有空闲端的铁轨连接新的相邻铁轨。
	 * 越过棱的已连接铁轨读取为空气，因此新的相邻铁轨会把这条铁轨从棱处拉走。
	 */
	@Inject(method = "removeSoftConnections", at = @At("RETURN"))
	private void cubism$keepEdgeConnections(CallbackInfo ci) {
		SeamLayout layout = this.cubism$layout();
		if (layout == null) {
			return;
		}
		ServerLevel serverLevel = (ServerLevel) this.level;
		for (Direction way : Direction.Plane.HORIZONTAL) {
			BlockPos next = this.pos.relative(way);
			BlockPos across = !this.hasConnection(next) && SeamCrossing.railShapeEnds(this.state, way) ? SeamCrossing.railMeeting(serverLevel, layout, this.pos, way) : null;
			if (across != null && SeamCrossing.railShapeEnds(serverLevel.getBlockState(across), SeamCrossing.towardEdge(layout, this.pos, across))) {
				this.connections.add(next);
			}
		}
	}

	@Inject(method = "hasNeighborRail", at = @At("RETURN"), cancellable = true)
	private void cubism$railAcrossEdge(BlockPos railPos, CallbackInfoReturnable<Boolean> cir) {
		SeamLayout layout = cir.getReturnValueZ() ? null : this.cubism$layout();
		if (layout == null) {
			return;
		}
		ServerLevel serverLevel = (ServerLevel) this.level;
		Direction way = Direction.getApproximateNearest(railPos.getX() - this.pos.getX(), 0.0, railPos.getZ() - this.pos.getZ());
		BlockPos across = SeamCrossing.railMeeting(serverLevel, layout, this.pos, way);
		if (across != null && SeamCrossing.railCanMeet(serverLevel, layout, across, SeamCrossing.towardEdge(layout, this.pos, across))) {
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "place", at = @At("RETURN"))
	private void cubism$meetRailsAcrossEdge(boolean hasSignal, boolean first, RailShape defaultShape, CallbackInfoReturnable<RailState> cir) {
		SeamLayout layout = this.cubism$layout();
		if (layout == null) {
			return;
		}
		ServerLevel serverLevel = (ServerLevel) this.level;
		for (Direction way : Direction.Plane.HORIZONTAL) {
			BlockPos across = SeamCrossing.railShapeEnds(this.state, way) ? SeamCrossing.railMeeting(serverLevel, layout, this.pos, way) : null;
			if (across != null) {
				SeamCrossing.meetRail(serverLevel, layout, across, SeamCrossing.towardEdge(layout, this.pos, across));
			}
		}
	}
}
