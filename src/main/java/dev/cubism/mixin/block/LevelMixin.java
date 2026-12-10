package dev.cubism.mixin.block;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.network.CubeNetworking;
import dev.cubism.time.CubeTime;
import dev.cubism.time.CubeTimeLevel;
import dev.cubism.seam.SeamContact;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.seam.SeamStates;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.BlockAndLightGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.SignalGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
public abstract class LevelMixin implements CubeTimeLevel, BlockAndLightGetter, SignalGetter {
	@Shadow
	private int skyDarken;

	@Unique
	private CubeTime.@Nullable State cubism$cubeTime;

	@Override
	public CubeTime.@Nullable State cubism$cubeTime() {
		return this.cubism$cubeTime;
	}

	@Override
	public void cubism$setCubeTime(CubeTime.State state) {
		this.cubism$cubeTime = state;
	}

	@Override
	public int cubism$skyDarken() {
		return this.skyDarken;
	}

	@Override
	public void cubism$setSkyDarken(int skyDarken) {
		this.skyDarken = skyDarken;
	}

	/**
	 * 在楔形之外的位置读取的红石信号，是拥有该位置的面上方块朝向旋转到该面的方向的信号。
	 * 若通过旋转后的状态读取，接缝另一侧的中继器、拉杆或红石粉都是空气，因为它们无法旋转 90 度。
	 * 原版红石的其余部分都通过这三个方法读取。
	 */
	@Override
	public int getSignal(BlockPos pos, Direction direction) {
		BlockPos owner = this.cubism$loadedOwner(pos);
		if (owner != null) {
			return this.getSignal(owner, SeamContact.turned((Level) (Object) this, pos, owner, direction));
		}
		// SignalGetter.getSignal 的方法体。
		BlockState state = this.getBlockState(pos);
		int signal = state.getSignal(this, pos, direction);
		return state.isRedstoneConductor(this, pos) ? Math.max(signal, this.getDirectSignalTo(pos)) : signal;
	}

	@Override
	public int getDirectSignal(BlockPos pos, Direction direction) {
		BlockPos owner = this.cubism$loadedOwner(pos);
		return owner != null ? this.getDirectSignal(owner, SeamContact.turned((Level) (Object) this, pos, owner, direction))
			: this.getBlockState(pos).getDirectSignal(this, pos, direction);
	}

	@Override
	public int getControlInputSignal(BlockPos pos, Direction direction, boolean onlyDiodes) {
		BlockPos owner = this.cubism$loadedOwner(pos);
		return owner != null ? this.getControlInputSignal(owner, SeamContact.turned((Level) (Object) this, pos, owner, direction), onlyDiodes)
			: SignalGetter.super.getControlInputSignal(pos, direction, onlyDiodes);
	}

	/** 阳光探测器读取它自己所在面的天空。 */
	@WrapOperation(method = "tickBlockEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/TickingBlockEntity;tick()V"))
	private void cubism$tickAtLocalTime(TickingBlockEntity ticker, Operation<Void> original) {
		BlockPos pos = ticker.getPos();
		CubeTime.at((Level) (Object) this, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, () -> original.call(ticker));
	}

	/**
	 * 在楔形之外，面区域只有被清空的空气，没有真实的光照。接缝附近的粒子、生物和实体渲染会读取那里的光照，
	 * 因此楔形之外的读取会转到拥有该位置的面。
	 */
	@Override
	public int getBrightness(LightLayer layer, BlockPos pos) {
		return this.getLightEngine().getLayerListener(layer).getLightValue(this.cubism$lightOwner(pos));
	}

	@Override
	public int getRawBrightness(BlockPos pos, int darkening) {
		return this.getLightEngine().getRawBrightness(this.cubism$lightOwner(pos), darkening);
	}

	@Unique
	private BlockPos cubism$lightOwner(BlockPos pos) {
		SeamLayout layout = SeamLayout.of((Level) (Object) this);
		if (layout == null || !layout.inRegion(pos.getX(), pos.getZ())) {
			return pos;
		}
		int up = pos.getY() - layout.centerY;
		// 位于其面的两条对角线上方时，位置必定在其楔形内。这样大多数读取都能跳过完整的检测。
		if (up > Math.abs(pos.getX() - layout.offsetX(layout.faceIndexAt(pos.getX()))) && up > Math.abs(pos.getZ())) {
			return pos;
		}
		int[] owner = new int[3];
		layout.ownerStorage(pos.getX(), pos.getY(), pos.getZ(), owner);
		return owner[0] == pos.getX() && owner[1] == pos.getY() && owner[2] == pos.getZ() ? pos : new BlockPos(owner[0], owner[1], owner[2]);
	}

	@Unique
	private @Nullable SeamLayout cubism$serverSeams;
	@Unique
	private boolean cubism$seamsResolved;

	/**
	 * 在楔形之外，面区域只有被清空的空气。在服务端，那里的方块读取为拥有该位置的面上的方块，
	 * 并旋转到此区域的坐标系中，这样接缝旁的方块逻辑就能看到接缝另一侧的方块。客户端保留被清空的空气：
	 * 它的渲染、选取和碰撞会自行越过接缝读取。只有在客户端预测物品使用时，它才会像服务端那样读写，
	 * 否则它的预测会在服务端成功的地方失败，玩家将听不到声音，也没有挥动动作。
	 */
	@ModifyReturnValue(method = "getBlockState", at = @At("RETURN"))
	private BlockState cubism$blockAcrossSeam(BlockState state, @Local(argsOnly = true) BlockPos pos) {
		BlockPos owner = this.cubism$loadedOwner(pos);
		if (owner == null) {
			return state;
		}
		SeamLayout layout = this.cubism$seams();
		return SeamStates.turn(layout, this.getBlockState(owner), layout.faceIndexAt(owner.getX()), layout.faceIndexAt(pos.getX()));
	}

	/**
	 * 流体在客户端也会越过接缝读取。玩家在自己的客户端上移动和游泳，相机雾效和水声也来自那里。
	 * 若使用被清空的空气，游过对角线的玩家会离开水体并从接缝中掉下去。
	 */
	@ModifyReturnValue(method = "getFluidState", at = @At("RETURN"))
	private FluidState cubism$fluidAcrossSeam(FluidState fluid, @Local(argsOnly = true) BlockPos pos) {
		if (this.cubism$loadedOwner(pos) != null) {
			return this.getBlockState(pos).getFluidState();
		}
		BlockPos owner = this.cubism$clientOwner(pos);
		return owner == null ? fluid : this.getBlockState(owner).getFluidState();
	}

	/** 客户端上楔形之外的位置的所有者坐标（当其区块已加载时），否则为 null。 */
	@Unique
	private @Nullable BlockPos cubism$clientOwner(BlockPos pos) {
		Level level = (Level) (Object) this;
		return level.isClientSide() ? this.cubism$loadedOwner(SeamLayout.of(level), pos) : null;
	}

	/**
	 * 方块逻辑在楔形之外设置的方块会转到拥有该位置的面，并旋转到其坐标系中。
	 * 无法旋转时，不做任何更改。
	 */
	@Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("HEAD"), cancellable = true)
	private void cubism$setAcrossSeam(BlockPos pos, BlockState state, int flags, int limit, CallbackInfoReturnable<Boolean> cir) {
		if (this.cubism$clientOutside(pos)) {
			cir.setReturnValue(false);
			return;
		}
		SeamLayout layout = this.cubism$seams();
		if (layout == null || cubism$surelyInside(layout, pos)) {
			return;
		}
		int[] owner = new int[3];
		if (!layout.ownerStorage(pos.getX(), pos.getY(), pos.getZ(), owner)
			|| owner[0] == pos.getX() && owner[1] == pos.getY() && owner[2] == pos.getZ()) {
			return;
		}
		BlockPos ownerPos = new BlockPos(owner[0], owner[1], owner[2]);
		int from = layout.faceIndexAt(pos.getX());
		int to = layout.faceIndexAt(ownerPos.getX());
		cir.setReturnValue(false);
		if (!this.cubism$ownerLoaded(ownerPos) || SeamStates.unturnable(layout, this.getBlockState(ownerPos), to, from)
			|| SeamStates.unturnable(layout, state, from, to)) {
			return;
		}
		cir.setReturnValue(((Level) (Object) this).setBlock(ownerPos, SeamStates.turn(layout, state, from, to), flags, limit));
	}

	/**
	 * 活塞先在目标位置设置移动中的方块，然后设置其方块实体。越过接缝时，方块会转到所有者面，
	 * 而没有方块实体的话，它会作为无法破坏的隐形方块留在那里。方块实体会跟随方块，
	 * 其方向和被移动的方块会旋转到所有者坐标系中。
	 */
	@Inject(method = "setBlockEntity", at = @At("HEAD"), cancellable = true)
	private void cubism$movingBlockAcrossSeam(BlockEntity blockEntity, CallbackInfo ci) {
		if (this.cubism$clientOutside(blockEntity.getBlockPos())) {
			ci.cancel();
			return;
		}
		if (!(blockEntity instanceof PistonMovingBlockEntity moving)) {
			return;
		}
		BlockPos pos = moving.getBlockPos();
		BlockPos owner = this.cubism$loadedOwner(pos);
		if (owner == null) {
			if (this.cubism$serverSeams != null && this.cubism$nearSeam(pos)) {
				CubeNetworking.sendMovingBlock((ServerLevel) (Object) this, moving);
			}
			return;
		}
		ci.cancel();
		BlockState ownerState = this.getBlockState(owner);
		if (!ownerState.is(Blocks.MOVING_PISTON)) {
			return;
		}
		SeamLayout layout = this.cubism$seams();
		int from = layout.faceIndexAt(pos.getX());
		int to = layout.faceIndexAt(owner.getX());
		((Level) (Object) this).setBlockEntity(MovingPistonBlock.newMovingBlockEntity(
			owner, ownerState, SeamStates.turn(layout, moving.getMovedState(), from, to),
			SeamInteraction.rotate(layout.motion(from, to), moving.getDirection()), moving.isExtending(), moving.isSourcePiston()
		));
	}

	/**
	 * 发生变化的容器或物品展示框会在其面的水平方向上通知相邻的比较器，或隔一个固体方块的比较器。
	 * 越过接缝时，该位置读取为旋转后的状态，而比较器无法旋转，因此它从未收到通知。所有者面的比较器在这里被通知。
	 * 六个方向都要计入：在另一个面上，比较器的水平方向是旋转过的。不越过接缝的位置仍由原版处理。
	 */
	@Inject(method = "updateNeighbourForOutputSignal", at = @At("TAIL"))
	private void cubism$outputSignalAcrossSeam(BlockPos pos, Block changedBlock, CallbackInfo ci) {
		SeamLayout layout = this.cubism$seams();
		if (layout == null) {
			return;
		}
		Level level = (Level) (Object) this;
		for (Direction direction : Direction.values()) {
			BlockPos near = pos.relative(direction);
			BlockPos nearOwner = this.cubism$loadedOwner(layout, near);
			BlockPos nearReal = nearOwner == null ? near : nearOwner;
			if (nearOwner == null && !level.hasChunkAt(near)) {
				continue;
			}
			BlockState state = this.getBlockState(nearReal);
			if (state.is(Blocks.COMPARATOR)) {
				if (nearOwner != null) {
					level.neighborChanged(state, nearReal, changedBlock, null, false);
				}
			} else if (state.isRedstoneConductor(level, nearReal)) {
				BlockPos far = near.relative(direction);
				BlockPos farOwner = this.cubism$loadedOwner(layout, far);
				if (nearOwner == null && farOwner == null) {
					continue;
				}
				BlockPos farReal = farOwner == null ? far : farOwner;
				BlockState farState = this.getBlockState(farReal);
				if (farState.is(Blocks.COMPARATOR)) {
					level.neighborChanged(farState, farReal, changedBlock, null, false);
				}
			}
		}
	}

	/**
	 * 客户端在楔形之外保留被清空的空气，服务端也从不更改它。客户端自行运行的方块逻辑，
	 * 例如来自方块事件的活塞移动，会在那里留下方块，并显示在真实方块之上。
	 */
	@Unique
	private boolean cubism$clientOutside(BlockPos pos) {
		Level level = (Level) (Object) this;
		if (!level.isClientSide() || SeamInteraction.predicting()) {
			return false;
		}
		SeamLayout layout = SeamLayout.of(level);
		return layout != null && layout.inRegion(pos.getX(), pos.getZ()) && !layout.insideWedge(pos.getX(), pos.getY(), pos.getZ());
	}

	/** 服务端上楔形之外的位置的所有者坐标（当其区块已加载时），否则为 null。 */
	@Unique
	private @Nullable BlockPos cubism$loadedOwner(BlockPos pos) {
		return this.cubism$loadedOwner(this.cubism$seams(), pos);
	}

	@Unique
	private @Nullable BlockPos cubism$loadedOwner(@Nullable SeamLayout layout, BlockPos pos) {
		if (layout == null || cubism$surelyInside(layout, pos)) {
			return null;
		}
		int[] owner = new int[3];
		if (!layout.ownerStorage(pos.getX(), pos.getY(), pos.getZ(), owner)
			|| owner[0] == pos.getX() && owner[1] == pos.getY() && owner[2] == pos.getZ()) {
			return null;
		}
		BlockPos ownerPos = new BlockPos(owner[0], owner[1], owner[2]);
		return this.cubism$ownerLoaded(ownerPos) ? ownerPos : null;
	}

	@Unique
	private boolean cubism$ownerLoaded(BlockPos pos) {
		return ((Level) (Object) this).getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ())) != null;
	}

	/** 对于不在任何区域中的位置，以及位于其面两条对角线上方的位置为 true，这样可以跳过大多数读取。 */
	@Unique
	private static boolean cubism$surelyInside(SeamLayout layout, BlockPos pos) {
		if (!layout.inRegion(pos.getX(), pos.getZ())) {
			return true;
		}
		return layout.pastWedge(layout.faceIndexAt(pos.getX()), pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) < 0.0;
	}

	/** 在楔形内且 12 个方块长的活塞推动线能越过接缝时为 true。 */
	@Unique
	private boolean cubism$nearSeam(BlockPos pos) {
		SeamLayout layout = this.cubism$serverSeams;
		if (!layout.inRegion(pos.getX(), pos.getZ())) {
			return false;
		}
		return layout.pastWedge(layout.faceIndexAt(pos.getX()), pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) >= -14.0;
	}

	@Unique
	private @Nullable SeamLayout cubism$seams() {
		// 立方体维度的布局在该维度创建其随机状态时就已确定。从那时起，答案就是最终的。
		if (!this.cubism$seamsResolved && (Object) this instanceof ServerLevel level) {
			this.cubism$serverSeams = SeamLayout.of(level);
			this.cubism$seamsResolved = this.cubism$serverSeams != null
				|| !(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator && SeamLayout.isSeam(generator));
		}
		if (this.cubism$serverSeams == null && SeamInteraction.predicting() && ((Level) (Object) this).isClientSide()) {
			return SeamLayout.of((Level) (Object) this);
		}
		return this.cubism$serverSeams;
	}
}
