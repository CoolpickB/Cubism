package dev.cubism.client.compat.iris;

import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

/**
 * 光影包会用上一帧的相机位置和视图矩阵来重投影上一帧。当相机跨到下一个面时，这两者都写在旧面的坐标系中，
 * 重投影会在一帧内从错误的位置读取上一帧。把旧面带到新面的运动会把它们放进新面的坐标系。
 */
public final class FrameCrossing {
	private static int face = -1;
	private static int @Nullable [] motion;

	private FrameCrossing() {}

	/** 每帧调用一次，在光影包读取上一帧的值之前。 */
	public static void begin() {
		SeamLayout layout = SeamClient.layout;
		Minecraft client = Minecraft.getInstance();
		if (layout == null || client.level == null) {
			face = -1;
			motion = null;
			return;
		}
		int now = layout.regionOfX(Mth.floor(client.gameRenderer.mainCamera().position().x));
		int[] m = face >= 0 && face != now ? layout.motion(face, now) : null;
		// 相对的面永远不会相接，但太空区域与每个面都相接，包括底面。
		motion = m != null && (m[4] != -1 || face == SeamLayout.SPACE || now == SeamLayout.SPACE) ? m : null;
		face = now;
	}

	public static Vector3d position(Vector3d previous) {
		int[] m = motion;
		if (m == null) {
			return previous;
		}
		double x = previous.x, y = previous.y, z = previous.z;
		return new Vector3d(m[0] * x + m[1] * y + m[2] * z + m[9], m[3] * x + m[4] * y + m[5] * z + m[10], m[6] * x + m[7] * y + m[8] * z + m[11]);
	}

	/** 从新面坐标系转回旧面坐标系的旋转；不在跨越过程中时为单位变换。 */
	public static Matrix3f backTurn() {
		int[] m = motion;
		// R 的转置的列就是 R 的行。
		return m == null ? new Matrix3f() : new Matrix3f(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8]);
	}

	/** 上一帧的模型视图矩阵。其他矩阵（例如投影矩阵）不是仿射的，保持原样。 */
	public static Matrix4fc modelView(Matrix4fc previous) {
		int[] m = motion;
		if (m == null || !previous.isAffine()) {
			return previous;
		}
		Matrix4f turn = new Matrix4f(m[0], m[3], m[6], 0, m[1], m[4], m[7], 0, m[2], m[5], m[8], 0, 0, 0, 0, 1);
		return new Matrix4f(previous).mul(turn.transpose());
	}
}
