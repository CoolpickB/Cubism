package dev.cubism.client.compat.iris.mixin;

import dev.cubism.client.compat.iris.IrisFaceUniforms;
import net.irisshaders.iris.opengl.GlShaderBindings;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在光影包的程序中，为折叠面提供其自身面的坐标系，参见 {@link IrisFaceUniforms}。
 * 这些坐标系的值在这里以零散 uniform 的形式传入程序。
 */
@Mixin(value = GlShaderBindings.class, remap = false)
public abstract class IrisShaderBindingsMixin {
	@Shadow
	@Final
	public int program;

	@Inject(method = "bind", at = @At("RETURN"))
	private void cubism$faceFrame(CallbackInfo ci) {
		IrisFaceUniforms.onSetup(this.program);
	}
}
