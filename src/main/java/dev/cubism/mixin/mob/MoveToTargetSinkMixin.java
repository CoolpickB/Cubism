package dev.cubism.mixin.mob;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.behavior.MoveToTargetSink;
import net.minecraft.world.entity.ai.behavior.PositionTracker;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 基于脑的生物会走向越过接缝的行走目标所显示的位置，就像基于目标的生物在 {@link PathNavigationMixin} 中那样。
 * 生物在途中越过接缝。
 */
@Mixin(MoveToTargetSink.class)
public abstract class MoveToTargetSinkMixin {
	@WrapOperation(
		method = {"checkExtraStartConditions", "tick", "tryComputePath", "reachedTarget"},
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/behavior/PositionTracker;currentBlockPosition()Lnet/minecraft/core/BlockPos;")
	)
	private BlockPos cubism$targetAcrossSeam(PositionTracker target, Operation<BlockPos> original, @Local(argsOnly = true) Mob body) {
		BlockPos pos = original.call(target);
		SeamLayout layout = SeamLayout.of(body.level());
		return layout == null ? pos : BlockPos.containing(SeamInteraction.intoRegionOf(layout, Vec3.atCenterOf(pos), body.getX(), body.getZ()));
	}
}
