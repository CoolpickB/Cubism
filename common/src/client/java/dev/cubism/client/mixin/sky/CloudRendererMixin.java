package dev.cubism.client.mixin.sky;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import dev.cubism.client.SeamClient;
import dev.cubism.client.render.CubeClouds;
import dev.cubism.client.render.CubeSky;
import dev.cubism.time.CubeTime;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(CloudRenderer.class)
public abstract class CloudRendererMixin {
	@WrapOperation(method = "render(Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/blaze3d/pipeline/RenderPipeline;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/DynamicGpuData;writeTransform(Lorg/joml/Matrix4f;)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"))
	private GpuBufferSlice cubism$placeLayer(DynamicGpuData uniforms, Matrix4f modelView, Operation<GpuBufferSlice> original) {
		CubeClouds.Placement placement = CubeClouds.placement(this);
		if (placement == null) {
			return original.call(uniforms, modelView);
		}
		// A negative color modulator tells the cloud shader to cut the layer at the wedge of its face, and to fade it out
		// at the distance in Y. The shader lights each cloud by the sun at its place on the cube, as the planet is lit,
		// with the rounded core of half size w: on the ground against the sun at the camera, from orbit (z) alone. The
		// texture matrix turns the face frame into the cube frame, and its column 3 is the direction toward the sun.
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

	/**
	 * In the cube, one cloud layer per face, which fold over the edges, in place of the one flat layer of vanilla. The
	 * layers are cloud renderers too, and they have a placement, so they prepare and draw as vanilla does.
	 */
	@WrapMethod(method = "prepare(ILnet/minecraft/client/CloudStatus;FILnet/minecraft/world/phys/Vec3;JF)V")
	private void cubism$prepareCubeClouds(
		int color, CloudStatus status, float bottomY, int range, Vec3 camera, long gameTime, float partialTicks, Operation<Void> original
	) {
		if (CubeClouds.placement(this) != null || !CubeClouds.prepare(SeamClient.layout, color, status, bottomY, range, camera, gameTime, partialTicks)) {
			original.call(color, status, bottomY, range, camera, gameTime, partialTicks);
		}
	}

	@WrapMethod(method = "render(Lnet/minecraft/client/CloudStatus;Lcom/mojang/renderpearl/api/commands/RenderPass;)V")
	private void cubism$renderCubeClouds(CloudStatus status, RenderPass renderPass, Operation<Void> original) {
		if (CubeClouds.placement(this) == null && CubeClouds.active()) {
			CubeClouds.forEachShown(layer -> layer.render(status, renderPass));
		} else {
			original.call(status, renderPass);
		}
	}
}
