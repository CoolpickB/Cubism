package dev.cubism.client.mixin.render;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.client.debug.LoadTraceClient;
import dev.cubism.client.CubeFlight;
import dev.cubism.client.SeamClient;
import dev.cubism.client.render.CubeSky;
import dev.cubism.client.render.SeamRenderer;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelExtractor.class)
public abstract class LevelExtractorMixin {
	@Shadow @Final private LevelRenderer levelRenderer;
	@Shadow private ClientLevel level;

	@ModifyExpressionValue(method = "extract", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/SectionUpdateTracker$SectionDirtyState;isDirty()Z"))
	private boolean cubism$keepSeamMesh(boolean dirty, @Local SectionRenderDispatcher.RenderSection section, @Local SectionUpdateTracker.SectionDirtyState dirtyState) {
		if (dirty && SeamRenderer.keepsSeamMesh(section)) {
			dirtyState.setNotDirty();
			return false;
		}
		return dirty;
	}

	/**
	 * 方块变化将区段标记为脏时为 true。接缝区段会优先重建这些区段，因为光照更新可以等待，
	 * 而变化的方块需要立即显示。移动到相邻面的活塞方块在那里是方块实体，
	 * 它曾只在重建之后、移动结束时才显示。
	 */
	@Unique private boolean cubism$blockChanging;

	@Inject(method = {"blockChanged", "setBlocksDirty"}, at = @At("HEAD"))
	private void cubism$startBlockChange(CallbackInfo ci) {
		this.cubism$blockChanging = true;
	}

	@Inject(method = {"blockChanged", "setBlocksDirty"}, at = @At("RETURN"))
	private void cubism$endBlockChange(CallbackInfo ci) {
		this.cubism$blockChanging = false;
	}

	/** 接缝区段中的方块和光照变化也会到达此方法，但原版只知道它自己的视图区域。 */
	@Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"))
	private void cubism$markSeamDirty(int sectionX, int sectionY, int sectionZ, boolean playerChanged, CallbackInfo ci) {
		boolean urgent = playerChanged || this.cubism$blockChanging;
		LoadTraceClient.count("dirty.sections");
		SeamRenderer.markDirty(sectionX, sectionY, sectionZ, urgent);
		// 有 Sodium 时，由其重建来标记接缝另一侧的区段（参见 SodiumWorldRendererMixin）。
		if (!SeamClient.SODIUM) {
			SeamRenderer.markAcrossSeamDirty(sectionX, sectionY, sectionZ, urgent);
		}
	}

	/**
	 * 着色器效果读取的立方体坐标系，在天空之前设置。在没有天空的关卡中（例如游戏启动时所在的下界），
	 * 原版不会创建天空渲染器，因此天空提取无法在那里设置它。
	 */
	@Inject(method = "extract", at = @At("HEAD"))
	private void cubism$setCubeFrame(DeltaTracker deltaTracker, Camera camera, float worldPartialTicks, CallbackInfo ci) {
		if (this.level == null) {
			return;
		}
		SeamLayout layout = SeamLayout.of(this.level);
		Entity body = camera.entity();
		Vec3 focus = body == null ? camera.position() : CubeFlight.timeFocus(body, worldPartialTicks);
		CubeSky.setSurfaceUp(layout, focus);
		if (layout != null) {
			Vector3f viewUp = new Vector3f(0.0F, 1.0F, 0.0F);
			if (body != null) {
				CubeFlight.viewFrame(body, worldPartialTicks).transform(viewUp);
			}
			CubeSky.setCubeFrame(layout, camera.position(), viewUp);
		} else {
			CubeSky.setFlatScroll(camera.position());
		}
	}

	@Inject(method = "extractVisibleBlockEntities", at = @At("TAIL"))
	private void cubism$extractSeamBlockEntities(Camera camera, float deltaPartialTick, LevelRenderState levelRenderState, CallbackInfo ci) {
		SeamRenderer.extractPastCulling(() -> SeamRenderer.extractBlockEntities(
			this.levelRenderer.blockEntityRenderDispatcher(), camera.position(), deltaPartialTick, levelRenderState.blockEntityRenderStates
		));
	}

	@Inject(method = "isEntityVisible", at = @At("HEAD"), cancellable = true)
	private void cubism$skipOtherRegion(
		Entity entity, Frustum frustum, double camX, double camY, double camZ, float partialTicks, long chunkFadeDuration, CallbackInfoReturnable<Boolean> cir
	) {
		if (SeamRenderer.inOtherRegion(entity, camX, camZ) || SeamRenderer.torn(entity)) {
			cir.setReturnValue(false);
		}
	}

	/**
	 * 原版会隐藏实体，直到其所在区段编译完成。跨越之后，玩家所在的区段要等待在新区域中编译，
	 * 玩家会在这几帧中消失。
	 */
	@WrapOperation(method = "isEntityVisible", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;isSectionCompiledAndVisible(Lnet/minecraft/core/BlockPos;J)Z"))
	private boolean cubism$showPlayerWhileCompiling(
		LevelRenderer renderer, BlockPos pos, long chunkFadeDuration, Operation<Boolean> original, @Local(argsOnly = true) Entity entity
	) {
		return original.call(renderer, pos, chunkFadeDuration) || SeamClient.layout != null && entity == Minecraft.getInstance().player;
	}

	@Inject(method = "extractVisibleEntities", at = @At("TAIL"))
	private void cubism$extractSeamEntities(Camera camera, Frustum frustum, DeltaTracker deltaTracker, LevelRenderState output, CallbackInfo ci) {
		SeamRenderer.extractEntities(
			this.level, this.levelRenderer.entityRenderDispatcher(), camera.position(), deltaTracker, output.entityRenderStates
		);
		output.lastEntityRenderStateCount = output.entityRenderStates.size();
	}

	// 跨接缝方块的破坏裂纹显示在相机旁边，而不是方块的存储位置。
	@WrapOperation(method = "extractBlockDestroyAnimation", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;distToCenterSqr(DDD)D"))
	private double cubism$crackDistanceAcrossSeam(BlockPos pos, double x, double y, double z, Operation<Double> original) {
		BlockPos shown = SeamClient.layout == null ? null : SeamInteraction.inRegionOf(SeamClient.layout, pos, (int) Math.floor(x));
		return original.call(shown == null ? pos : shown, x, y, z);
	}
}
