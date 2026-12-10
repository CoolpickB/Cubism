package dev.cubism.client.compat.sodium.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import net.caffeinemc.mods.sodium.client.render.chunk.ShaderChunkRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ShaderChunkRenderer.class, remap = false)
public abstract class ShaderChunkRendererMixin {
	/** 在那里构建的第二个布局是光照组。经过修补的地形着色器会混合另外四张光照贴图，参见 TerrainShaderPatch。 */
	@WrapOperation(
		method = "<clinit>",
		at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/pipeline/BindGroupLayout$Builder;build()Lcom/mojang/renderpearl/api/pipeline/BindGroupLayout;", ordinal = 1)
	)
	private static BindGroupLayout cubism$lightGroup(BindGroupLayout.Builder builder, Operation<BindGroupLayout> original) {
		builder.withUniform("u_LightTex1", UniformType.COMBINED_IMAGE_SAMPLER);
		builder.withUniform("u_LightTex2", UniformType.COMBINED_IMAGE_SAMPLER);
		builder.withUniform("u_LightTex3", UniformType.COMBINED_IMAGE_SAMPLER);
		builder.withUniform("u_LightTex4", UniformType.COMBINED_IMAGE_SAMPLER);
		builder.withUniform("CubismLightBlend", UniformType.UNIFORM_BUFFER);
		return original.call(builder);
	}
}
