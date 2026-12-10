package dev.cubism.seam;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * 桶、船和睡莲射线的眼睛位置。准星从摄像机的眼睛位置出发，而客户端会按自己的选项
 * 对其做平滑和倾斜，因此服务器无法推算出来：{@link SeamCrossing#shownEye} 在棱处可能偏差多达半个
 * 方块，桶会装填准星所指方块旁边的方块。客户端在每次使用物品时发送其眼睛位置。
 * 服务器仍从该位置执行自己的射线、触及距离和碰撞检查。基于 Shilohr 的
 * 拉取请求 #44 中的物品眼睛位置。
 */
public final class ItemAim {
	/** 发送的眼睛位置可以距原版眼睛位置多远，以缩放为 1 时的方块计。 */
	private static final double MAX_OFFSET = 2.0;

	/** 从本地玩家获取的摄像机眼睛位置。服务器不加载客户端类。 */
	public interface Source {
		Vec3 cubism$itemEye();
	}

	private record Sent(int sequence, Vec3 offset) {
	}

	private static final Map<Player, Sent> SENT = new WeakHashMap<>();
	private static final ThreadLocal<@Nullable Vec3> ACTIVE = new ThreadLocal<>();

	private ItemAim() {
	}

	public static Vec3 eye(Player player, Vec3 vanillaEye) {
		Vec3 active = ACTIVE.get();
		if (active != null) {
			return active;
		}
		return player instanceof Source source ? source.cubism$itemEye() : SeamCrossing.shownEye(player, vanillaEye);
	}

	/** 物品使用 {@code sequence} 时摄像机的眼睛位置，以相对于脚部的偏移表示。 */
	public static void receive(Player player, int sequence, Vec3 offset) {
		SENT.put(player, new Sent(sequence, offset));
	}

	/** 若客户端为物品使用 {@code sequence} 发送了靠近身体的眼睛位置，则从该位置执行此次使用。 */
	public static <T> T use(Player player, int sequence, Supplier<T> action) {
		Sent sent = SENT.remove(player);
		Vec3 vanillaEye = player.getEyePosition();
		if (sent == null || sent.sequence() != sequence
			|| !Double.isFinite(sent.offset().lengthSqr()) || sent.offset().distanceTo(vanillaEye.subtract(player.position())) > MAX_OFFSET * player.getScale()) {
			return action.get();
		}
		ACTIVE.set(SeamCrossing.clearEye(player, vanillaEye, player.position().add(sent.offset())));
		try {
			return action.get();
		} finally {
			ACTIVE.remove();
		}
	}
}
