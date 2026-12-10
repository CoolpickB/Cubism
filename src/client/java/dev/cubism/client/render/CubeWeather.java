package dev.cubism.client.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.ListIterator;

/**
 * 立方体的雨和雪。原版只在相机所在面上、相机周围放置天气柱。这里相机附近的相邻面会在其区域中
 * 相机位置周围添加自己的天气柱。然后所有天气柱都转入相机所在面的坐标系。
 *
 * <p>天气朝圆角立方体表面落下，而不是在其所在面中竖直落下。在圆角棱上方，这些路径是从内部盒子的棱
 * 向外的直线，因此天气柱是一条按相机高度处表面方向倾斜的直线。在面内部它是竖直的。在对角线上它倾斜
 * 45 度，对两个面都相同，且没有路径越过对角线，因此两个面的雨无缝相接。倾斜的天气柱止于其路径上的
 * 第一个方块，就像竖直的天气柱止于地面一样。
 */
public final class CubeWeather {
	/** 立方体表面的圆角棱具有此半径，与 CubeTime 和天空着色器中相同。 */
	private static final double EDGE = 32.0;
	/** 各面像接缝变换那样，围绕局部方块 (0, 0, 0) 的中心相互旋转。 */
	private static final double CENTER = 0.5;

	private CubeWeather() {}

	/** 当相邻面在相机的天气半径内可能有天气柱时为 true。 */
	public static boolean reaches(SeamLayout layout, int face, Vec3 cameraInFace, int radius) {
		double x = cameraInFace.x - layout.offsetX(face) - CENTER;
		double y = cameraInFace.y - layout.centerY - CENTER;
		double z = cameraInFace.z - CENTER;
		return Math.max(Math.abs(x), Math.abs(z)) - y < 1.5 * radius + 2.0;
	}

	/**
	 * 把原版在某个面区域中围绕相机位置生成的天气柱适配到立方体上。天气柱在相机高度处穿过其方块的中心。
	 * 在那里位于楔形之外的天气柱属于相邻面，会被移除。倾斜的天气柱从原版的顶部沿其路径向下延伸，
	 * 直到第一个方块。
	 */
	public static void fitColumns(ClientLevel level, SeamLayout layout, List<WeatherEffectRenderer.ColumnInstance> columns, Vec3 camera, int radius) {
		int face = layout.regionOfX(Mth.floor(camera.x));
		int anchorY = Mth.floor(camera.y);
		ListIterator<WeatherEffectRenderer.ColumnInstance> iterator = columns.listIterator();
		while (iterator.hasNext()) {
			WeatherEffectRenderer.ColumnInstance column = iterator.next();
			double x = column.x() + 0.5;
			double z = column.z() + 0.5;
			if (!open(level, layout, face, x, anchorY, z, false)) {
				iterator.remove();
				continue;
			}
			double[] lean = lean(layout, face, column.x(), column.z(), anchorY);
			if (lean[0] == 0.0 && lean[1] == 0.0) {
				continue;
			}
			int top = anchorY + radius;
			if (!open(level, layout, face, x + lean[0] * radius, top, z + lean[1] * radius, true)) {
				iterator.remove();
				continue;
			}
			int bottom = top;
			while (bottom > anchorY - radius) {
				int shift = bottom - 1 - anchorY;
				if (!open(level, layout, face, x + lean[0] * shift, bottom - 1, z + lean[1] * shift, true)) {
					break;
				}
				bottom--;
			}
			iterator.set(new WeatherEffectRenderer.ColumnInstance(
				column.x(), column.z(), bottom, top, column.uOffset(), column.vOffset(), column.lightCoords()
			));
		}
	}

	/** 当某点位于其所在面的楔形之内，且（如有要求）位于那里的地面之上时为 true。 */
	private static boolean open(ClientLevel level, SeamLayout layout, int face, double x, int y, double z, boolean ground) {
		double localX = x - layout.offsetX(face) - CENTER;
		double localZ = z - CENTER;
		if (Math.max(Math.abs(localX), Math.abs(localZ)) > y - layout.centerY) {
			return false;
		}
		return !ground || level.getHeight(Heightmap.Types.MOTION_BLOCKING, Mth.floor(x), Mth.floor(z)) <= y;
	}

	/**
	 * 在某高度穿过方块中心的天气柱的倾斜量，以每方块高度的偏移表示：即该处的表面方向
	 * 除以其沿面法线的分量。在面的平坦部分内为零。
	 */
	private static double[] lean(SeamLayout layout, int face, int x, int z, int y) {
		double inner = layout.radius - EDGE;
		double localX = x - layout.offsetX(face);
		double localY = y - layout.centerY;
		double qx = localX - Mth.clamp(localX, -inner, inner);
		double qy = localY - Mth.clamp(localY, -inner, inner);
		double qz = z - Mth.clamp(z, -inner, inner);
		return qy > 0.0 ? new double[] {qx / qy, qz / qy} : new double[] {0.0, 0.0};
	}

	/** 按列表顺序添加所有面上天气柱的四边形，与原版相同。 */
	public static void addColumns(
		VertexConsumer builder, SeamLayout layout, List<WeatherEffectRenderer.ColumnInstance> columns, Vec3 cameraPos, float maxAlpha, int radius,
		float intensity
	) {
		int cameraFace = layout.regionOfX(Mth.floor(cameraPos.x));
		float radiusSq = radius * radius;
		int lastFace = -1;
		int[] toCamera = null;
		Vec3 camera = cameraPos;
		for (WeatherEffectRenderer.ColumnInstance column : columns) {
			int face = layout.faceIndexAt(column.x());
			if (face != lastFace) {
				lastFace = face;
				toCamera = layout.motion(face, cameraFace);
				camera = SeamInteraction.move(layout.motion(cameraFace, face), cameraPos);
			}
			// 锚点高度与 fitColumns 中相同，因此天气柱沿着追踪出的路径。
			int anchorY = Mth.floor(camera.y);
			double[] lean = lean(layout, face, column.x(), column.z(), anchorY);
			double relativeX = column.x() + 0.5 - camera.x;
			double relativeZ = column.z() + 0.5 - camera.z;
			float distanceSq = (float) (relativeX * relativeX + relativeZ * relativeZ);
			float alpha = Mth.lerp(Math.min(distanceSq / radiusSq, 1.0F), maxAlpha, 0.5F) * intensity;
			int color = ARGB.white(alpha);
			// 四边形面向相机，与原版相同。
			double length = Math.sqrt(distanceSq);
			double halfX = length > 1.0E-4 ? -relativeZ / length / 2.0 : 0.5;
			double halfZ = length > 1.0E-4 ? relativeX / length / 2.0 : 0.0;
			double topShift = column.topY() - anchorY;
			double bottomShift = column.bottomY() - anchorY;
			double y0 = column.bottomY() - camera.y;
			double y1 = column.topY() - camera.y;
			float u0 = column.uOffset();
			float u1 = column.uOffset() + 1.0F;
			float v0 = column.bottomY() * 0.25F + column.vOffset();
			float v1 = column.topY() * 0.25F + column.vOffset();
			int light = column.lightCoords();
			vertex(builder, toCamera, relativeX - halfX + lean[0] * topShift, y1, relativeZ - halfZ + lean[1] * topShift, u0, v0, color, light);
			vertex(builder, toCamera, relativeX + halfX + lean[0] * topShift, y1, relativeZ + halfZ + lean[1] * topShift, u1, v0, color, light);
			vertex(builder, toCamera, relativeX + halfX + lean[0] * bottomShift, y0, relativeZ + halfZ + lean[1] * bottomShift, u1, v1, color, light);
			vertex(builder, toCamera, relativeX - halfX + lean[0] * bottomShift, y0, relativeZ - halfZ + lean[1] * bottomShift, u0, v1, color, light);
		}
	}

	private static void vertex(VertexConsumer builder, int[] m, double x, double y, double z, float u, float v, int color, int light) {
		builder.addVertex(
			(float) (m[0] * x + m[1] * y + m[2] * z),
			(float) (m[3] * x + m[4] * y + m[5] * z),
			(float) (m[6] * x + m[7] * y + m[8] * z)
		).setUv(u, v).setColor(color).setLight(light);
	}
}
