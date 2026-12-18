package dev.cubism.compat.distanthorizons.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.seibel.distanthorizons.core.generation.queues.WorldGenerationQueue;
import com.seibel.distanthorizons.core.level.IDhServerLevel;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos2D;
import dev.cubism.compat.distanthorizons.DhCube;
import dev.cubism.cube.SeamLayout;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * DH generates the nearest LOD first, by the distance in storage from the player. On the cube a face across an edge
 * can lie thousands of blocks away in storage, so the queue takes the distance on the cube. The task picked is the one
 * of the least distance over a parallel reduce, which runs in a static lambda that sees only the target position, so
 * the layout of the level goes with that position object for the time of the pick.
 */
@Mixin(value = WorldGenerationQueue.class, remap = false)
abstract class WorldGenerationQueueMixin {
	@Unique
	private static final Map<DhBlockPos2D, CubeTarget> CUBE_TARGETS = Collections.synchronizedMap(new IdentityHashMap<>());

	@Unique
	private record CubeTarget(SeamLayout layout, double y) {}

	@Shadow
	@Final
	private IDhServerLevel level;

	@Inject(method = "tryStartNextWorldGenTask", at = @At("HEAD"))
	private void cubism$beginPick(DhBlockPos2D target, CallbackInfoReturnable<Boolean> cir) {
		if (this.level.getServerLevelWrapper().getWrappedMcObject() instanceof ServerLevel serverLevel) {
			SeamLayout layout = SeamLayout.of(serverLevel);
			if (layout != null) {
				CUBE_TARGETS.put(target, new CubeTarget(layout, height(serverLevel, layout, target)));
			}
		}
	}

	/**
	 * The height of the target. On a face the target is a player near the surface. A player in space can be far from
	 * it, and measured from the surface height the faces came in no useful order.
	 */
	@Unique
	private static double height(ServerLevel level, SeamLayout layout, DhBlockPos2D target) {
		double y = layout.surfaceY;
		if (layout.regionOfX(target.x) == SeamLayout.SPACE) {
			double nearest = Double.MAX_VALUE;
			for (ServerPlayer player : level.players()) {
				double dx = player.getX() - target.x, dz = player.getZ() - target.z;
				if (dx * dx + dz * dz < nearest) {
					nearest = dx * dx + dz * dz;
					y = player.getY();
				}
			}
		}
		return y;
	}

	@Inject(method = "tryStartNextWorldGenTask", at = @At("RETURN"))
	private void cubism$endPick(DhBlockPos2D target, CallbackInfoReturnable<Boolean> cir) {
		CUBE_TARGETS.remove(target);
	}

	@WrapOperation(method = "lambda$tryStartNextWorldGenTask$0", at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/core/pos/blockPos/DhBlockPos2D;chebyshevDist(Lcom/seibel/distanthorizons/core/pos/blockPos/DhBlockPos2D;)I"))
	private static int cubism$cubeDistance(DhBlockPos2D center, DhBlockPos2D target, Operation<Integer> original) {
		CubeTarget cube = CUBE_TARGETS.get(target);
		double distance = cube == null ? Double.NaN : DhCube.distance(cube.layout(), target.x, cube.y(), target.z, center.x, center.z);
		return Double.isNaN(distance) ? original.call(center, target) : (int) distance;
	}
}
