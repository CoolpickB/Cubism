package dev.cubism.client.compat.sodium.mixin;

import dev.cubism.client.compat.sodium.SeamFaces;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.FallbackVisibleChunkCollector;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.VisibleChunkCollector;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sodium 在围绕相机的圆柱中绘制区段，该圆柱在管理器的坐标系中直立。对于折叠面，
 * 该坐标系相对相机面是旋转的，因此在棱附近它的圆柱会超出相机面的圆柱。
 * 后备列表是相机位于关卡高度之外时 Sodium 构建的列表，大多数折叠面就是这种情况。
 * 两种遍历也都会告诉 Voxy 该区段可见，Voxy 会在那里隐藏其细节层级，因此
 * 仅从列表中剔除的区段将什么都不显示。
 */
@Mixin(value = {VisibleChunkCollector.class, FallbackVisibleChunkCollector.class}, remap = false)
public abstract class VisibleChunkCollectorMixin {
	@Inject(method = "visit(III)V", at = @At("HEAD"), cancellable = true)
	private void cubism$cylinderOfCameraFace(int x, int y, int z, CallbackInfo ci) {
		if (SeamFaces.outsideCameraCylinder(x, y, z)) {
			ci.cancel();
		}
	}
}
