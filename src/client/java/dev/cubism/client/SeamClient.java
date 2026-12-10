package dev.cubism.client;

import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

public final class SeamClient {
	/** Sodium 绘制地形时为 true。Sodium 会替换接缝渲染器所挂接的原版区段渲染器。 */
	public static final boolean SODIUM = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("sodium");
	public static final boolean IRIS = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("iris");
	public static final boolean VOXY = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("voxy");
	public static final boolean ENTITY_CULLING = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("entityculling");
	/** 客户端所在维度的接缝布局；维度没有接缝时为 null。 */
	public static volatile @Nullable SeamLayout layout;
	/** 服务端最后发送的立方体形状；没有立方体时为 null。Flashback 快照会再次写入它。 */
	public static volatile dev.cubism.network.CubeNetworking.@Nullable SeamPayload seam;
	/**
	 * 从相机所在面区域的框架到相机所显示的上方的转动：飞行时为空中框架，以及跨越后逐渐消退的转动。
	 * 由相机每帧设置。仅限渲染线程。
	 */
	public static final Quaternionf lightFrame = new Quaternionf();
	/** 服务端最后提供给客户端区块缓存的区块中心和视距半径。 */
	public static volatile int viewCenterX;
	public static volatile int viewCenterZ;
	public static volatile int serverViewRadius;

	private SeamClient() {}

	/**
	 * 把另一个面区域中的坐标移到从相机看来它所显示的位置的变换；当该坐标位于相机所在区域、不在任何区域，
	 * 或位于视距范围之外的对面时为 null。
	 */
	public static int @Nullable [] motionToCamera(double x, double z) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return null;
		}
		Vec3 camera = Minecraft.getInstance().gameRenderer.mainCamera().position();
		int[] m = SeamInteraction.regionMotion(layout, x, z, camera.x, camera.z);
		return m == null || m[4] == -1 && !seesOpposite(layout, camera, Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0) ? null : m;
	}

	/**
	 * 当相机所在区域的对面可能处于相机 {@code reach} 格以内时为 true。对面的楔形只在立方体中心处与相机所在面
	 * 相接，因此从大型立方体的表面看它远在范围之外，而靠近核心时则很近。在楔形之外（Steadfast 锁定）以及
	 * 在太空中，每个面都可能在视野中。
	 */
	public static boolean seesOpposite(SeamLayout layout, Vec3 camera, double reach) {
		int face = SeamInteraction.regionFace(layout, camera.x, camera.z);
		if (face == SeamLayout.SPACE || layout.crossingFace(camera.x, camera.y, camera.z, 0.0) >= 0) {
			return true;
		}
		if (face < 0) {
			return false;
		}
		Vec3 c = layout.cubeOffset(face, camera.x, camera.y, camera.z);
		Vec3 down = layout.faceDown(face);
		double up = -(down.x * c.x + down.y * c.y + down.z * c.z);
		double sides = (down.x == 0.0 ? Math.abs(c.x) : 0.0) + (down.y == 0.0 ? Math.abs(c.y) : 0.0) + (down.z == 0.0 ? Math.abs(c.z) : 0.0);
		// 对面的楔形是从中心出发的锥体。从相机楔形内部看，它最近的点是中心；当相机离其角比离中心更近时，
		// 则是其棱射线上朝向相机所在角的某一点。
		double along = (sides - up) / Math.sqrt(3.0);
		double distanceSqr = c.lengthSqr() - (along > 0.0 ? along * along : 0.0);
		return distanceSqr <= reach * reach;
	}

	/** 当相机位于太空中时为 true，此时各个面在比区块所能到达的更远处就可见。 */
	public static boolean faceFarView(SeamLayout layout, Vec3 camera) {
		return SeamInteraction.regionFace(layout, camera.x, camera.z) == SeamLayout.SPACE;
	}

	/**
	 * 当相机位于太空中且星球遮住了整个面时为 true，因此该面无需任何绘制或追踪。在太空中每个面都在相机的
	 * 视锥体内，但星球的远侧是看不到的。
	 */
	public static boolean faceHidden(SeamLayout layout, Vec3 camera, int face) {
		if (face == SeamLayout.SPACE || SeamInteraction.regionFace(layout, camera.x, camera.z) != SeamLayout.SPACE) {
			return false;
		}
		return !layout.faceCanBeSeen(face, layout.cubeOffset(SeamLayout.SPACE, camera.x, camera.y, camera.z));
	}

	/**
	 * 当区块属于接缝存储而非原版存储时为 true：它位于中心周围的正方形之外，或位于另一个面的面区域中。
	 * 较大的视距会让正方形延伸到相邻区域，而原版会在其存储坐标处把这些区块平铺绘制。
	 */
	public static boolean isSeamChunk(int chunkX, int chunkZ, int centerX, int centerZ, int radius) {
		SeamLayout layout = SeamClient.layout;
		return layout != null && (Math.abs(chunkX - centerX) > radius || Math.abs(chunkZ - centerZ) > radius
			|| region(layout, chunkX, chunkZ) != region(layout, centerX, centerZ));
	}

	/** 区块中部所在的区域；不在任何区域中的列按离它最近的面条带计算。 */
	private static int region(SeamLayout layout, int chunkX, int chunkZ) {
		int x = SectionPos.sectionToBlockCoord(chunkX, 8);
		int region = layout.regionAt(x, SectionPos.sectionToBlockCoord(chunkZ, 8));
		return region < 0 ? layout.faceIndexAt(x) : region;
	}
}
