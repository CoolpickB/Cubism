package dev.cubism.mixin.block;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.seam.SeamContact;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FlowingFluid.class)
public abstract class FlowingFluidMixin {
	@Unique
	private static final Direction[] WAIT_DIRECTIONS = {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};

	@Shadow
	protected abstract FluidState getNewLiquid(ServerLevel level, BlockPos pos, BlockState state);

	@Shadow
	protected abstract int getDropOff(LevelReader level);

	@Shadow
	protected abstract void spreadToSides(ServerLevel level, BlockPos pos, FluidState fluidState, BlockState state);

	@Shadow
	protected abstract boolean canMaybePassThrough(BlockGetter level, BlockPos sourcePos, BlockState sourceState, Direction direction, BlockPos testPos, BlockState testState, FluidState testFluidState);

	@Shadow
	protected abstract void spreadTo(LevelAccessor level, BlockPos pos, BlockState state, Direction direction, FluidState target);

	/**
	 * 在楔形旁边，流体能看到下一个面的方块和流体，因此到达对角线的瀑布会在其下方找到该面的地面。
	 */
	@WrapOperation(
		method = {"spread", "spreadToSides", "getNewLiquid", "getSpread"},
		at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;")
	)
	private BlockState cubism$readAcrossSeam(ServerLevel level, BlockPos pos, Operation<BlockState> original) {
		SeamLayout layout = SeamLayout.of(level);
		return layout == null ? original.call(level, pos) : SeamInteraction.stateAcrossSeam(level, layout, pos);
	}

	/**
	 * 流出其楔形的流体会进入下一个面。那里的流体按海拔来自它自己的相邻方块（见 cubism$pouredAcrossSeam），
	 * 因此会爬上下一个面的流动不会产生流体。
	 */
	@Inject(method = "spreadTo", at = @At("HEAD"), cancellable = true)
	private void cubism$flowAcrossSeam(LevelAccessor level, BlockPos pos, BlockState state, Direction direction, FluidState target, CallbackInfo ci) {
		if (!(level instanceof ServerLevel serverLevel)) {
			return;
		}
		SeamLayout layout = SeamLayout.of(serverLevel);
		if (layout == null) {
			return;
		}
		BlockPos owner = SeamInteraction.owner(layout, pos);
		if (owner == pos) {
			return;
		}
		ci.cancel();
		if (SeamInteraction.loadedOwner(serverLevel, layout, pos) == null) {
			return;
		}
		BlockState ownerState = serverLevel.getBlockState(owner);
		FluidState fluid = this.getNewLiquid(serverLevel, owner, ownerState);
		if (fluid.isEmpty() || fluid.equals(ownerState.getFluidState())) {
			return;
		}
		this.spreadTo(level, owner, ownerState, SeamContact.turned(serverLevel, pos, owner, direction), fluid);
	}

	/**
	 * 越过接缝时，“上方”和“旁边”取决于面的坐标系，因此接缝规则使用海拔：即方块在拥有它的面的坐标系中的高度。
	 * 海拔更高的相邻方块会完全倾泻到此方块上。海拔相同的相邻方块位于它旁边，即使它是对角线方块下方的存储方块也是如此。
	 * 于是每次流动要么海拔下降，要么横向流动并降低一级，因此所有流动最终都会排干。
	 */
	@ModifyReturnValue(method = "getNewLiquid", at = @At("RETURN"))
	private FluidState cubism$pouredAcrossSeam(FluidState fluid, ServerLevel level, BlockPos pos, BlockState state) {
		if (fluid.isSource() || fluid.getAmount() == 8) {
			return fluid;
		}
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null || SeamInteraction.owner(layout, pos) != pos) {
			return fluid;
		}
		FlowingFluid self = (FlowingFluid) (Object) this;
		int amount = fluid.getAmount();
		for (Direction direction : Direction.values()) {
			BlockPos neighbor = pos.relative(direction);
			BlockPos owner = SeamInteraction.loadedOwner(level, layout, neighbor);
			if (owner == null || owner == neighbor) {
				continue;
			}
			FluidState other = level.getFluidState(owner);
			if (!other.getType().isSame(self)) {
				continue;
			}
			if (owner.getY() > pos.getY()) {
				return self.getFlowing(8, true);
			}
			if (owner.getY() == pos.getY() && direction.getAxis() == Direction.Axis.Y) {
				amount = Math.max(amount, other.getAmount() - this.getDropOff(level));
			}
		}
		return amount == fluid.getAmount() ? fluid : amount <= 0 ? fluid : self.getFlowing(amount, false);
	}

	@Inject(method = "spread", at = @At("HEAD"), cancellable = true)
	private void cubism$containSideAndBottomFaceFluids(
		ServerLevel level,
		BlockPos pos,
		BlockState blockState,
		FluidState fluidState,
		CallbackInfo ci
	) {
		// 每个接缝区域在其面的坐标系中都是一个完整的世界，因此流体在那里像原版一样流动。
		// 只有楔形之外被清空的存储区保持干燥。
		SeamLayout layout = SeamLayout.of(level);
		if (layout != null) {
			if (!layout.insideWedge(pos.getX(), pos.getY(), pos.getZ())) {
				ci.cancel();
			} else if (this.cubism$waitForNeighborFace(level, layout, pos, fluidState)) {
				ci.cancel();
			} else if (this.cubism$spreadOnDiagonal(level, layout, pos, blockState, fluidState)) {
				ci.cancel();
			}
		}
	}

	/** 当下一个面的区块未加载时，接缝旁的流体会等待，而不是像遇到墙一样停止。 */
	@Unique
	private boolean cubism$waitForNeighborFace(ServerLevel level, SeamLayout layout, BlockPos pos, FluidState fluidState) {
		for (Direction direction : WAIT_DIRECTIONS) {
			if (SeamInteraction.loadedOwner(level, layout, pos.relative(direction)) == null) {
				level.scheduleTick(pos, fluidState.getType(), 20);
				return true;
			}
		}
		return false;
	}

	/**
	 * 对角线方块下方的存储方块属于下一个面，且海拔相同，因此它位于流体旁边。
	 * 流体会像在平地上一样扩散到它及其两侧。
	 */
	@Unique
	private boolean cubism$spreadOnDiagonal(ServerLevel level, SeamLayout layout, BlockPos pos, BlockState state, FluidState fluidState) {
		BlockPos below = pos.below();
		BlockPos owner = SeamInteraction.owner(layout, below);
		if (owner == below || owner.getY() != pos.getY()) {
			return false;
		}
		if (fluidState.isEmpty()) {
			return true;
		}
		this.spreadToSides(level, pos, fluidState, state);
		int amount = fluidState.getValue(FlowingFluid.FALLING) ? 7 : fluidState.getAmount() - this.getDropOff(level);
		BlockState belowState = SeamInteraction.stateAcrossSeam(level, layout, below);
		if (amount > 0 && this.canMaybePassThrough(level, pos, state, Direction.DOWN, below, belowState, belowState.getFluidState())) {
			this.spreadTo(level, below, belowState, Direction.DOWN, fluidState);
		}
		return true;
	}

	/** 只有当下方方块的海拔更低时，方块才算是坑洞。在对角线方块下方则不是。 */
	@Inject(method = "isWaterHole", at = @At("HEAD"), cancellable = true)
	private void cubism$holeByAltitude(BlockGetter level, BlockPos topPos, BlockState topState, BlockPos bottomPos, BlockState bottomState, CallbackInfoReturnable<Boolean> cir) {
		SeamLayout layout = level instanceof ServerLevel serverLevel ? SeamLayout.of(serverLevel) : null;
		if (layout != null && SeamInteraction.owner(layout, bottomPos).getY() >= SeamInteraction.owner(layout, topPos).getY()) {
			cir.setReturnValue(false);
		}
	}

	/**
	 * 进入另一个面的横向存储步进可能会使海拔升高，而流体不会流向那里。原版会选择这样的步进，
	 * 然后让流体无处可去，因此这些步进会在原版选择之前被排除。海拔相同的步进会保留，
	 * 这样侧面上的流体就能流到下一个面的对角线上。
	 */
	@WrapOperation(method = "getSpread", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/material/FlowingFluid;canMaybePassThrough(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/Direction;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/material/FluidState;)Z"))
	private boolean cubism$spreadInFace(
		FlowingFluid self, BlockGetter level, BlockPos from, BlockState fromState, Direction direction, BlockPos to, BlockState toState, FluidState toFluid,
		Operation<Boolean> original
	) {
		return original.call(self, level, from, fromState, direction, to, toState, toFluid) && !this.cubism$climbs(level, from, to);
	}

	@WrapOperation(method = "getSlopeDistance", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/material/FlowingFluid;canPassThrough(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/level/material/Fluid;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/Direction;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/material/FluidState;)Z"))
	private boolean cubism$searchInFace(
		FlowingFluid self, BlockGetter level, Fluid fluid, BlockPos from, BlockState fromState, Direction direction, BlockPos to, BlockState toState, FluidState toFluid,
		Operation<Boolean> original
	) {
		return original.call(self, level, fluid, from, fromState, direction, to, toState, toFluid) && !this.cubism$climbs(level, from, to);
	}

	@Unique
	private boolean cubism$climbs(BlockGetter level, BlockPos from, BlockPos to) {
		SeamLayout layout = level instanceof ServerLevel serverLevel ? SeamLayout.of(serverLevel) : null;
		return layout != null && SeamInteraction.owner(layout, to).getY() != SeamInteraction.owner(layout, from).getY();
	}
}
