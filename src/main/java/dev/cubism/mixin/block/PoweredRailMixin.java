package dev.cubism.mixin.block;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamContact;
import dev.cubism.seam.SeamCrossing;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 动力铁轨沿最多 8 条铁轨的直线获取能量。越过棱的铁轨无法旋转 90 度，读取为空气，因此这条线会在棱处中断。
 * 越过楔形后，当原版查看的格子的所有者处有一条指向棱的动力铁轨时，这条线会在那里沿远离棱的方向继续。
 */
@Mixin(PoweredRailBlock.class)
public abstract class PoweredRailMixin {
	@Shadow
	protected abstract boolean findPoweredRailSignal(Level level, BlockPos pos, BlockState state, boolean forward, int searchDepth);

	@Inject(method = "isSameRailWithPower", at = @At("HEAD"), cancellable = true)
	private void cubism$lineAcrossEdge(Level level, BlockPos pos, boolean forward, int searchDepth, RailShape dir, CallbackInfoReturnable<Boolean> cir) {
		BlockPos owner = level instanceof ServerLevel ? SeamContact.loadedOwner(level, pos) : null;
		if (owner == null) {
			return;
		}
		SeamLayout layout = SeamLayout.of(level);
		cir.setReturnValue(false);
		BlockState state = level.getBlockState(owner);
		if (!state.is((PoweredRailBlock) (Object) this) || !state.getValue(PoweredRailBlock.POWERED) || !SeamCrossing.railShapeEnds(state, SeamCrossing.towardEdge(layout, pos, owner))) {
			return;
		}
		Vec3 away = SeamCrossing.awayFromEdge(layout, layout.faceIndexAt(pos.getX()), layout.faceIndexAt(owner.getX()));
		// 原版在南北向铁轨上向 +Z 方向搜索，在东西向铁轨上向 -X 方向搜索。
		boolean forwardAway = Math.abs(away.z) > 0.5 ? away.z > 0.0 : away.x < 0.0;
		cir.setReturnValue(level.hasNeighborSignal(owner) || this.findPoweredRailSignal(level, owner, state, forwardAway, searchDepth + 1));
	}
}
