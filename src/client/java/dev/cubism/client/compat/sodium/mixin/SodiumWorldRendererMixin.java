package dev.cubism.client.compat.sodium.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuSampler;
import dev.cubism.client.SeamClient;
import dev.cubism.client.render.SeamRenderer;
import dev.cubism.client.compat.sodium.SeamFaces;
import net.caffeinemc.mods.sodium.client.SodiumClientMod;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTracker;
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTrackerHolder;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.SortBehavior;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.services.PlatformRuntimeInformation;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.oit.OitStage;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 为 Sodium 的每个面区域提供一个区段管理器，将区块和重建请求路由到其所在面的管理器，并把
 * 相机面旁边的面折叠到接缝另一侧绘制。仅在有接缝的世界中生效。
 */
@Mixin(value = SodiumWorldRenderer.class, remap = false)
public abstract class SodiumWorldRendererMixin {
	@Shadow private Minecraft client;
	@Shadow private ClientLevel level;
	@Shadow private int renderDistance;
	@Shadow private Vector3d lastCameraPos;
	@Shadow private FogParameters lastFogParameters;
	@Shadow private boolean useTranslucencySorting;
	@Shadow private RenderSectionManager renderSectionManager;
	@Shadow private UniformBufferManager uniformBufferManager;

	@Shadow private void deleteRendererState() {}

	@Shadow public void reload() {}

	@Inject(method = "initRenderer", at = @At("HEAD"), cancellable = true)
	private void cubism$initFaces(CallbackInfo ci) {
		if (SeamClient.layout == null) {
			return;
		}
		this.deleteRendererState();
		this.useTranslucencySorting = !PlatformRuntimeInformation.getInstance().isDevelopmentEnvironment()
			|| SodiumClientMod.options().debug.terrainSortingEnabled;
		SortBehavior sort = this.useTranslucencySorting ? SortBehavior.DYNAMIC_DEFER_NEARBY_ZERO_FRAMES : SortBehavior.OFF;
		this.renderDistance = this.client.options.getEffectiveRenderDistance();
		int face = SeamFaces.faceOfCamera(this.client.gameRenderer.mainCamera());
		SeamFaces.start(this.level, this.renderDistance, sort, face);
		this.renderSectionManager = SeamFaces.manager(face);
		this.uniformBufferManager = SeamFaces.uniforms(face);
		ChunkTracker tracker = ChunkTrackerHolder.get(this.level);
		ChunkTracker.forEachChunk(tracker.getReadyChunks(), (x, z) -> SeamFaces.manager(SeamFaces.faceOfChunk(x)).onChunkAdded(x, z));
		ci.cancel();
	}

	@Inject(method = "deleteRendererState", at = @At("HEAD"))
	private void cubism$deleteFaces(CallbackInfo ci) {
		SeamFaces.destroyAllBut(this.renderSectionManager);
	}

	@Inject(method = "processChunkEvents", at = @At("HEAD"), cancellable = true)
	private void cubism$routeChunkEvents(CallbackInfo ci) {
		if (!SeamFaces.active()) {
			return;
		}
		SeamFaces.forEachManager(RenderSectionManager::beforeSectionUpdates);
		ChunkTrackerHolder.get(this.level).forEachEvent(
			(x, z) -> SeamFaces.manager(SeamFaces.faceOfChunk(x)).onChunkAdded(x, z),
			(x, z) -> {
				RenderSectionManager manager = SeamFaces.existing(SeamFaces.faceOfChunk(x));
				if (manager != null) {
					manager.onChunkRemoved(x, z);
				}
			});
		ci.cancel();
	}

	@Inject(method = "setupTerrain", at = @At("HEAD"))
	private void cubism$swapPrimary(Camera camera, Viewport viewport, FogParameters fog, boolean occlusion, boolean immediately,
		Matrix4f cullMatrix, CallbackInfo ci) {
		if (SeamClient.layout == null) {
			return;
		}
		if (!SeamFaces.active()) {
			this.reload();
		}
		int face = SeamFaces.faceOfCamera(camera);
		if (face != SeamFaces.primary()) {
			SeamFaces.setPrimary(face);
			this.renderSectionManager = SeamFaces.manager(face);
			this.uniformBufferManager = SeamFaces.uniforms(face);
			SeamFaces.beginShadowScope();
			this.renderSectionManager.notifyChangedCamera();
			this.lastCameraPos = null;
		}
	}

	@Inject(method = "setupTerrain", at = @At("TAIL"))
	private void cubism$driveFaces(Camera camera, Viewport viewport, FogParameters fog, boolean occlusion, boolean immediately,
		Matrix4f cullMatrix, CallbackInfo ci) {
		if (SeamFaces.active()) {
			SeamFaces.drive(camera, viewport, fog, occlusion, immediately, cullMatrix, immediately ? this.renderDistance : 1);
		}
	}

	@Inject(method = "prepareChunkRendering", at = @At("TAIL"))
	private void cubism$prepareFaces(ChunkRenderMatrices matrices, double x, double y, double z, CallbackInfo ci) {
		if (SeamFaces.active()) {
			SeamFaces.prepareRendering(matrices, this.useTranslucencySorting);
		}
	}

	/** 其他面在最近的相机面之前绘制它们的水，这样相机面的水就不会遮住它们的水。 */
	@Inject(method = "drawChunkLayer", at = @At("HEAD"))
	private void cubism$drawFacesWater(RenderPass pass, ChunkSectionLayerGroup group, ChunkRenderMatrices matrices, double x, double y, double z,
		GpuSampler sampler, @Nullable OitStage stage, CallbackInfo ci) {
		if (SeamFaces.active() && group == ChunkSectionLayerGroup.TRANSLUCENT) {
			SeamFaces.draw(pass, group, matrices, sampler, stage, this.lastFogParameters, this.useTranslucencySorting);
		}
	}

	@Inject(method = "drawChunkLayer", at = @At("TAIL"))
	private void cubism$drawFaces(RenderPass pass, ChunkSectionLayerGroup group, ChunkRenderMatrices matrices, double x, double y, double z,
		GpuSampler sampler, @Nullable OitStage stage, CallbackInfo ci) {
		if (SeamFaces.active() && group != ChunkSectionLayerGroup.TRANSLUCENT) {
			SeamFaces.draw(pass, group, matrices, sampler, stage, this.lastFogParameters, this.useTranslucencySorting);
		}
	}

	@Inject(method = "endFrame", at = @At("TAIL"))
	private void cubism$endFaces(CallbackInfo ci) {
		if (SeamFaces.active()) {
			SeamFaces.endFrame();
		}
	}

	@Inject(method = "scheduleTerrainUpdate", at = @At("TAIL"))
	private void cubism$dirtyFaces(CallbackInfo ci) {
		if (SeamFaces.active()) {
			SeamFaces.forEachManager(RenderSectionManager::markGraphDirty);
		}
	}

	/**
	 * Sodium 用自己的方块变更处理替换了原版的，它会来到这里，而不经过 setSectionDirty。
	 * 接缝另一侧的区段也在这里被标记，否则在对角线处破坏方块后，下一个面的方块不会显示
	 * 被暴露出来的侧面，后面的地形就会透出来。
	 */
	@Inject(method = "scheduleRebuildForChunk", at = @At("HEAD"), cancellable = true)
	private void cubism$routeRebuild(int x, int y, int z, boolean playerChanged, CallbackInfo ci) {
		SeamRenderer.markAcrossSeamDirty(x, y, z, playerChanged);
		if (SeamFaces.active()) {
			SeamFaces.manager(SeamFaces.faceOfChunk(x)).scheduleRebuild(x, y, z, playerChanged);
			ci.cancel();
		}
	}

	@Inject(method = "isSectionReady", at = @At("HEAD"), cancellable = true)
	private void cubism$routeReady(int x, int y, int z, CallbackInfoReturnable<Boolean> cir) {
		if (SeamFaces.active()) {
			RenderSectionManager manager = SeamFaces.existing(SeamFaces.faceOfChunk(x));
			cir.setReturnValue(manager != null && manager.isSectionBuilt(x, y, z));
		}
	}

	@Inject(method = "extractBlockEntities", at = @At("HEAD"))
	private void cubism$clearBlockEntityMotions(Camera camera, float tickDelta, it.unimi.dsi.fastutil.longs.Long2ObjectMap<?> progression,
		net.minecraft.client.renderer.state.level.LevelRenderState state, CallbackInfo ci) {
		dev.cubism.client.render.SeamRenderer.clearBlockEntityMotions();
	}

	@Inject(method = "extractBlockEntities", at = @At("TAIL"))
	private void cubism$extractFaceBlockEntities(Camera camera, float tickDelta, it.unimi.dsi.fastutil.longs.Long2ObjectMap<?> progression,
		net.minecraft.client.renderer.state.level.LevelRenderState state, CallbackInfo ci) {
		if (SeamFaces.active()) {
			dev.cubism.client.render.SeamRenderer.extractPastCulling(() -> SeamFaces.extractBlockEntities(camera, tickDelta, state));
		}
	}
}
