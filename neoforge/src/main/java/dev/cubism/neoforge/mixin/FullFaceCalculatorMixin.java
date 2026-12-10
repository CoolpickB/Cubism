package dev.cubism.neoforge.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.client.render.CubeShade;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.CardinalLighting;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Smooth lighting of the enhanced lighter reads the shade table here, see EnhancedBlockModelLighterMixin. The class is not public. */
@Mixin(targets = "net.neoforged.neoforge.client.model.ao.FullFaceCalculator")
public abstract class FullFaceCalculatorMixin {
	@WrapOperation(
		method = "calculateFaceUncached",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/BlockAndTintGetter;cardinalLighting()Lnet/minecraft/world/level/CardinalLighting;")
	)
	private CardinalLighting cubism$shadeOverEdge(BlockAndTintGetter level, Operation<CardinalLighting> original, @Local(argsOnly = true) BlockPos pos) {
		return CubeShade.at(original.call(level), pos);
	}
}
