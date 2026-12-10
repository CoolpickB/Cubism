package dev.cubism.client.render;

import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.time.CubeTime;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * 根据棱附近方块面朝向棱上圆角表面（而非面）的方向为其着色。原版按每个方块面在其所在面坐标系中的方向着色，
 * 因此在对角线附近，一个面上的方块顶面与相邻面上的方块侧面处于同一平面，两者却得到不同的明暗。
 * 这里明暗的坐标系在棱上旋转，两种侧面明暗在对角线上取其平均值相交，于是两个面在那里一致。
 * 在面的平坦部分，明暗与原版相同。
 *
 * <p>原版和 Fabric 的 Indigo 渲染器都从关卡的 {@link CardinalLighting} 读取方块面的明暗，
 * 因此每个方块都有自己的明暗表。
 */
public final class CubeShade {
	private CubeShade() {}

	/** 某位置上方块各面的明暗表。 */
	public static CardinalLighting at(CardinalLighting lighting, BlockPos pos) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return lighting;
		}
		// 方块顶面和侧面的明暗在对角线处互换。在小至 2 个方块的地形圆角上，
		// 这种互换曾是沿棱的一条线，因此它被分散到各面光照混合的宽度范围内。
		double radius = Math.max(layout.edgeRounding(), CubeTime.EDGE_BLEND);
		Vec3 gravity = layout.gravity.airGravity(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, radius);
		if (gravity == null) {
			return lighting;
		}
		Vector3f up = new Vector3f((float) -gravity.x, (float) -gravity.y, (float) -gravity.z);
		// 将法线转入一个以表面为上方的坐标系，从面坐标系出发取最短的旋转。
		Quaternionf toSurface = new Quaternionf().rotationTo(0.0F, 1.0F, 0.0F, up.x, up.y, up.z).conjugate();
		// 倾斜角在棱的对角线上为 45 度，朝角点方向更大。
		float tilt = Mth.clamp((float) Math.acos(Mth.clamp(up.y, -1.0F, 1.0F)) / Mth.HALF_PI * 2.0F, 0.0F, 1.0F);
		float side = (lighting.east() + lighting.north()) / 2.0F;
		float sideX = Mth.lerp(tilt, lighting.east(), side);
		float sideZ = Mth.lerp(tilt, lighting.north(), side);
		float down = shade(lighting, toSurface, Direction.DOWN, sideX, sideZ);
		float upShade = shade(lighting, toSurface, Direction.UP, sideX, sideZ);
		float north = shade(lighting, toSurface, Direction.NORTH, sideX, sideZ);
		float south = shade(lighting, toSurface, Direction.SOUTH, sideX, sideZ);
		float west = shade(lighting, toSurface, Direction.WEST, sideX, sideZ);
		float east = shade(lighting, toSurface, Direction.EAST, sideX, sideZ);
		// 在对角线上，地面是一段阶梯，其各面都相对表面倾斜 45 度，这使它比平坦地面更暗
		// （0.85 对 1.0）。倾斜最小的面采用朝上的明暗，与平坦地面相同。
		float scale = lighting.up() / Math.max(Math.max(Math.max(down, upShade), Math.max(north, south)), Math.max(west, east));
		return new CardinalLighting(down * scale, upShade * scale, north * scale, south * scale, west * scale, east * scale);
	}

	private static float shade(CardinalLighting lighting, Quaternionf toSurface, Direction direction, float sideX, float sideZ) {
		Vector3f normal = toSurface.transform(new Vector3f(direction.getStepX(), direction.getStepY(), direction.getStepZ()));
		float above = Math.max(normal.y, 0.0F);
		float below = Math.max(-normal.y, 0.0F);
		return above * above * lighting.up() + below * below * lighting.down() + normal.x * normal.x * sideX + normal.z * normal.z * sideZ;
	}
}
