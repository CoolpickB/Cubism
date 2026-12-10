package dev.cubism.client.compat;

import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import org.jspecify.annotations.Nullable;

/**
 * 本地玩家位于太空区域时，Xaero 的小地图和世界地图把它放在哪里。太空存储在距离各面 1000 万格之外，
 * 因此地图在那里只显示一片空白。改为把玩家固定在面所在行的中部之外的某一点：小地图什么也不显示，
 * 而世界地图打开时离各面足够近，可以平移过去。
 */
public final class XaeroSpace {
	/** 固定点超出各面条带的距离，大于小地图缩小时所显示的范围。 */
	private static final double MARGIN = 512.0;

	private XaeroSpace() {}

	public static boolean pinned(Entity entity) {
		SeamLayout layout = SeamClient.layout;
		return layout != null && entity instanceof LocalPlayer && layout.regionOfX(Mth.floor(entity.getX())) == SeamLayout.SPACE;
	}

	public static double x() {
		SeamLayout layout = SeamClient.layout;
		return (layout.offsetX(0) + layout.offsetX(SeamLayout.FACES.length - 1)) / 2.0;
	}

	public static double z() {
		return -(SeamClient.layout.spacing / 2.0 + MARGIN);
	}
}
