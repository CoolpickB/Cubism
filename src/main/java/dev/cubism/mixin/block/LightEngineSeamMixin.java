package dev.cubism.mixin.block;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.lighting.BlockLightEngine;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.level.lighting.SkyLightEngine;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 光照会越过接缝传播。面区域在其楔形之外只有被清空的空气，因此步进到那里的光照不会照亮下一个面上的任何东西，
 * 而填满那片空气的天空光照会泄漏回接缝旁的洞穴中。现在离开楔形的步进会转到该位置所代表的方块，
 * 即拥有它的面的区域中的方块，而被清空的空气不传播光照。在楔形之外读取光照的地方已经会读取所有者，
 * 见 {@code LevelMixin}。
 * <p>
 * 步进的队列条目会告诉下一个节点它来自哪个方向，使其不会往回步进。越过接缝时，该方向处于另一个面的坐标系中，
 * 因此旋转后步进的条目会让节点向所有方向传播。
 */
@Mixin({BlockLightEngine.class, SkyLightEngine.class})
@SuppressWarnings({"rawtypes", "unchecked"})
public abstract class LightEngineSeamMixin extends LightEngine {
	/** 队列条目的方向位，见 {@link LightEngine.QueueEntry}。 */
	@Unique private static final long ALL_DIRECTIONS = 1008L;

	@Unique private @Nullable SeamLayout cubism$layout;
	@Unique private boolean cubism$layoutResolved;
	/** 传播的当前步进越过了接缝时为 true。 */
	@Unique private boolean cubism$turned;
	@Unique private final int[] cubism$owner = new int[3];

	private LightEngineSeamMixin() {
		super(null, null);
	}

	@Inject(method = "propagateIncrease", at = @At("HEAD"), cancellable = true)
	private void cubism$skipClearedIncrease(long fromNode, long increaseData, int fromLevel, CallbackInfo ci) {
		if (this.cubism$outside(fromNode)) {
			ci.cancel();
		}
	}

	@Inject(method = "propagateDecrease", at = @At("HEAD"), cancellable = true)
	private void cubism$skipClearedDecrease(long fromNode, long decreaseData, CallbackInfo ci) {
		if (this.cubism$outside(fromNode)) {
			ci.cancel();
		}
	}

	@WrapOperation(
		method = {"propagateIncrease", "propagateDecrease"},
		at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;offset(JLnet/minecraft/core/Direction;)J")
	)
	private long cubism$stepAcrossSeam(long node, Direction direction, Operation<Long> original) {
		long to = original.call(node, direction);
		this.cubism$turned = this.cubism$outside(to);
		return this.cubism$turned ? BlockPos.asLong(this.cubism$owner[0], this.cubism$owner[1], this.cubism$owner[2]) : to;
	}

	@ModifyExpressionValue(
		method = {"propagateIncrease", "propagateDecrease"},
		at = {
			@At(value = "INVOKE", target = "Lnet/minecraft/world/level/lighting/LightEngine$QueueEntry;increaseSkipOneDirection(IZLnet/minecraft/core/Direction;)J"),
			@At(value = "INVOKE", target = "Lnet/minecraft/world/level/lighting/LightEngine$QueueEntry;decreaseSkipOneDirection(ILnet/minecraft/core/Direction;)J"),
			@At(value = "INVOKE", target = "Lnet/minecraft/world/level/lighting/LightEngine$QueueEntry;increaseOnlyOneDirection(IZLnet/minecraft/core/Direction;)J")
		}
	)
	private long cubism$spreadAllWaysAfterSeam(long entry) {
		return this.cubism$turned ? entry | ALL_DIRECTIONS : entry;
	}

	/**
	 * 天空光照引擎会在区段边缘的步进下方填充空区段。它对边缘的检测使用步进的方向，而越过接缝后该方向是错误的。
	 * 所有者面会在其光照变化时填充它自己的空区段。
	 */
	@Inject(method = "propagateFromEmptySections", at = @At("HEAD"), cancellable = true, require = 0)
	private void cubism$noEmptySectionsAfterSeam(long toNode, Direction direction, int toLevel, boolean increase, int emptySectionsBelow, CallbackInfo ci) {
		if (this.cubism$turned) {
			ci.cancel();
		}
	}

	/** 当节点位于其区域的楔形之外时为 true，其所代表的节点存放在 {@code cubism$owner} 中。 */
	@Unique
	private boolean cubism$outside(long node) {
		SeamLayout layout = this.cubism$layout();
		if (layout == null) {
			return false;
		}
		int x = BlockPos.getX(node);
		int y = BlockPos.getY(node);
		int z = BlockPos.getZ(node);
		if (!layout.inRegion(x, z)) {
			return false;
		}
		int up = y - layout.centerY;
		// 位于其面的两条对角线上方时，节点必定在其楔形内。这样大多数节点都能跳过完整的检测。
		if (up > Math.abs(x - layout.offsetX(layout.faceIndexAt(x))) && up > Math.abs(z)) {
			return false;
		}
		int[] owner = this.cubism$owner;
		layout.ownerStorage(x, y, z, owner);
		return owner[0] != x || owner[1] != y || owner[2] != z;
	}

	@Unique
	private @Nullable SeamLayout cubism$layout() {
		if (!this.cubism$layoutResolved && this.chunkSource.getLevel() instanceof Level level) {
			this.cubism$layout = SeamLayout.of(level);
			// 服务端布局在立方体世界加载时设置，客户端布局在加入时设置。两者都可能在维度存在之后才设置。
			this.cubism$layoutResolved = level instanceof ServerLevel serverLevel
				? this.cubism$layout != null
					|| !(serverLevel.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator && SeamLayout.isSeam(generator))
				: this.cubism$layout != null || SeamLayout.clientLevelsKnown();
		}
		return this.cubism$layout;
	}
}
