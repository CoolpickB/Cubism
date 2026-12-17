package dev.cubism.client.compat.iris.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import dev.cubism.client.compat.iris.IrisFaceFrame;
import dev.cubism.client.compat.iris.IrisFaceUniforms;
import net.irisshaders.iris.uniforms.buffer.FrameUniforms;
import net.irisshaders.iris.opengl.GlShaderBindings;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Gives a folded face the frame of its own face in the program of the pack, see {@link IrisFaceUniforms}. The frame
 * values reach the program here as loose uniforms.
 */
@Mixin(value = GlShaderBindings.class, remap = false)
public abstract class IrisShaderBindingsMixin {
	@Shadow
	@Final
	public int program;

	/** From Iris 1.12.4 a program can read the frame values from a buffer instead, see {@link IrisFaceFrame}. */
	@WrapOperation(method = "bind", at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/uniforms/buffer/FrameUniforms;snapshot()Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"), require = 0)
	private GpuBufferSlice cubism$faceFrameBuffer(FrameUniforms frame, Operation<GpuBufferSlice> original) {
		return IrisFaceFrame.slice(frame, original.call(frame));
	}

	@Inject(method = "bind", at = @At("RETURN"))
	private void cubism$faceFrame(CallbackInfo ci) {
		IrisFaceUniforms.onSetup(this.program);
	}
}
