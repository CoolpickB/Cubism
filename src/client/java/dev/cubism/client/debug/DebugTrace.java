package dev.cubism.client.debug;

import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.debug.LoadTrace;
import dev.cubism.seam.SeamInteraction;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * 为 {@code /cubetrace} 启动的追踪添加额外的行：慢帧、玩家在棱附近的下落，以及
 * 绘制在奇怪位置的实体。没有追踪运行时不写入任何内容。
 */
public final class DebugTrace {
	/** 比最近若干帧的平均值长出这么多的帧被视为慢帧。 */
	private static final double SLOW_FACTOR = 2.0;
	private static final long SLOW_MIN_NANOS = 25_000_000L;
	/** 旧位置与当前位置相距这么远的实体，会在一帧内被绘制在两者之间。 */
	private static final double ENTITY_JUMP = 6.0;
	/** 超出其自身区域对角线这么远的实体位于被清空的空气中。 */
	private static final double PAST_DIAGONAL = 3.0;

	private static double averageNanos;

	private DebugTrace() {}

	public static void frame(long nanos) {
		if (averageNanos > 0.0 && nanos > SLOW_MIN_NANOS && nanos > averageNanos * SLOW_FACTOR) {
			LocalPlayer player = Minecraft.getInstance().player;
			LoadTrace.event(String.format(Locale.ROOT, "slow frame %.1f ms (avg %.1f) player=%s face=%d", nanos / 1e6, averageNanos / 1e6,
				player == null ? "-" : vec(player.position()), player == null ? -1 : face(player.getX(), player.getZ())));
		}
		averageNanos = averageNanos == 0.0 ? nanos : averageNanos * 0.95 + nanos * 0.05;
	}

	/** 玩家下落或跳跃时每刻一行。 */
	public static void fall(LocalPlayer player) {
		SeamLayout layout = SeamClient.layout;
		if (!LoadTrace.active() || layout == null || player.onGround() || player.getAbilities().flying) {
			return;
		}
		Vec3 center = player.getBoundingBox().getCenter();
		@Nullable Vec3 pull = layout.gravity.airGravity(center.x, center.y, center.z);
		Vec3 velocity = player.getDeltaMovement();
		LoadTrace.event(String.format(Locale.ROOT, "fall pos=%s face=%d vel=%s speed=%.3f pull=%s fallFlying=%b",
			vec(player.position()), face(player.getX(), player.getZ()), vec(velocity), velocity.length(), pull == null ? "down" : vec(pull), player.isFallFlying()));
	}

	/** 记录被绘制在两个相距很远的位置之间、位于所有区域之外，或位于其区域被清空空气中的实体。 */
	public static void entity(Entity entity, float partialTicks) {
		SeamLayout layout = SeamClient.layout;
		if (!LoadTrace.active() || layout == null) {
			return;
		}
		Vec3 pos = entity.position();
		// 渲染器从 xOld 开始插值。提取循环会为尚未执行刻的实体设置它。
		Vec3 old = entity.tickCount == 0 ? pos : entity.oldPosition();
		int face = face(pos.x, pos.z);
		int oldFace = face(old.x, old.z);
		Vec3 center = entity.getBoundingBox().getCenter();
		String why = old.distanceTo(pos) > ENTITY_JUMP ? "jump"
			: face != oldFace ? "oldInOtherRegion"
			: face < 0 ? "noRegion"
			: layout.crossingFace(center.x, center.y, center.z, PAST_DIAGONAL) >= 0 ? "pastDiagonal"
			: null;
		Vec3 camera = Minecraft.getInstance().gameRenderer.mainCamera().position();
		boolean otherFace = face >= 0 && face != face(camera.x, camera.z);
		if (why == null && otherFace && entity.tickCount == 0 && entity.level().getGameTime() % 20 == 0) {
			why = "notTicking";
		}
		if (why == null) {
			return;
		}
		LoadTrace.event(String.format(Locale.ROOT, "entity %s %s id=%d pos=%s old=%s face=%d oldFace=%d age=%d partial=%.2f camera=%s cameraFace=%d",
			why, net.minecraft.world.entity.EntityType.getKey(entity.getType()), entity.getId(), vec(pos), vec(old), face, oldFace,
			entity.tickCount, partialTicks, vec(camera), face(camera.x, camera.z)));
	}

	private static int face(double x, double z) {
		SeamLayout layout = SeamClient.layout;
		return layout == null ? -1 : SeamInteraction.regionFace(layout, x, z);
	}

	private static String vec(Vec3 v) {
		return String.format(Locale.ROOT, "(%.2f, %.2f, %.2f)", v.x, v.y, v.z);
	}
}
