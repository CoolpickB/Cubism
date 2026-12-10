package dev.cubism.client.render;

import dev.cubism.client.debug.LoadTraceClient;
import dev.cubism.client.SeamClient;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import net.minecraft.client.renderer.GlobalSettingsUniform;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import dev.cubism.client.mixin.render.LevelExtractorAccessor;
import dev.cubism.client.mixin.render.RenderSectionAccessor;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 绘制服务端跨接缝发送的相邻面区块。每个相邻面 G 都以一个刚体变换绘制，该变换将 G 的存储坐标系映射到相机所在面
 * F 的存储坐标系上，因此 G 看起来像是沿共享的立方体棱折过来的。原版视野区域只覆盖相机周围的正方形，
 * 所以这些区段存放在这里。它们使用原版的编译队列和原版的地形绘制代码。
 */
public final class SeamRenderer {
	private static final int COMPILES_PER_FRAME = 16;

	private static final LongOpenHashSet chunks = new LongOpenHashSet();
	private static final LongOpenHashSet pendingChunks = new LongOpenHashSet();
	private static final Long2ObjectMap<SeamSection> sections = new Long2ObjectOpenHashMap<>();
	private static final LongLinkedOpenHashSet dirtySections = new LongLinkedOpenHashSet();
	/**
	 * 相机跨越接缝时更换所有者的网格，使新所有者编译期间地形依然显示。
	 * {@code handover} 保留接缝网格，直到原版视野区域在其位置上有区段为止。
	 * {@code adopted} 保留原版网格，直到其区块作为接缝区块到达这里为止。
	 */
	private static final Long2ObjectMap<SeamSection> handover = new Long2ObjectOpenHashMap<>();
	private static final Long2ObjectMap<SeamSection> adopted = new Long2ObjectOpenHashMap<>();
	/** 被保留的网格若在这么多帧内找不到新所有者，就会被释放。 */
	private static final int KEEP_FRAMES = 200;
	private static int frame;
	private static int lastCameraFace = -1;
	/**
	 * 接收了接缝网格的原版区段，以及接收时的帧。原版会在区块到达几帧之后才将区段加入其可见列表，
	 * 因此在那之前由接缝阶段绘制它。
	 */
	private static final Map<SectionRenderDispatcher.RenderSection, Integer> bridging = new IdentityHashMap<>();
	/**
	 * 为自身位置获得了已完成接缝网格的原版区段。服务端在跨越后移动区块中心时，原版会一次性重建新面的所有区段，
	 * 包括这些区段，导致前后几帧卡顿。它们的第一次重建会被跳过。见 {@link #keepsSeamMesh}。
	 */
	private static final Set<SectionRenderDispatcher.RenderSection> meshFromSeam = Collections.newSetFromMap(new IdentityHashMap<>());
	private static @Nullable SectionRenderDispatcher dispatcher;
	/** 当前帧的接缝绘制，每个有区段的相邻面一个。 */
	public static final List<SeamDraw> frameDraws = new ArrayList<>();

	/**
	 * 一个面的区段，以及将相机置于该面坐标系中的全局 uniform。地形着色器根据模型视图矩阵之前的位置计算雾，
	 * 因此相机在该面坐标系中必须精确，包括小数部分。若使用相机所在面的相机，折叠面的雾会在相机每跨过一个方块时
	 * 移动最多一个方块。
	 */
	public record SeamDraw(ChunkSectionsToRender sections, GpuBuffer globals, double distance) {}

	/** 本帧提供给全局 uniform 的内容，用于每个面的 uniform。见 {@link #keepGlobals}。 */
	private record FrameGlobals(int width, int height, double glintAlpha, long gameTime, float partialTicks, int menuBlurRadius, boolean useRgss) {}
	private static @Nullable FrameGlobals frameGlobals;
	private static final GlobalSettingsUniform[] faceGlobals = new GlobalSettingsUniform[SeamLayout.FACES.length];
	private static boolean writingFaceGlobals;

	/**
	 * 本帧中相机在每个区域坐标系中的位置，未绘制的区域为 null。半透明四边形按到相机的距离排序，而另一个面的区段
	 * 若以存储中的相机排序，其冰和水会以错误的顺序绘制。由编译线程读取。见 {@link #sortCamera}。
	 */
	private static volatile Vec3[] sortCameras = new Vec3[SeamLayout.SPACE + 1];
	private static @Nullable BlockPos lastSortBlock;

	/** 当前帧中每个接缝方块实体状态到相机坐标系的变换。 */
	private static final Map<BlockEntityRenderState, int[]> blockEntityMotions = new IdentityHashMap<>();
	/** 当前帧中另一个面区域的每个实体状态到相机坐标系的变换。 */
	private static final Map<EntityRenderState, int[]> entityMotions = new IdentityHashMap<>();

	private SeamRenderer() {}

	/**
	 * 每个已编译网格所对应的区段位置。使用弱键，因此网格被释放时会离开映射。
	 * 工作线程添加条目，同时渲染线程读取它们。
	 */
	public static final Map<CompiledSectionMesh, Long> COMPILED_FOR = Collections.synchronizedMap(new WeakHashMap<>());

	public static void onChunkLoaded(ChunkPos pos) {
		if (SeamClient.SODIUM) {
			return;
		}
		chunks.add(pos.pack());
		pendingChunks.add(pos.pack());
		// 相邻区块的边界面是在缺少某个区块的情况下构建的。
		markChunkDirty(pos.x() - 1, pos.z());
		markChunkDirty(pos.x() + 1, pos.z());
		markChunkDirty(pos.x(), pos.z() - 1);
		markChunkDirty(pos.x(), pos.z() + 1);
	}

	/**
	 * 在每个接触该区块的面中，将跨越该区块接缝的区段标记为脏。这些区段在其楔形边界处读取该区块的方块，
	 * 并且可能在该区块到达之前就已构建。
	 */
	public static void markAcrossSeamsDirty(ChunkPos pos) {
		SeamLayout layout = SeamClient.layout;
		ClientLevel level = Minecraft.getInstance().level;
		if (layout == null || level == null || !layout.inRegion(pos.getMiddleBlockX(), pos.getMiddleBlockZ())) {
			return;
		}
		int offset = layout.offsetX(layout.regionOfX(pos.getMiddleBlockX()));
		int[] owner = new int[3];
		LongOpenHashSet targets = new LongOpenHashSet();
		for (int x = pos.getMinBlockX(); x <= pos.getMaxBlockX(); x++) {
			for (int z = pos.getMinBlockZ(); z <= pos.getMaxBlockZ(); z++) {
				// 该列楔形边界之下的第一个方块，它属于相邻面。
				int y = layout.centerY + Math.max(Math.abs(x - offset), Math.abs(z)) - 1;
				if (y >= level.getMinY() && y <= level.getMaxY() && layout.ownerStorage(x, y, z, owner)) {
					targets.add(SectionPos.asLong(SectionPos.blockToSectionCoord(owner[0]), SectionPos.blockToSectionCoord(owner[1]), SectionPos.blockToSectionCoord(owner[2])));
				}
			}
		}
		LongIterator iterator = targets.iterator();
		while (iterator.hasNext()) {
			long node = iterator.nextLong();
			Minecraft.getInstance().levelExtractor.setSectionDirtyWithNeighbors(SectionPos.x(node), SectionPos.y(node), SectionPos.z(node));
		}
	}

	private static boolean markingAcross;
	private static final int[][] NO_RANGES = new int[0][];
	private static final Long2ObjectMap<int[][]> acrossRanges = new Long2ObjectOpenHashMap<>();

	/**
	 * 将跨越脏区段接缝的区段也标记为脏，因为它们依据其方块和光照来生成网格。只有楔形边界穿过的区段才有这样的
	 * 区段。区段中位于其楔形之外的部分（向外扩展一个方块）在每个所有者面中映射为一个盒子。该盒子在每个轴上可跨越
	 * 三个区段，因此其范围内的每个区段都会被标记。对角平面会切割楔形之外的部分，因此其范围由扩展后区段表面上的
	 * 所有方块得出，而不只是由角点得出：只包含一个角的部分仍会从该角沿棱延伸，进入所有者面的其他区段。
	 * 守卫用于阻止标记跨接缝反弹回来。
	 */
	public static void markAcrossSeamDirty(int sectionX, int sectionY, int sectionZ, boolean playerChanged) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || markingAcross) {
			return;
		}
		// 区块加载时，光照更新会多次标记相同的区段，而范围只取决于区段的位置，
		// 因此每个区段只计算一次。
		int[][] ranges = acrossRanges.computeIfAbsent(SectionPos.asLong(sectionX, sectionY, sectionZ), node -> rangesAcross(layout, sectionX, sectionY, sectionZ));
		if (ranges.length == 0) {
			return;
		}
		markingAcross = true;
		try {
			LevelExtractorAccessor extractor = (LevelExtractorAccessor) Minecraft.getInstance().levelExtractor;
			for (int[] range : ranges) {
				if (range == null) {
					continue;
				}
				for (int x = range[0]; x <= range[3]; x++) {
					for (int y = range[1]; y <= range[4]; y++) {
						for (int z = range[2]; z <= range[5]; z++) {
							extractor.cubism$setSectionDirty(x, y, z, playerChanged);
						}
					}
				}
			}
		} finally {
			markingAcross = false;
		}
	}

	/** 对每个所有者面，各轴上的最小和最大区段坐标；没有范围的区段则不含范围。 */
	private static int[][] rangesAcross(SeamLayout layout, int sectionX, int sectionY, int sectionZ) {
		int minX = SectionPos.sectionToBlockCoord(sectionX) - 1;
		int minY = SectionPos.sectionToBlockCoord(sectionY) - 1;
		int minZ = SectionPos.sectionToBlockCoord(sectionZ) - 1;
		int[] owner = new int[3];
		int outsideCorners = 0;
		for (int corner = 0; corner < 8; corner++) {
			if (outside(layout, minX + ((corner & 1) != 0 ? 17 : 0), minY + ((corner & 2) != 0 ? 17 : 0), minZ + ((corner & 4) != 0 ? 17 : 0), owner)) {
				outsideCorners++;
			}
		}
		// 楔形和盒子都是凸的，因此所有角点都在楔形内时整个盒子都在楔形内。所有角点
		// 和中心都在外部时，整个区段位于其楔形之外，不绘制任何内容。
		if (outsideCorners == 0 || outsideCorners == 8 && outside(layout, minX + 9, minY + 9, minZ + 9, owner)) {
			return NO_RANGES;
		}
		int[][] ranges = new int[SeamLayout.FACES.length][];
		for (int dx = 0; dx <= 17; dx++) {
			for (int dy = 0; dy <= 17; dy++) {
				boolean side = dx == 0 || dx == 17 || dy == 0 || dy == 17;
				for (int dz = 0; dz <= 17; dz += side ? 1 : 17) {
					if (!outside(layout, minX + dx, minY + dy, minZ + dz, owner)) {
						continue;
					}
					int face = layout.regionOfX(owner[0]);
					int[] range = ranges[face];
					if (range == null) {
						range = ranges[face] = new int[] {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
					}
					for (int axis = 0; axis < 3; axis++) {
						int section = SectionPos.blockToSectionCoord(owner[axis]);
						range[axis] = Math.min(range[axis], section);
						range[axis + 3] = Math.max(range[axis + 3], section);
					}
				}
			}
		}
		return ranges;
	}

	/** 当存储坐标位于其楔形之外时为 true，真实方块的位置写入 {@code owner}。 */
	private static boolean outside(SeamLayout layout, int x, int y, int z, int[] owner) {
		return layout.ownerStorage(x, y, z, owner) && (owner[0] != x || owner[1] != y || owner[2] != z);
	}

	public static void onChunkUnloaded(ChunkPos pos) {
		LoadTraceClient.count("seamChunk.unloaded");
		if (SeamClient.SODIUM) {
			return;
		}
		chunks.remove(pos.pack());
		pendingChunks.remove(pos.pack());
		for (long node : sectionNodes(pos.x(), pos.z())) {
			SeamSection section = sections.remove(node);
			if (section != null) {
				section.reset();
				dirtySections.remove(node);
			}
		}
	}

	/**
	 * 一个区块列的区段位置。一次跨越会同时移动数千个区块，因此区块按位置查找其区段，而不是扫描所有区段。
	 */
	private static long[] sectionNodes(int chunkX, int chunkZ) {
		ClientLevel level = Minecraft.getInstance().level;
		if (level == null) {
			return new long[0];
		}
		long[] nodes = new long[level.getSectionsCount()];
		for (int i = 0; i < nodes.length; i++) {
			nodes[i] = SectionPos.asLong(chunkX, level.getMinSectionY() + i, chunkZ);
		}
		return nodes;
	}

	/** 该区块现在位于原版视野区域中。在原版编译出自己的网格之前，其接缝网格会显示在那里。 */
	public static void onChunkMovedToVanilla(ChunkPos pos) {
		if (SeamClient.SODIUM) {
			return;
		}
		chunks.remove(pos.pack());
		pendingChunks.remove(pos.pack());
		ViewArea viewArea = Minecraft.getInstance().levelRenderer.viewArea();
		for (long node : sectionNodes(pos.x(), pos.z())) {
			SeamSection section = sections.remove(node);
			if (section == null) {
				continue;
			}
			dirtySections.remove(node);
			SectionRenderDispatcher.RenderSection target = viewArea == null ? null : viewArea.getRenderSectionAt(section.storageOrigin);
			if (!(section.getSectionMesh() instanceof CompiledSectionMesh)) {
				LoadTraceClient.count("toVanilla.noMesh");
				section.reset();
			} else if (target != null && target.getSectionNode() == node && target.getSectionMesh() == CompiledSectionMesh.UNCOMPILED) {
				LoadTraceClient.count("toVanilla.meshMoved");
				moveMesh(section, target);
				bridging.put(target, frame);
				meshFromSeam.add(target);
				section.reset();
			} else {
				LoadTraceClient.count("toVanilla.meshKept");
				keep(handover, node, section);
			}
		}
	}

	/**
	 * 该区块离开原版视野区域，进入接缝存储。视距较大时，许多原版区段在跨越前后保持其位置，
	 * 因此它们的网格在这里留给接缝渲染器，而不是在 {@link #onVanillaSectionMoving} 中。
	 */
	public static void onChunkMovedToSeam(ChunkPos pos) {
		if (SeamClient.SODIUM) {
			return;
		}
		ViewArea viewArea = Minecraft.getInstance().levelRenderer.viewArea();
		if (viewArea == null) {
			return;
		}
		for (int y = viewArea.minSectionY(); y < viewArea.minSectionY() + viewArea.sectionCount(); y++) {
			long node = SectionPos.asLong(pos.x(), y, pos.z());
			SectionRenderDispatcher.RenderSection section = viewArea.getRenderSectionAt(SectionPos.of(node).origin());
			if (section != null && section.getSectionNode() == node && section.getSectionMesh() instanceof CompiledSectionMesh && !sections.containsKey(node)) {
				SeamSection holder = new SeamSection(Minecraft.getInstance().levelRenderer.sectionRenderDispatcher(), node);
				LoadTraceClient.count("toSeam.meshAdopted");
				moveMesh(section, holder);
				keep(adopted, node, holder);
			}
		}
	}

	/**
	 * 当两个面在存储中相邻时，跨越前后的视野正方形会重叠。重叠部分中旧面的原版区段不会移动，原版也会立即停止
	 * 绘制它们，但它们的区块要等到几帧之后服务端移动区块中心时才会到达接缝存储。它们的网格现在就交给接缝渲染器，
	 * 这样旧面在这几帧中不会消失。
	 */
	private static void adoptOtherFaceSections(@Nullable ViewArea viewArea, SeamLayout layout, int cameraFace) {
		if (viewArea == null) {
			return;
		}
		SectionPos center = viewArea.getCameraSectionPos();
		int radius = viewArea.getViewDistance();
		for (int x = center.x() - radius; x <= center.x() + radius; x++) {
			if (layout.regionOfX(SectionPos.sectionToBlockCoord(x)) == cameraFace) {
				continue;
			}
			for (int z = center.z() - radius; z <= center.z() + radius; z++) {
				onChunkMovedToSeam(new ChunkPos(x, z));
			}
		}
	}

	/**
	 * 在原版区段移动到 {@code newNode} 之前调用。当该区段离开其新位置的面区域，或其面不再是相机所在面时，
	 * 其区块即将成为接缝区块，因此网格保留给接缝渲染器。第二种情况是视野正方形在存储中沿 z 移动的跨越：
	 * 从 WEST 到 SOUTH 时，位于共享棱处的 WEST 区段会在 WEST 区域中环绕到新的 z 位置。
	 */
	public static void onVanillaSectionMoving(SectionRenderDispatcher.RenderSection section, long newNode) {
		meshFromSeam.remove(section);
		SeamLayout layout = SeamClient.layout;
		if (layout == null || section instanceof SeamSection || !(section.getSectionMesh() instanceof CompiledSectionMesh)) {
			return;
		}
		long oldNode = section.getSectionNode();
		int oldFace = layout.regionOfX(SectionPos.sectionToBlockCoord(SectionPos.x(oldNode)));
		if (oldFace == layout.regionOfX(SectionPos.sectionToBlockCoord(SectionPos.x(newNode)))
			&& oldFace == layout.regionOfX(Minecraft.getInstance().gameRenderer.mainCamera().blockPosition().getX())) {
			return;
		}
		SeamSection seam = sections.get(oldNode);
		if (seam != null) {
			if (seam.getSectionMesh() == CompiledSectionMesh.UNCOMPILED) {
				moveMesh(section, seam);
			}
			return;
		}
		LoadTraceClient.count("vanillaMoving.meshAdopted");
		SeamSection holder = new SeamSection(Minecraft.getInstance().levelRenderer.sectionRenderDispatcher(), oldNode);
		moveMesh(section, holder);
		keep(adopted, oldNode, holder);
	}

	public static void onVanillaSectionMoved(SectionRenderDispatcher.RenderSection section) {
		if (section instanceof SeamSection || handover.isEmpty()) {
			return;
		}
		SeamSection kept = handover.remove(section.getSectionNode());
		if (kept != null) {
			if (section.getSectionMesh() == CompiledSectionMesh.UNCOMPILED) {
				LoadTraceClient.count("vanillaMoved.handoverUsed");
				moveMesh(kept, section);
				bridging.put(section, frame);
				meshFromSeam.add(section);
			}
			kept.reset();
		}
	}

	/** 对于拥有来自接缝渲染器网格的区段，仅返回一次 true，之后该区段无需为新位置重建。 */
	public static boolean keepsSeamMesh(SectionRenderDispatcher.RenderSection section) {
		return !meshFromSeam.isEmpty() && meshFromSeam.remove(section);
	}

	/** 连同 GPU 缓冲一起移动网格，调度器以网格为键管理这些缓冲。目标会立即显示它，没有淡入。 */
	private static void moveMesh(SectionRenderDispatcher.RenderSection from, SectionRenderDispatcher.RenderSection to) {
		((RenderSectionAccessor) to).cubism$setSectionMesh(from.sectionMesh.getAndSet(CompiledSectionMesh.UNCOMPILED));
		((RenderSectionAccessor) to).cubism$setUploadedTime(1L);
	}

	private static void keep(Long2ObjectMap<SeamSection> store, long node, SeamSection section) {
		section.keptSince = frame;
		SeamSection previous = store.put(node, section);
		if (previous != null && previous != section) {
			previous.reset();
		}
	}

	private static void releaseKept(boolean all) {
		for (Long2ObjectMap<SeamSection> store : List.of(handover, adopted)) {
			var iterator = store.values().iterator();
			while (iterator.hasNext()) {
				SeamSection section = iterator.next();
				if (all || frame - section.keptSince > KEEP_FRAMES) {
					LoadTraceClient.count(all ? "released.all" : "released.timeout");
					section.reset();
					iterator.remove();
				}
			}
		}
	}

	public static void markDirty(int sectionX, int sectionY, int sectionZ, boolean urgent) {
		if (SeamClient.SODIUM) {
			return;
		}
		long node = SectionPos.asLong(sectionX, sectionY, sectionZ);
		if (sections.containsKey(node)) {
			// 区块加载时，光照更新会使队列中保持数百个区段。被修改的方块会排在
			// 它们后面等待，因此其区段优先处理。
			if (urgent) {
				dirtySections.addAndMoveToFirst(node);
			} else {
				dirtySections.add(node);
			}
		} else if (chunks.contains(ChunkPos.pack(sectionX, sectionZ))) {
			// 放置在空区段中的方块会为该区段带来第一个几何体。
			pendingChunks.add(ChunkPos.pack(sectionX, sectionZ));
		}
	}

	private static void markChunkDirty(int chunkX, int chunkZ) {
		if (chunks.contains(ChunkPos.pack(chunkX, chunkZ))) {
			for (long node : sectionNodes(chunkX, chunkZ)) {
				if (sections.containsKey(node)) {
					dirtySections.add(node);
				}
			}
		}
	}

	public static void reset() {
		for (SeamSection section : sections.values()) {
			section.reset();
		}
		sections.clear();
		dirtySections.clear();
		releaseKept(true);
		bridging.clear();
		meshFromSeam.clear();
		pendingChunks.clear();
		pendingChunks.addAll(chunks);
		frameDraws.clear();
		dispatcher = null;
	}

	/** 忘记所有区块。在客户端离开世界时调用。 */
	public static void clear() {
		reset();
		acrossRanges.clear();
		chunks.clear();
		pendingChunks.clear();
	}

	/**
	 * 编译等待中的区段，然后用 {@code prepare} 为每个相邻面构建一次绘制：这是将
	 * {@code LevelRenderer.visibleSections} 转换为某个模型视图矩阵下绘制的原版方法。显示在
	 * {@code frustum}（位于相机所在面的坐标系中）之外的区段不会被绘制。
	 */
	public static void prepareFrame(
		LevelRenderer levelRenderer, Matrix4fc modelView, BlockPos cameraBlock, Vec3 cameraPos, Frustum frustum, Preparer prepare
	) {
		frameDraws.clear();
		SeamLayout layout = SeamClient.layout;
		ClientLevel level = Minecraft.getInstance().level;
		SectionRenderDispatcher current = levelRenderer.sectionRenderDispatcher();
		if (layout == null || level == null || current == null) {
			return;
		}
		if (current != dispatcher) {
			reset();
			dispatcher = current;
		}
		frame++;
		releaseKept(false);
		createPendingSections(level, current);
		compileDirtySections(level);
		int cameraFace = layout.regionOfX(cameraBlock.getX());
		if (cameraFace != lastCameraFace) {
			lastCameraFace = cameraFace;
			adoptOtherFaceSections(levelRenderer.viewArea(), layout, cameraFace);
		}
		if (sections.isEmpty() && adopted.isEmpty() && bridging.isEmpty()) {
			sortCameras = new Vec3[SeamLayout.SPACE + 1];
			return;
		}

		ObjectArrayList<SectionRenderDispatcher.RenderSection> visible = levelRenderer.visibleSections();
		List<SectionRenderDispatcher.RenderSection> vanillaVisible = new ArrayList<>(visible);
		if (!bridging.isEmpty()) {
			for (SectionRenderDispatcher.RenderSection section : vanillaVisible) {
				bridging.remove(section);
			}
			// 跨越回另一个面会留下一些区段，它们只在其被桥接的那个面上才能正确绘制。
			bridging.entrySet().removeIf(entry -> frame - entry.getValue() > KEEP_FRAMES
				|| layout.regionOfX(SectionPos.sectionToBlockCoord(SectionPos.x(entry.getKey().getSectionNode()))) != cameraFace);
		}
		Vec3[] cameras = new Vec3[SeamLayout.SPACE + 1];
		boolean sorted = !Minecraft.getInstance().gameRenderer.useImprovedTransparency();
		boolean resort = sorted && !cameraBlock.equals(lastSortBlock);
		lastSortBlock = cameraBlock;
		TranslucencyPointOfView pointOfView = new TranslucencyPointOfView();
		try {
			// 相机所在面的区段只在跨越后的几帧里显示在这里，即新面的区块到达原版视野区域之前。
			// 旧面被保留的网格会一直显示，直到其区块到达。
			for (int face = 0; face < SeamLayout.FACES.length; face++) {
				// 对面与相机所在面不共享接缝。它只在渲染距离内显示，即靠近核心
				// 或在开放维度中。超出范围时，其区段可能是快速第二次跨越遗留下来的。
				int[] shown = layout.motion(face, cameraFace);
				if (shown[4] == -1 && !SeamClient.seesOpposite(layout, cameraPos, Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0)
					|| SeamClient.faceHidden(layout, cameraPos, face)) {
					continue;
				}
				visible.clear();
				FaceTransform transform = FaceTransform.of(layout, cameraFace, face, cameraBlock, cameraPos);
				cameras[face] = transform.camera;
				if (face == cameraFace) {
					visible.addAll(bridging.keySet());
				}
				for (Long2ObjectMap<SeamSection> store : List.of(sections, adopted)) {
					for (SeamSection section : store.values()) {
						if (layout.regionOfX(section.storageOrigin.getX()) != face) {
							continue;
						}
						AABB box = shownBox(shown, section.storageOrigin);
						if (frustum.isVisible(box) && (store == adopted || face == cameraFace || !groundMissing(level, layout, cameraFace, box))) {
							visible.add(section);
							if (resort) {
								resortIfTurned(section, pointOfView.set(transform.camera, section.getSectionNode()), transform.camera);
							}
						}
					}
				}
				if (sorted && visible.size() > 1) {
					// 原版按由近及远列出其区段，并从末尾开始由后向前绘制半透明层。
					Vec3 camera = transform.camera;
					visible.sort(Comparator.comparingDouble(section -> {
						long node = section.getSectionNode();
						return Mth.lengthSquared(
							SectionPos.sectionToBlockCoord(SectionPos.x(node), 8) - camera.x,
							SectionPos.sectionToBlockCoord(SectionPos.y(node), 8) - camera.y,
							SectionPos.sectionToBlockCoord(SectionPos.z(node), 8) - camera.z
						);
					}));
				}
				if (!visible.isEmpty()) {
					Vec3 camera = transform.camera;
					double distance = Math.sqrt(Mth.lengthSquared(camera.x - layout.offsetX(face), camera.y - layout.centerY - layout.radius, camera.z));
					frameDraws.add(new SeamDraw(prepare.prepare(new Matrix4f(modelView).mul(transform.rotation)), globalsFor(face, camera), distance));
				}
			}
			// 水会写入深度，因此先绘制的较近面的水会遮住较远面的水。
			frameDraws.sort(Comparator.comparingDouble(SeamDraw::distance).reversed());
		} finally {
			sortCameras = cameras;
			visible.clear();
			visible.addAll(vanillaVisible);
		}
	}

	/**
	 * 原版只对其自身视野区域内的区段重新排序，因此接缝区段在相机移动到另一个方块后在这里遵循同样的规则：
	 * 当相机在某个轴上与区段齐平、靠近区段，或移动到区段的另一侧时重新排序。
	 */
	private static void resortIfTurned(SeamSection section, TranslucencyPointOfView pointOfView, Vec3 camera) {
		boolean near = section.storageOrigin.offset(8, 8, 8).closerToCenterThan(camera, 32);
		if ((pointOfView.isAxisAligned() || near || section.getSectionMesh().isDifferentPointOfView(pointOfView))
			&& !section.transparencyResortingScheduled() && section.hasTranslucentGeometry()) {
			section.resortTransparency();
		}
	}

	/** 区段的半透明四边形排序所依据的相机：位于其面坐标系中的相机。 */
	public static Vec3 sortCamera(Vec3 camera, long sectionNode) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return camera;
		}
		Vec3 inFace = sortCameras[layout.regionOfX(SectionPos.sectionToBlockCoord(SectionPos.x(sectionNode)))];
		return inFace != null ? inFace : camera;
	}

	/**
	 * 原版在其存储坐标处绘制区段，这只在相机所在面中是正确的。跨越之后，旧面的区块会留在原版存储中，直到服务端
	 * 移动区块中心。在这些帧中的方块或光照更新会重新编译它们的区段，原版就会把它们绘制成漂浮在新面中。
	 */
	public static void hideOtherFacesFromVanilla(LevelRenderer levelRenderer, Vec3 cameraPos) {
		SeamLayout layout = SeamClient.layout;
		if (layout != null) {
			int cameraFace = layout.regionOfX(Mth.floor(cameraPos.x));
			levelRenderer.visibleSections().removeIf(
				section -> layout.regionOfX(SectionPos.sectionToBlockCoord(SectionPos.x(section.getSectionNode()))) != cameraFace
			);
		}
	}

	/**
	 * 当相邻面的区段显示在相机所在面中一个服务端会发送但客户端尚未拥有的区块列中时为 true。在接缝附近，相邻面的
	 * 地形显示在相机所在面的地面之下，而在该地面加载期间，它会透过空洞显示出来，或在周围空无一物时漂浮着。
	 */
	private static boolean groundMissing(ClientLevel level, SeamLayout layout, int cameraFace, AABB box) {
		// 服务端上玩家的视野半径是其请求的渲染距离，受服务端上限约束。少一个
		// 区块可以排除正方形的边缘，那里的区块可能永远不会到来。
		int radius = Math.clamp(Minecraft.getInstance().options.renderDistance().get(), 2, Math.max(2, SeamClient.serverViewRadius)) - 1;
		int minX = SectionPos.blockToSectionCoord(Mth.floor(box.minX + 0.5));
		int maxX = SectionPos.blockToSectionCoord(Mth.floor(box.maxX - 0.5));
		int minZ = SectionPos.blockToSectionCoord(Mth.floor(box.minZ + 0.5));
		int maxZ = SectionPos.blockToSectionCoord(Mth.floor(box.maxZ - 0.5));
		for (int x = minX; x <= maxX; x++) {
			if (layout.regionOfX(SectionPos.sectionToBlockCoord(x, 8)) != cameraFace) {
				continue;
			}
			for (int z = minZ; z <= maxZ; z++) {
				if (ChunkTrackingView.isInViewDistance(SeamClient.viewCenterX, SeamClient.viewCenterZ, radius, x, z)
					&& level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false) == null) {
					return true;
				}
			}
		}
		return false;
	}

	/** 对于进入相机所在面的变换 {@code m}，区段在该面中显示位置的盒子。 */
	private static AABB shownBox(int[] m, BlockPos origin) {
		Vec3 min = Vec3.atLowerCornerOf(origin);
		return new AABB(SeamInteraction.move(m, min), SeamInteraction.move(m, min.add(16.0, 16.0, 16.0)));
	}

	/**
	 * 添加接缝区段的方块实体，例如箱子和告示牌，原版会将它们与地形分开绘制。原版按方块实体到调度器相机的距离
	 * 剔除它，因此调度器会为其方块实体获得位于每个面坐标系中的相机。跨越时被保留和桥接的网格也会带上它们的
	 * 方块实体，否则旗帜和告示牌会在周围地形仍显示时消失。
	 */
	public static void extractBlockEntities(BlockEntityRenderDispatcher dispatcher, Vec3 cameraPos, float partialTicks, List<BlockEntityRenderState> out) {
		if (SeamClient.SODIUM) {
			return;
		}
		blockEntityMotions.clear();
		SeamLayout layout = SeamClient.layout;
		if (layout == null || sections.isEmpty() && adopted.isEmpty() && bridging.isEmpty()) {
			return;
		}
		int cameraFace = layout.regionOfX(Mth.floor(cameraPos.x));
		for (SectionRenderDispatcher.RenderSection section : bridging.keySet()) {
			for (BlockEntity blockEntity : section.getSectionMesh().getRenderableBlockEntities()) {
				BlockEntityRenderState state = dispatcher.tryExtractRenderState(blockEntity, partialTicks, null, false);
				if (state != null) {
					out.add(state);
				}
			}
		}
		try {
			for (int face = 0; face < SeamLayout.FACES.length; face++) {
				if (face == cameraFace) {
					continue;
				}
				int[] toCamera = layout.motion(face, cameraFace);
				dispatcher.prepare(SeamInteraction.move(layout.motion(cameraFace, face), cameraPos));
				for (Long2ObjectMap<SeamSection> store : List.of(sections, adopted)) {
					for (SeamSection section : store.values()) {
						if (layout.regionOfX(section.storageOrigin.getX()) != face) {
							continue;
						}
						for (BlockEntity blockEntity : section.getSectionMesh().getRenderableBlockEntities()) {
							BlockEntityRenderState state = dispatcher.tryExtractRenderState(blockEntity, partialTicks, null, false);
							if (state != null) {
								out.add(state);
								blockEntityMotions.put(state, toCamera);
							}
						}
					}
				}
			}
		} finally {
			dispatcher.prepare(cameraPos);
		}
	}

	/**
	 * 添加其他面区域的实体，例如服务端跨接缝发送的物品展示框和生物。原版会剔除它们，因为视锥体和距离检查使用的是
	 * 存储位置。这里的距离检查使用移动到实体坐标系中的相机，并跳过视锥体检查。
	 */
	public static void extractEntities(ClientLevel level, EntityRenderDispatcher dispatcher, Vec3 cameraPos, DeltaTracker deltaTracker, List<EntityRenderState> out) {
		entityMotions.clear();
		SeamLayout layout = SeamClient.layout;
		int cameraFace = layout == null ? -1 : SeamInteraction.regionFace(layout, cameraPos.x, cameraPos.z);
		if (cameraFace < 0) {
			return;
		}
		for (Entity entity : level.entitiesForRendering()) {
			int face = SeamInteraction.regionFace(layout, entity.getX(), entity.getZ());
			if (face < 0 || face == cameraFace || SeamClient.faceHidden(layout, cameraPos, face)) {
				continue;
			}
			// 渲染器从旧位置开始插值。新实体在其第一次刻之前旧位置位于原点，因此原版会在第一帧设置它。
			// 被撕裂的实体也会直接跳到位，因为两者之间的那一帧会把它绘制到天空中。
			if (entity.tickCount == 0 || torn(entity)) {
				entity.xOld = entity.getX();
				entity.yOld = entity.getY();
				entity.zOld = entity.getZ();
			}
			Vec3 camera = SeamInteraction.move(layout.motion(cameraFace, face), cameraPos);
			if (entity.shouldRender(camera.x, camera.y, camera.z)) {
				// 与原版一样，冻结的实体保持在原位。回放暂停时，持续变化的部分刻曾使它
				// 在最后两个位置之间来回移动。
				EntityRenderState state = dispatcher.extractEntity(entity, deltaTracker.getGameTimeDeltaPartialTick(!level.tickRateManager().isEntityFrozen(entity)));
				out.add(state);
				if (SeamClient.ENTITY_CULLING) {
					dev.cubism.client.compat.entityculling.EntityCullingLink.shown(entity);
				}
				entityMotions.put(state, layout.motion(face, cameraFace));
			}
		}
	}

	/**
	 * 上一帧位置与当前位置相距很远的实体，例如经历了一次其旧位置没有跟随的跨越，像在角上连续两次跨越。两者之间的那
	 * 一帧会将它绘制在两个面之间连线上的某处，也就是天空中。原版对这么长的移动会直接跳到位，因此这样的实体只需等待
	 * 下一刻。
	 */
	public static boolean torn(Entity entity) {
		// 渲染器从 xOld 开始插值。原版只有在这项检查之后才为新实体设置它。
		double dx = entity.getX() - entity.xOld;
		double dy = entity.getY() - entity.yOld;
		double dz = entity.getZ() - entity.zOld;
		return entity.tickCount > 0 && dx * dx + dy * dy + dz * dz > TORN_DISTANCE * TORN_DISTANCE;
	}

	private static final double TORN_DISTANCE = 64.0;

	/**
	 * 让其他面方块实体的提取绕过 Entity Culling 的可见性检查，该检查测试的是它们的存储位置，
	 * 远在相机的一侧。
	 */
	public static void extractPastCulling(Runnable extract) {
		if (SeamClient.ENTITY_CULLING) {
			dev.cubism.client.compat.entityculling.EntityCullingLink.withoutFrustum(extract);
		} else {
			extract.run();
		}
	}

	/** 对于由 {@link #extractEntities} 代替原版绘制的实体为 true。 */
	public static boolean inOtherRegion(Entity entity, double cameraX, double cameraZ) {
		return inOtherRegion(entity.getX(), entity.getZ(), cameraX, cameraZ);
	}

	public static boolean inOtherRegion(double x, double z, double cameraX, double cameraZ) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return false;
		}
		int cameraFace = SeamInteraction.regionFace(layout, cameraX, cameraZ);
		int face = SeamInteraction.regionFace(layout, x, z);
		return cameraFace >= 0 && face >= 0 && face != cameraFace;
	}

	public static int @Nullable [] entityMotion(EntityRenderState state) {
		return entityMotions.get(state);
	}

	/**
	 * 将姿态从另一个面的坐标系移动到相机坐标系。使用 {@code faceShading} 时，法线保持其自身面的坐标系，
	 * 因为接缝地形保持其自身面赋予它的着色。
	 */
	public static Quaternionf motionRotation(int[] m) {
		return new Quaternionf().setFromNormalized(new Matrix3f(m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8]));
	}

	public static void applyMotion(PoseStack poseStack, int[] m, Vec3 camera, boolean faceShading) {
		poseStack.translate(m[9] - camera.x, m[10] - camera.y, m[11] - camera.z);
		Quaternionf rotation = motionRotation(m);
		poseStack.rotate(rotation);
		if (faceShading) {
			poseStack.last().normal().rotate(rotation.conjugate());
		}
	}

	/**
	 * 按存储坐标处的上方来照亮中心位于该处的实体或方块实体，与地形的光照方式相同，见 {@link CubeShade}：
	 * 在面的平坦部分按面的上方，在棱上方按圆化表面的上方，使用相同的曲线。位于棱上方的矿车在两个面之间倾斜一半，
	 * 若使用其所在面的上方，它在跨入另一个区域时着色会突然改变。
	 *
	 * <p>世界光源随相机显示的上方旋转，见 {@link SeamClient#lightFrame}，手持物品需要这样，因此这里会抵消该旋转。
	 * 相机刚跨越接缝时，那个上方仍是旧面的上方，新面的实体曾从侧面被照亮，直到旋转缓和结束。
	 */
	public static void keepOwnLight(PoseStack poseStack, double x, double y, double z) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return;
		}
		Vec3 gravity = layout.gravity.airGravity(x, y, z, layout.edgeRounding());
		int region = SeamInteraction.regionFace(layout, x, z);
		if (gravity != null && region >= 0 && region != SeamLayout.SPACE) {
			Vector3f up = new Vector3f((float) -gravity.x, (float) -gravity.y, (float) -gravity.z).normalize();
			Quaternionf lights = new Quaternionf().rotationTo(new Vector3f(0.0F, 1.0F, 0.0F), up).mul(lightTwist(layout, region, up));
			poseStack.last().normal().rotateLocal(lights.conjugate());
		}
		poseStack.last().normal().rotateLocal(SeamClient.lightFrame);
	}

	/**
	 * 绕上方的旋转，用于实体和手持物品的光源，适用于上方为 {@code up} 的 {@code region} 坐标系。两个面的坐标系
	 * 在对角线上共享上方，但由于来自不同的存储轴，它们之间相差绕上方 0、90 或 180 度的旋转。光源是倾斜到一侧的，
	 * 因此跨越时它们会突然来自另一侧，手持物品也随之变亮或变暗。每个面将其光源旋转该差值的一半，乘以朝向棱的
	 * 倾斜角除以 45 度。一侧的倾斜角等于 90 度减去另一侧的倾斜角，因此两个面的光源在整个旋转过程中保持一致，
	 * 而在面的平坦部分上就是原版的光源。
	 */
	public static Quaternionf lightTwist(@Nullable SeamLayout layout, int region, Vector3f up) {
		if (layout == null || region < 0 || region == SeamLayout.SPACE) {
			return new Quaternionf();
		}
		float tiltX = (float) Math.atan2(up.x, up.y);
		float tiltZ = (float) Math.atan2(up.z, up.y);
		float twist = edgeTwist(layout, region, new Vector3f(Math.signum(tiltX), 0.0F, 0.0F)) * Math.abs(tiltX)
			+ edgeTwist(layout, region, new Vector3f(0.0F, 0.0F, Math.signum(tiltZ))) * Math.abs(tiltZ);
		return new Quaternionf().rotationY(-twist / Mth.HALF_PI);
	}

	/**
	 * 在对角线上，一个区域的视图坐标系与跨越其棱 {@code edge}（一个存储方向）的那个面的视图坐标系之间绕上方的旋转。
	 * 对于 180 度旋转，任一符号都是正确的，因此它取自索引较小的面，另一个面取其负值：两侧必须各以相反方向
	 * 旋转一半。
	 */
	private static float edgeTwist(SeamLayout layout, int region, Vector3f edge) {
		if (edge.lengthSquared() == 0.0F) {
			return 0.0F;
		}
		int[] r = layout.rotation(region);
		Direction across = Direction.getApproximateNearest(
			r[0] * edge.x + r[1] * edge.y + r[2] * edge.z, r[3] * edge.x + r[4] * edge.y + r[5] * edge.z, r[6] * edge.x + r[7] * edge.y + r[8] * edge.z);
		int other = SeamLayout.indexOf(across);
		if (other < region) {
			// 从另一个面看到的棱指向本面上方所指的方向。
			Vector3f back = motionRotation(layout.motion(region, other)).transform(new Vector3f(0.0F, 1.0F, 0.0F));
			return -edgeTwist(layout, other, region, back);
		}
		return edgeTwist(layout, region, other, edge);
	}

	private static float edgeTwist(SeamLayout layout, int region, int other, Vector3f edge) {
		Quaternionf motion = motionRotation(layout.motion(region, other));
		Vector3f up = new Vector3f(edge).add(0.0F, 1.0F, 0.0F).normalize();
		Quaternionf here = new Quaternionf().rotationTo(new Vector3f(0.0F, 1.0F, 0.0F), up);
		Quaternionf there = new Quaternionf().rotationTo(new Vector3f(0.0F, 1.0F, 0.0F), motion.transform(new Vector3f(up)));
		Vector3f side = there.conjugate().mul(motion).mul(here).transform(new Vector3f(1.0F, 0.0F, 0.0F));
		return (float) Math.atan2(-side.z, side.x);
	}

	/** 为 Sodium 从接缝区段中提取的方块实体状态记录进入相机坐标系的变换。 */
	public static void setBlockEntityMotion(BlockEntityRenderState state, int[] motion) {
		blockEntityMotions.put(state, motion);
	}

	public static void clearBlockEntityMotions() {
		blockEntityMotions.clear();
	}

	/** 接缝区段方块实体状态进入相机坐标系的变换；原版状态则为 null。 */
	public static int @Nullable [] blockEntityMotion(BlockEntityRenderState state) {
		return blockEntityMotions.get(state);
	}

	private static void createPendingSections(ClientLevel level, SectionRenderDispatcher current) {
		LongIterator iterator = pendingChunks.iterator();
		while (iterator.hasNext()) {
			long chunkKey = iterator.nextLong();
			iterator.remove();
			LevelChunk chunk = level.getChunkSource().getChunk(ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey), false);
			if (chunk == null) {
				continue;
			}
			LevelChunkSection[] chunkSections = chunk.getSections();
			for (int index = 0; index < chunkSections.length; index++) {
				if (chunkSections[index].hasOnlyAir()) {
					continue;
				}
				long node = SectionPos.asLong(ChunkPos.getX(chunkKey), chunk.getSectionYFromSectionIndex(index), ChunkPos.getZ(chunkKey));
				if (!sections.containsKey(node)) {
					SeamSection kept = adopted.remove(node);
					LoadTraceClient.count(kept != null ? "seamSection.adoptedUsed" : "seamSection.new");
					sections.put(node, kept != null ? kept : new SeamSection(current, node));
				}
				dirtySections.add(node);
			}
		}
	}

	private static void compileDirtySections(ClientLevel level) {
		RenderRegionCache cache = new RenderRegionCache();
		for (int i = 0; i < COMPILES_PER_FRAME && !dirtySections.isEmpty(); i++) {
			long node = dirtySections.removeFirstLong();
			SeamSection section = sections.get(node);
			if (section != null) {
				LoadTraceClient.count("compile.seam");
				section.compileAsync(cache.createRegion(level, node));
			}
		}
	}

	@FunctionalInterface
	public interface Preparer {
		ChunkSectionsToRender prepare(Matrix4fc modelView);
	}

	/** 相邻面的一个区段。它在其存储坐标处绘制，相对于其面坐标系中的相机。 */
	private static final class SeamSection extends SectionRenderDispatcher.RenderSection {
		final BlockPos storageOrigin;
		int keptSince;

		SeamSection(SectionRenderDispatcher dispatcher, long node) {
			dispatcher.super(0, node);
			this.storageOrigin = SectionPos.of(node).origin();
		}
	}

	/** 在帧写入全局 uniform 时调用。各面的 uniform 在其之后写入，且不会保留。 */
	public static void keepGlobals(int width, int height, double glintAlpha, long gameTime, float partialTicks, int menuBlurRadius, boolean useRgss) {
		if (!writingFaceGlobals) {
			frameGlobals = new FrameGlobals(width, height, glintAlpha, gameTime, partialTicks, menuBlurRadius, useRgss);
		}
	}

	/** 本帧的全局 uniform，其中相机位于某个面坐标系中的 {@code camera} 处。 */
	private static GpuBuffer globalsFor(int face, Vec3 camera) {
		FrameGlobals frame = frameGlobals;
		GpuBuffer vanilla = RenderSystem.getGlobalSettingsUniform();
		if (faceGlobals[face] == null) {
			faceGlobals[face] = new GlobalSettingsUniform();
		}
		// 该更新还会使其缓冲成为全局缓冲，而帧的其余部分不能看到它。
		writingFaceGlobals = true;
		try {
			faceGlobals[face].update(frame.width(), frame.height(), frame.glintAlpha(), frame.gameTime(), frame.partialTicks(), frame.menuBlurRadius(), camera, frame.useRgss());
			return RenderSystem.getGlobalSettingsUniform();
		} finally {
			writingFaceGlobals = false;
			RenderSystem.setGlobalSettingsUniform(vanilla);
		}
	}

	/**
	 * 从面 G 的存储坐标系到面 F 的存储坐标系的变换 {@code s_F = R s_G + t}，来自
	 * {@link SeamLayout#motion}：{@code camera} 是 G 坐标系中的相机，{@code rotation} 将相对于它的位置转换到
	 * F 的坐标系中。与原版一样，先减去整数部分再减小数部分，因此相机在距原点任意距离处都保持精确。
	 */
	private record FaceTransform(Vec3 camera, Matrix4f rotation) {
		static FaceTransform of(SeamLayout layout, int faceF, int faceG, BlockPos cameraBlock, Vec3 cameraPos) {
			int[] r = layout.motion(faceG, faceF);
			int[] relative = {cameraBlock.getX() - r[9], cameraBlock.getY() - r[10], cameraBlock.getZ() - r[11]};
			double[] fraction = {cameraPos.x - cameraBlock.getX(), cameraPos.y - cameraBlock.getY(), cameraPos.z - cameraBlock.getZ()};
			int[] whole = new int[3];
			double[] part = new double[3];
			for (int j = 0; j < 3; j++) {
				for (int i = 0; i < 3; i++) {
					whole[j] += r[i * 3 + j] * relative[i];
					part[j] += r[i * 3 + j] * fraction[i];
				}
			}
			Matrix4f rotation = new Matrix4f(
				r[0], r[3], r[6], 0,
				r[1], r[4], r[7], 0,
				r[2], r[5], r[8], 0,
				0, 0, 0, 1
			);
			return new FaceTransform(new Vec3(whole[0] + part[0], whole[1] + part[1], whole[2] + part[2]), rotation);
		}
	}
}
