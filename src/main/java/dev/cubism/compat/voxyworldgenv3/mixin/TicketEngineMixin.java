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
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The ticket engine walks every face of a cube level. Its walk is a circle around the player in storage, so it reaches
 * the whole face rectangle, and the chunks outside the rectangle count as done, so that each one costs one step of the
 * scan budget and no generation.
 */
@Mixin(value = TicketEngine.class, remap = false)
public abstract class TicketEngineMixin {
	/** The level of the target that {@code dispatch} is walking for. {@code nextCandidate} gets only its private Dim. */
	@Unique
	private @Nullable ServerLevel cubism$level;

	@ModifyExpressionValue(method = "dispatch", at = @At(value = "INVOKE", target = "Lcom/ethan/voxyworldgenv3/engine/Target;level()Lnet/minecraft/server/level/ServerLevel;"))
	private ServerLevel cubism$walkLevel(ServerLevel level) {
		this.cubism$level = level;
		return level;
	}

	@ModifyExpressionValue(method = "nextCandidate", at = @At(value = "FIELD", target = "Lcom/ethan/voxyworldgenv3/config/ConfigData;radius:I"))
	private int cubism$walkRadius(int radius) {
		return CubeScan.radius(this.cubism$level, radius);
	}

	@WrapOperation(method = "nextCandidate", at = @At(value = "INVOKE", target = "Lcom/ethan/voxyworldgenv3/ledger/Ledger;contains(J)Z"))
	private boolean cubism$skipOutside(Ledger ledger, long chunk, Operation<Boolean> original) {
		return CubeScan.outside(this.cubism$level, ChunkPos.getX(chunk), ChunkPos.getZ(chunk)) || original.call(ledger, chunk);
	}

	/** The cube order of each walk of Voxygen, by its cursor. Voxygen walks on the server thread only. */
	@Unique
	private final Map<RingCursor, CubeWalk> cubism$walks = new WeakHashMap<>();

	@WrapOperation(method = "nextCandidate", at = @At(value = "INVOKE", target = "Lcom/ethan/voxyworldgenv3/engine/scan/RingCursor;next(I)J"))
	private long cubism$walkByCubeDistance(RingCursor cursor, int radius, Operation<Long> original) {
		SeamLayout layout = this.cubism$level == null ? null : SeamLayout.of(this.cubism$level);
		if (layout == null) {
			this.cubism$walks.remove(cursor);
			return original.call(cursor, radius);
		}
		CubeWalk walk = this.cubism$walks.computeIfAbsent(cursor, key -> new CubeWalk());
		return walk.follow(layout, cursor.centerX(), cursor.centerZ(), radius) ? walk.next() : original.call(cursor, radius);
	}

	/** Voxygen starts its walk again once it is done and the player moved, so it must see when the cube order is done. */
	@WrapOperation(method = "dispatch", at = @At(value = "INVOKE", target = "Lcom/ethan/voxyworldgenv3/engine/scan/RingCursor;isDone()Z"))
	private boolean cubism$walkDone(RingCursor cursor, Operation<Boolean> original) {
		CubeWalk walk = this.cubism$walks.get(cursor);
		return walk != null && walk.done() || original.call(cursor);
	}

	@ModifyExpressionValue(method = "countRemaining", at = @At(value = "FIELD", target = "Lcom/ethan/voxyworldgenv3/config/ConfigData;radius:I"))
	private int cubism$countRadius(int radius, Target target) {
		return CubeScan.radius(target.level(), radius);
	}
}
