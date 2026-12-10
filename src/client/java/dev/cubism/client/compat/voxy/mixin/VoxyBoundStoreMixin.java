package dev.cubism.client.compat.voxy.mixin;

import dev.cubism.client.ClientConfig;
import dev.cubism.client.compat.voxy.VoxyFaces;
import me.cortex.voxy.client.core.IVoxyRenderSystemHolder;
import me.cortex.voxy.client.core.VoxyRenderSystem;
import me.cortex.voxy.client.core.rendering.bounding.StreamedBoundStore;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Voxy 把 Sodium 绘制的区段收集到一个集合中，并在任何 Sodium 管理器构建其列表时清空它。
 * 立方体每个面有一个管理器，因此每个面都有自己的集合，由该面的管理器填充和清空。
 */
@Mixin(value = StreamedBoundStore.class, remap = false)
public abstract class VoxyBoundStoreMixin {
	@Shadow
	private boolean didChange;

	@Inject(method = "reset", at = @At("HEAD"), cancellable = true)
	private void cubism$resetFace(CallbackInfo ci) {
		StreamedBoundStore face = this.cubism$faceStore();
		if (face != null) {
			face.reset();
			ci.cancel();
		}
	}

	@Inject(method = "put", at = @At("HEAD"), cancellable = true)
	private void cubism$putFace(long pos, CallbackInfo ci) {
		if (ClientConfig.voxyHide == 0) {
			ci.cancel();
			return;
		}
		// Voxy 只在重置之后立即放入，重置会上传该集合。在两次重置之间加载的区块也会放入。
		this.didChange = true;
		StreamedBoundStore face = this.cubism$faceStore();
		if (face != null) {
			face.put(pos);
			ci.cancel();
		}
	}

	/** 当这是 Voxy 的共享集合时为当前面的集合，否则为 null。 */
	private StreamedBoundStore cubism$faceStore() {
		VoxyRenderSystem system = IVoxyRenderSystemHolder.getNullable();
		if (system == null || system.visbleSectionStream != (Object) this || !VoxyFaces.active()) {
			return null;
		}
		return VoxyFaces.store(system);
	}
}
