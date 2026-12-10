package dev.cubism.client.mixin.render;

import dev.cubism.client.debug.LoadTraceClient;
import dev.cubism.client.render.SeamRenderer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 原版视图区域中移动到其他位置的区段会把其网格交给接缝渲染器，之后再交回。 */
@Mixin(SectionRenderDispatcher.RenderSection.class)
public abstract class RenderSectionMixin {
	@Shadow
	private volatile long sectionNode;

	@Shadow
	private void releaseSectionMesh(SectionMesh oldMesh) {
	}

	@Inject(method = "setSectionNode", at = @At("HEAD"))
	private void cubism$handMeshToSeam(long sectionNode, CallbackInfo ci) {
		LoadTraceClient.count("vanilla.sectionMoved");
		SeamRenderer.onVanillaSectionMoving((SectionRenderDispatcher.RenderSection) (Object) this, sectionNode);
	}

	@Inject(method = "setSectionNode", at = @At("TAIL"))
	private void cubism$takeMeshFromSeam(long sectionNode, CallbackInfo ci) {
		SeamRenderer.onVanillaSectionMoved((SectionRenderDispatcher.RenderSection) (Object) this);
	}

	@ModifyVariable(method = "createVertexSorting", at = @At("HEAD"), argsOnly = true)
	private Vec3 cubism$sortInFace(Vec3 cameraPos, SectionPos sectionPos, Vec3 unused) {
		return SeamRenderer.sortCamera(cameraPos, sectionPos.asLong());
	}

	/**
	 * 原版在缓冲区上传完成时安装网格，即使区段在编译之后已移动到其他位置也是如此。
	 * 于是网格会在新位置显示，直到下一次编译。移动后的接缝网格以其新面的运动方式绘制，
	 * 因此地形会短暂地旋转显示在天空中。
	 */
	@Inject(method = "checkSectionMesh", at = @At("HEAD"), cancellable = true)
	private void cubism$dropMovedMesh(CompiledSectionMesh mesh, CallbackInfo ci) {
		Long node = SeamRenderer.COMPILED_FOR.get(mesh);
		if (node != null && node != this.sectionNode) {
			this.releaseSectionMesh(mesh);
			ci.cancel();
		}
	}
}
