package dev.cubism.client.compat.sodium.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.sodium.SeamFaces;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.AsyncCameraTimingControl;
import net.minecraft.client.Camera;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 当相机在一帧内移动超过 32 个方块时，Sodium 会在不进行遮挡剔除的情况下绘制该帧，低于 20 时恢复
 * 剔除。它从相机读取步长，而相机的存储坐标在棱处会从一个面区域跳到下一个面区域。
 * 每个管理器都从相机在其自身面坐标系中的位置测量步长，该位置在跨越棱时连续
 * 移动。阈值与 {@link AsyncCameraTimingControl} 的相同。
 */
@Mixin(RenderSectionManager.class)
public abstract class RenderSectionManagerMixin {
	@Shadow private Vector3dc cameraPosition;
	@Unique private Vector3d cubism$previous;
	@Unique private boolean cubism$sync;

	@WrapOperation(method = "finalizeRenderLists", at = @At(value = "INVOKE",
		target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/occlusion/AsyncCameraTimingControl;getShouldRenderSync(Lnet/minecraft/client/Camera;)Z"))
	private boolean cubism$stepInFaceFrame(AsyncCameraTimingControl control, Camera camera, Operation<Boolean> original) {
		if (SeamClient.layout == null || this.cameraPosition == null) {
			return original.call(control, camera);
		}
		Vector3d now = new Vector3d(this.cameraPosition);
		if (this.cubism$previous == null) {
			this.cubism$previous = now;
		}
		double step = Math.max(Math.abs(now.x - this.cubism$previous.x),
			Math.max(Math.abs(now.y - this.cubism$previous.y), Math.abs(now.z - this.cubism$previous.z)));
		if (this.cubism$sync && step <= 20.0) {
			this.cubism$sync = false;
		}
		if (!this.cubism$sync && step >= 32.0) {
			this.cubism$sync = true;
		}
		this.cubism$previous = now;
		return this.cubism$sync;
	}

	/** 渲染列表紧随此调用之后。{@link VisibleChunkCollectorMixin} 用这个距离测量它们。 */
	@WrapOperation(method = {"readRenderListFromTree", "renderOutOfGraph"}, at = @At(value = "INVOKE",
		target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/RenderSectionManager;getSearchDistance(Lnet/caffeinemc/mods/sodium/client/util/FogParameters;)F"))
	private float cubism$keepSearchDistance(RenderSectionManager manager, FogParameters fog, Operation<Float> original) {
		float distance = original.call(manager, fog);
		SeamFaces.setSearchDistance(distance);
		return distance;
	}
}
