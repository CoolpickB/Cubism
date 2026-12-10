package dev.cubism.compat.voxyworldgenv3.mixin;

import com.ethan.voxyworldgenv3.engine.Target;
import com.ethan.voxyworldgenv3.engine.scan.RingCursor;
import com.ethan.voxyworldgenv3.engine.ticket.TicketEngine;
import com.ethan.voxyworldgenv3.ledger.Ledger;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.compat.voxyworldgenv3.CubeScan;
import dev.cubism.compat.voxyworldgenv3.CubeWalk;
import dev.cubism.cube.SeamLayout;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 票据引擎遍历立方体世界的每个面，沿表面由近及远（见 {@link CubeWalk}）。在立方体的顺序排好之前，它在存储中
 * 围绕玩家遍历自己的圆，并扩大到整个面矩形，矩形之外的区块视为已完成，因此每个这样的区块只消耗扫描预算中的
 * 一步，而不进行生成。
 */
@Mixin(value = TicketEngine.class, remap = false)
public abstract class TicketEngineMixin {
	/** {@code dispatch} 正在为其遍历的目标。{@code nextCandidate} 只能得到其私有的 Dim 和 Walk。 */
	@Unique
	private @Nullable Target cubism$target;
	@Unique
	private @Nullable ServerLevel cubism$level;

	@WrapOperation(method = "dispatch", at = @At(value = "INVOKE", target = "Lcom/ethan/voxyworldgenv3/engine/Target;level()Lnet/minecraft/server/level/ServerLevel;"))
	private ServerLevel cubism$walkLevel(Target target, Operation<ServerLevel> original) {
		this.cubism$target = target;
		this.cubism$level = original.call(target);
		return this.cubism$level;
	}

	@ModifyExpressionValue(method = "nextCandidate", at = @At(value = "FIELD", target = "Lcom/ethan/voxyworldgenv3/config/ConfigData;radius:I"))
	private int cubism$walkRadius(int radius) {
		return CubeScan.radius(this.cubism$level, radius);
	}

	@WrapOperation(method = "nextCandidate", at = @At(value = "INVOKE", target = "Lcom/ethan/voxyworldgenv3/ledger/Ledger;contains(J)Z"))
	private boolean cubism$skipOutside(Ledger ledger, long chunk, Operation<Boolean> original) {
		return CubeScan.outside(this.cubism$level, ChunkPos.getX(chunk), ChunkPos.getZ(chunk)) || original.call(ledger, chunk);
	}

	/** 每个目标遍历的立方体顺序，按其 id 存储，与 Voxygen 保存其遍历的方式相同。Voxygen 只在服务端线程上遍历。 */
	@Unique
	private final Map<UUID, CubeWalk> cubism$walks = new HashMap<>();

	@WrapOperation(method = "nextCandidate", at = @At(value = "INVOKE", target = "Lcom/ethan/voxyworldgenv3/engine/scan/RingCursor;next(I)J"))
	private long cubism$walkByCubeDistance(RingCursor cursor, int radius, Operation<Long> original) {
		SeamLayout layout = this.cubism$level == null ? null : SeamLayout.of(this.cubism$level);
		if (layout == null || this.cubism$target == null) {
			return original.call(cursor, radius);
		}
		CubeWalk walk = this.cubism$walks.computeIfAbsent(this.cubism$target.id(), key -> new CubeWalk());
		return walk.follow(layout, cursor.centerX(), cursor.centerZ(), radius) ? walk.next() : original.call(cursor, radius);
	}

	/** Voxygen 在完成遍历且玩家移动后会重新开始遍历，因此它必须能看到立方体顺序何时完成。 */
	@WrapOperation(method = "dispatch", at = @At(value = "INVOKE", target = "Lcom/ethan/voxyworldgenv3/engine/scan/RingCursor;isDone()Z"))
	private boolean cubism$walkDone(RingCursor cursor, Operation<Boolean> original) {
		CubeWalk walk = this.cubism$target == null ? null : this.cubism$walks.get(this.cubism$target.id());
		return walk != null && walk.done() || original.call(cursor);
	}

	/**
	 * Voxygen 统计存储中玩家周围正方形内剩余的区块，该正方形包含的区块与遍历的不同：
	 * 存储中与玩家所在面相邻的面的部分，以及它们之间的空白存储。
	 */
	@WrapOperation(method = "countRemaining", at = @At(value = "INVOKE", target = "Lcom/ethan/voxyworldgenv3/engine/scan/ScanMath;countMissing(Lcom/ethan/voxyworldgenv3/engine/Target;Lcom/ethan/voxyworldgenv3/ledger/Ledger;I)I"))
	private int cubism$countWalk(Target target, Ledger ledger, int radius, Operation<Integer> original) {
		CubeWalk walk = SeamLayout.of(target.level()) == null ? null : this.cubism$walks.get(target.id());
		return walk != null && walk.ready() ? walk.missing(ledger::contains) : original.call(target, ledger, radius);
	}

	@Inject(method = "forget", at = @At("HEAD"))
	private void cubism$forget(UUID id, CallbackInfo ci) {
		this.cubism$walks.remove(id);
	}

	@ModifyExpressionValue(method = "countRemaining", at = @At(value = "FIELD", target = "Lcom/ethan/voxyworldgenv3/config/ConfigData;radius:I"))
	private int cubism$countRadius(int radius, Target target) {
		return CubeScan.radius(target.level(), radius);
	}
}
