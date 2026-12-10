package dev.cubism.seam;

import dev.cubism.cube.SeamLayout;
import dev.cubism.cube.SeamPaths;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.function.Supplier;

/**
 * 立方体上 /spreadplayers 的区域。原版在存储平面的一个正方形上分散，该平面包含一个面及其周围的空白空间，
 * 所以较大的区域几乎把每个位置都放在虚空之上，命令便会失败。这里正方形位于中心所在面的展平平面上，
 * 像 {@link SeamPaths} 那样越过棱展开。原版在该平面中分散位置，所以它们之间的距离是沿表面的距离，
 * 而每次读取列和每次传送都会把位置折回到其面上。
 */
public final class SpreadArea {
	private static final ThreadLocal<@Nullable SpreadArea> ACTIVE = new ThreadLocal<>();

	private final SeamLayout layout;
	private final Vec3 center;

	private SpreadArea(SeamLayout layout, Vec3 center) {
		this.layout = layout;
		this.center = center;
	}

	/** 围绕中心的区域；不在立方体上或中心不在任何面上时为 null。 */
	public static @Nullable SpreadArea of(ServerLevel level, Vec2 center) {
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null || !layout.inRegion(Mth.floor(center.x), Mth.floor(center.y))) {
			return null;
		}
		return new SpreadArea(layout, new Vec3(center.x, 0.0, center.y));
	}

	/**
	 * 将范围裁剪到平面中容纳表面的部分：对面最多距中心所在面的中点 5 个半径。更大的范围则会恰好覆盖整个立方体一次。
	 */
	public float range(float maxRange) {
		int face = this.layout.faceIndexAt(Mth.floor(this.center.x));
		double fromMiddle = Math.max(Math.abs(this.center.x - this.layout.offsetX(face)), Math.abs(this.center.z));
		return (float) Math.min(maxRange, 5.0 * this.layout.radius + fromMiddle);
	}

	public <T> T run(Supplier<T> action) {
		SpreadArea before = ACTIVE.get();
		ACTIVE.set(this);
		try {
			return action.get();
		} finally {
			ACTIVE.set(before);
		}
	}

	/**
	 * 正在运行的 /spreadplayers 的平面上某位置对应的存储列（取方块中心），若它不代表表面上的任何地点则为 null。
	 * 在其之外，位置保持不变。
	 */
	public static @Nullable Vec3 column(double x, double z) {
		SpreadArea area = ACTIVE.get();
		if (area == null) {
			return new Vec3(x, 0.0, z);
		}
		Vec3 folded = SeamPaths.fold(area.layout, area.center, new Vec3(Mth.floor(x) + 0.5, 0.0, Mth.floor(z) + 0.5));
		return folded == null ? null : new Vec3(Mth.floor(folded.x) + 0.5, 0.0, Mth.floor(folded.z) + 0.5);
	}
}
