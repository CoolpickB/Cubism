package dev.cubism.client.compat.distanthorizons.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.seibel.distanthorizons.core.dataObjects.transformers.FullDataToRenderDataTransformer;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.IClientLevelWrapper;
import dev.cubism.client.SeamClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * DH's cave culling fills the dark air under the ground of a column, which no one sees from above. On the cube the
 * ground along an edge faces the next face, and its sides showed as holes through the sea there. DH leaves cave culling
 * off in a level with a ceiling, so the cube counts as one.
 */
@Mixin(value = FullDataToRenderDataTransformer.class, remap = false)
abstract class CaveCullingMixin {
	@WrapOperation(method = "setRenderColumnView", at = @At(value = "INVOKE", target = "Lcom/seibel/distanthorizons/core/wrapperInterfaces/world/IClientLevelWrapper;hasCeiling()Z"))
	private static boolean cubism$noCaveCulling(IClientLevelWrapper level, Operation<Boolean> original) {
		return SeamClient.layout != null || original.call(level);
	}
}
