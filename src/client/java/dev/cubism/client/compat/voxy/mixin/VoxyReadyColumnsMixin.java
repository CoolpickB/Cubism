package dev.cubism.client.compat.voxy.mixin;

import dev.cubism.client.ClientConfig;
import dev.cubism.client.compat.sodium.SeamFaces;
import dev.cubism.client.compat.voxy.VoxyFaces;
import me.cortex.voxy.client.core.rendering.bounding.StreamedBoundStore;
import me.cortex.voxy.client.core.IVoxyRenderSystemHolder;
import me.cortex.voxy.client.core.VoxyRenderSystem;
import me.cortex.voxy.client.core.util.IrisUtil;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.storage.SectionStorage;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 对于在 Sodium 绘制距离内加载的区块，Voxy 还没有细节层级，因此它会存储该区块并
 * 显示其细节层级（在若干帧内逐步细化），直到 Sodium 构建该区块。这类区块中
 * Sodium 尚未构建的区段也会隐藏细节层级，因此该区块只显示其方块。Sodium 在列出要绘制的内容时
 * 不会访问这些区段，所以在这里找出它们。在绘制距离之外加载的区块，或 Voxy
 * 在之前访问中存储过的区块，已经具有精细的细节层级，因此会保留它，直到 Sodium 构建该区块。
 */
@Mixin(value = RenderSectionManager.class, remap = false)
public abstract class VoxyReadyColumnsMixin {
	@Shadow
	@Final
	private ClientLevel level;

	@Shadow
	@Final
	private SectionStorage renderSections;

	/** 在绘制距离内加载且仍有区段待构建的区块。 */
	@Unique
	private final LongOpenHashSet cubism$fresh = new LongOpenHashSet();

	@Shadow
	protected abstract float getSearchDistance(FogParameters fogParameters);

	@Inject(method = "onChunkAdded", at = @At("HEAD"))
	private void cubism$added(int x, int z, CallbackInfo ci) {
		VoxyRenderSystem system = IVoxyRenderSystemHolder.getNullable();
		LevelChunk chunk = this.level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
		if (system == null || system.visbleSectionStream == null || chunk == null || ClientConfig.voxyHide < 2) {
			return;
		}
		// Voxy 已存储其顶部区段（来自之前访问）的区块已经显示精细的细节层级，
		// 并会保留到 Sodium 构建该区块。棱处区块中间的柱可能完全位于
		// 对角线之外，那里的存储只有空气，这样的区块在 Sodium 构建它之前什么都不显示。
		int minY = this.level.getMinSectionY();
		int top = this.level.getMaxSectionY();
		while (top >= minY && chunk.getSection(top - minY).hasOnlyAir()) {
			top--;
		}
		if (top < minY || VoxyFaces.storedBefore(x, top, z)) {
			return;
		}
		this.cubism$fresh.add(ChunkPos.pack(x, z));
		// Voxy 一旦存储该区块就会显示它，而该集合只在 Sodium 下次构建其列表时才会重新填充。
		StreamedBoundStore store = VoxyFaces.active() ? VoxyFaces.store(system, SeamFaces.faceOfChunk(x)) : system.visbleSectionStream;
		for (int y = minY; y <= this.level.getMaxSectionY(); y++) {
			if (!chunk.getSection(y - minY).hasOnlyAir()) {
				store.put(SectionPos.asLong(x, y, z));
			}
		}
	}

	@Inject(method = "onChunkRemoved", at = @At("HEAD"))
	private void cubism$removed(int x, int z, CallbackInfo ci) {
		this.cubism$fresh.remove(ChunkPos.pack(x, z));
	}

	@Inject(method = "renderOutOfGraph", at = @At("TAIL"))
	private void cubism$outOfGraph(Viewport viewport, FogParameters fogParameters, CallbackInfo ci) {
		this.cubism$hideUnbuilt(viewport, fogParameters);
	}

	@Inject(
		method = "readRenderListFromTree",
		at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/lists/VisibleChunkCollector;createRenderLists(Lnet/caffeinemc/mods/sodium/client/render/viewport/Viewport;)Lnet/caffeinemc/mods/sodium/client/render/chunk/lists/SortedRenderLists;")
	)
	private void cubism$fromTree(Viewport viewport, FogParameters fogParameters, CallbackInfo ci) {
		this.cubism$hideUnbuilt(viewport, fogParameters);
	}

	private void cubism$hideUnbuilt(Viewport viewport, FogParameters fogParameters) {
		VoxyRenderSystem system = IVoxyRenderSystemHolder.getNullable();
		if (system == null || system.visbleSectionStream == null || IrisUtil.irisShadowActive() || ClientConfig.voxyHide < 2) {
			return;
		}
		float distance = this.getSearchDistance(fogParameters);
		CameraTransform camera = viewport.getTransform();
		int minY = this.level.getMinSectionY();
		int maxY = this.level.getMaxSectionY();
		LongIterator columns = this.cubism$fresh.iterator();
		while (columns.hasNext()) {
			long column = columns.nextLong();
			int x = ChunkPos.getX(column);
			int z = ChunkPos.getZ(column);
			// 与 Sodium 在绘制每个区段之前进行的圆柱检测相同。
			float dx = nearestToZero((x << 4) - camera.intX - 1, (x << 4) - camera.intX + 17) - camera.fracX;
			float dz = nearestToZero((z << 4) - camera.intZ - 1, (z << 4) - camera.intZ + 17) - camera.fracZ;
			LevelChunk chunk = this.level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
			if (dx * dx + dz * dz >= distance * distance || chunk == null) {
				columns.remove();
				continue;
			}
			boolean unbuilt = false;
			for (int y = minY; y <= maxY; y++) {
				if (chunk.getSection(y - minY).hasOnlyAir()) {
					continue;
				}
				RenderSection section = this.renderSections.getConsistent(SectionPos.asLong(x, y, z));
				if (section == null || section.isBuilt()) {
					continue;
				}
				unbuilt = true;
				system.visbleSectionStream.put(SectionPos.asLong(x, y, z));
			}
			if (!unbuilt) {
				columns.remove();
			}
		}
	}

	private static int nearestToZero(int min, int max) {
		return min > 0 ? min : max < 0 ? max : 0;
	}
}
