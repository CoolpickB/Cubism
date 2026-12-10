package dev.cubism.client.mixin.sky;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import dev.cubism.client.SeamClient;
import dev.cubism.client.render.CubeClouds;
import dev.cubism.client.render.CubeSky;
import dev.cubism.time.CubeTime;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.client.renderer.DynamicGpuData;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(CloudRenderer.class)
public abstract class CloudRendererMixin {
	@WrapOperation(method = "render(Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/DynamicGpuData;writeTransform(Lorg/joml/Matrix4f;)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"))
	private GpuBufferSlice cubism$placeLayer(DynamicGpuData uniforms, Matrix4f modelView, Operation<GpuBufferSlice> original) {
		CubeClouds.Placement placement = CubeClouds.placement(this);
		if (placement == null) {
			return original.call(uniforms, modelView);
		}
		// 负的颜色调制值告诉云着色器在其所在面的楔形处裁切云层，并在 Y 方向的距离上
		// 使其淡出。着色器按每片云在立方体上所处位置的太阳来照亮它，与行星的光照方式相同，
		// 使用半尺寸为 w 的圆角核心：在地面上以相机处的太阳为准，在轨道上仅以 (z) 为准。
		// 纹理矩阵把面坐标系变换为立方体坐标系，其第 3 列是朝向太阳的方向。
		SeamLayout layout = SeamClient.layout;
		Matrix4f toCube = new Matrix4f();
		float inner = 0.0F;
		if (layout != null) {
			int[] m = layout.rotation(placement.face());
			for (int row = 0; row < 3; row++) {
				for (int column = 0; column < 3; column++) {
					toCube.setRowColumn(row, column, m[row * 3 + column]);
				}
			}
			toCube.setColumn(3, new Vector4f(CubeSky.sun(), 1.0F));
			inner = layout.radius - CubeTime.EDGE_BLEND;
		}
		Vector4f cube = new Vector4f(-1.0F, CubeClouds.fadeEnd(), CubeSky.orbit(), inner);
		return uniforms.writeTransform(new Matrix4f(modelView).mul(placement.rotation()), cube, placement.cameraInFace(), toCube);
	}

	/** OIT 通道在绘制云之前复制主深度。只有第一层复制它，否则会擦除其他层。 */
	@WrapOperation(method = "renderOit", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/RenderPass;draw(IIII)V"))
	private void cubism$copyDepthOnce(RenderPass renderPass, int vertices, int instances, int firstVertex, int firstInstance, Operation<Void> original) {
		if (CubeClouds.copiesDepth(this)) {
			original.call(renderPass, vertices, instances, firstVertex, firstInstance);
		}
	}
}
