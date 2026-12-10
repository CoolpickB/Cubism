package dev.cubism.neoforge.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.client.render.CubeShade;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.CardinalLighting;
import net.neoforged.neoforge.client.model.ao.EnhancedBlockModelLighter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The enhanced lighting of NeoForge, on by default, replaces the methods of the vanilla lighter that BlockModelLighterMixin
 * shades, so a top and a side face that meet over an edge kept their different shades. Flat lighting reads the table here.
 */
@Mixin(EnhancedBlockModelLighter.class)
public abstract class EnhancedBlockModelLighterMixin {
	@WrapOperation(
		method = "prepareQuadFlat",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/BlockAndTintGetter;cardinalLighting()Lnet/minecraft/world/level/CardinalLighting;")
	)
	private CardinalLighting cubism$shadeOverEdge(BlockAndTintGetter level, Operation<CardinalLighting> original, @Local(argsOnly = true) BlockPos pos) {
		return CubeShade.at(original.call(level), pos);
	}
}
