package dev.cubism.client;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.state.MinecartRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * 从棱前的铁轨驶向棱对面铁轨、下方没有铁轨的矿车。旧物理的矿车在此处平滑过渡，并像在斜坡上一样
 * 指向行进方向：原版会把它在新面的框架中平放绘制。实验性物理的矿车在到达对角线时于客户端跨越，
 * 参见 {@link #crossWhenThere}。
 */
public final class CrossingCarts {
	/**
	 * 在服务端已跨越、被带入新区域的实体：它原来所在的位置、旧坐标，以及对旧物理的矿车而言，
	 * 它离开的那段铁轨的方向（已转向，参见 {@link #easing}）。
	 */
	public record Carried(Vec3 position, Vec3 old, @Nullable Vec3 railWay) {}

	/** 已跨越的矿车，附带跨越时的刻以及最后的姿态、偏航角和俯仰角。 */
	private static final Map<AbstractMinecart, Easing> EASING = new WeakHashMap<>();
	/**
	 * 跨越中的矿车若在这么多刻内找不到铁轨，就视为脱轨，并按原版方式绘制。它滑行的时长也是这么多。
	 * 慢速矿车越过棱处的空隙约需 3 秒，而设为 2 秒时它会在途中变平。
	 */
	private static final int MAX_TICKS = 200;
	/** 跨越中的矿车在没有服务端更新的情况下，最多按其最后一步继续移动这么多刻。 */
	private static final int MAX_COAST = 2;

	/** 客户端绘制的矿车比服务端落后约三刻，在一次缓慢的更新后还会再多落后一些。 */
	private static final int MAX_HELD_TICKS = 40;

	/** 从区域 {@code from} 到 {@code to} 的一次跨越。在 {@link #MAX_HELD_TICKS} 内未到达的，就在原地跨越。 */
	private record Held(int from, int to, int since) {}

	/** 在服务端已跨越、但在这里尚未跨越的实验性物理矿车，参见 {@link #crossWhenThere}。 */
	private static final Map<AbstractMinecart, Held> HELD = new WeakHashMap<>();
	/** 在这里已跨越、此后尚未找到铁轨的实验性物理矿车，附带跨越时的刻。 */
	private static final Map<AbstractMinecart, Integer> OVER_GAP = new WeakHashMap<>();

	private CrossingCarts() {}

	/**
	 * 实验性物理的矿车是否正越过棱处没有铁轨的空隙。原版会让脱轨矿车的声音停止，并根据水平移动
	 * 计算声音的速度，而矿车竖直上下行驶时水平移动为零：每次跨越时声音都会中断。
	 */
	public static boolean overGap(AbstractMinecart cart) {
		if (HELD.containsKey(cart)) {
			return true;
		}
		Integer since = OVER_GAP.get(cart);
		if (since == null) {
			return false;
		}
		if (cart.isOnRails() || cart.tickCount - since > MAX_HELD_TICKS) {
			OVER_GAP.remove(cart);
			return false;
		}
		return true;
	}

	/**
	 * 暂缓实验性物理矿车从区域 {@code from} 到 {@code to} 的跨越。在矿车到达之前发生的反向跨越
	 * 会取消被暂缓的那次。
	 */
	public static void holdCrossing(AbstractMinecart cart, int from, int to) {
		Held held = HELD.get(cart);
		if (held == null) {
			HELD.put(cart, new Held(from, to, cart.tickCount));
		} else if (held.from == to && held.to == from) {
			HELD.remove(cart);
		}
	}

	/** 从被暂缓矿车将要前往的区域回到其当前所在区域的面变换；未被暂缓时为 null。 */
	public static int @Nullable [] heldMotionBack(AbstractMinecart cart, SeamLayout layout) {
		Held held = HELD.get(cart);
		return held == null ? null : layout.motion(held.to, held.from);
	}

	/**
	 * 实验性物理的矿车或其乘客在原版基础上额外绘制的位置，或为 null。跨越会像在服务端一样让矿车绕其
	 * 碰撞箱中心转动，而原版会沿面的上方把模型挂在该中心之下。这个上方在对角线处转过 90 度，因此每次
	 * 跨越时模型及其乘客都会沿行进方向向后跳半格。在棱的曲面上，模型改为沿曲面的上方悬挂：它在对角线处
	 * 对两个区域都相同，而在面平坦的地方就是面的上方。
	 */
	public static @Nullable Vec3 curveOffset(Entity entity, float partialTicks) {
		AbstractMinecart cart = entity instanceof AbstractMinecart self ? self : entity.getVehicle() instanceof AbstractMinecart vehicle ? vehicle : null;
		SeamLayout layout = cart == null ? null : SeamLayout.of(cart.level());
		if (layout == null || !(cart.getBehavior() instanceof NewMinecartBehavior behavior)) {
			return null;
		}
		double halfHeight = cart.getBbHeight() / 2.0;
		Vec3 middle = (behavior.cartHasPosRotLerp() ? behavior.getCartLerpPosition(partialTicks) : cart.getPosition(partialTicks)).add(0.0, halfHeight, 0.0);
		int region = SeamInteraction.regionFace(layout, middle.x, middle.z);
		Vec3 gravity = region < 0 || region == SeamLayout.SPACE ? null : layout.gravity.airGravity(middle.x, middle.y, middle.z, layout.edgeRounding());
		if (gravity == null || gravity.lengthSqr() < 1.0E-12) {
			return null;
		}
		Vec3 offset = new Vec3(0.0, 1.0, 0.0).add(gravity.normalize()).scale(halfHeight);
		return offset.lengthSqr() < 1.0E-10 ? null : offset;
	}

	/**
	 * 在一刻的插值之后运行。客户端绘制实验性物理的矿车最多比服务端落后三刻，因此跨越会在矿车到达棱之前
	 * 传到客户端。当矿车中心越过对角线时，矿车、它的步进和乘客会移入新区域。服务端会在对角线之前就把铁轨
	 * 上的矿车交接过去，但在那里两个面的相机倾斜并不相同：在那个位置跨越时，乘客的相机会跳动 15 度。
	 * 没有剩余步进、静止的矿车会在原地跨越，否则它会卡在墙里。
	 */
	public static void crossWhenThere(AbstractMinecart cart) {
		Held held = HELD.get(cart);
		SeamLayout layout = SeamLayout.of(cart.level());
		if (held == null || layout == null || !(cart.getBehavior() instanceof NewMinecartBehavior behavior)) {
			HELD.remove(cart);
			return;
		}
		Vec3 middle = cart.getBoundingBox().getCenter();
		boolean stands = behavior.lerpSteps.isEmpty() && behavior.currentLerpSteps.isEmpty() && cart.position().distanceToSqr(cart.oldPosition()) < 1.0E-8;
		if (layout.crossingFace(middle.x, middle.y, middle.z, 0.0) < 0 && !stands && cart.tickCount - held.since <= MAX_HELD_TICKS) {
			return;
		}
		HELD.remove(cart);
		OVER_GAP.put(cart, cart.tickCount);
		int[] m = layout.motion(held.from, held.to);
		LocalPlayer player = Minecraft.getInstance().player;
		if (player != null && cart.hasIndirectPassenger(player)) {
			CubeFlight.carriedAcross(player, held.from, held.to, middle.y);
		}
		behavior.lerpSteps.replaceAll(step -> SeamCrossing.turnedStep(m, step, cart));
		behavior.currentLerpSteps.replaceAll(step -> SeamCrossing.turnedStep(m, step, cart));
		behavior.oldLerp = SeamCrossing.turnedStep(m, behavior.oldLerp, cart);
		// 没有剩余步进时，矿车按其自身的旋转绘制，而那仍是旧区域的旋转。
		NewMinecartBehavior.MinecartStep pose = SeamCrossing.turnedStep(m, new NewMinecartBehavior.MinecartStep(cart.position(), Vec3.ZERO, cart.getYRot(), cart.getXRot(), 0.0F), cart);
		cart.setYRot(pose.yRot());
		cart.setXRot(pose.xRot());
		Vec3 old = cart.oldPosition();
		cart.setPos(SeamCrossing.turnedFeet(m, cart, cart.position()));
		cart.setOldPosAndRot(SeamCrossing.turnedFeet(m, cart, old), pose.yRot(), pose.xRot());
	}

	private static final class Easing {
		private final int since;
		private float yRot = Float.NaN;
		private float xRot;
		private Vec3 step = Vec3.ZERO;
		private int coasted;
		private Vec3 beforeCoast = Vec3.ZERO;
		/** 矿车已回到它停下的位置，只有在服务端更新后才会再次滑行。 */
		private boolean stopped;
		private boolean onRail;
		/** 姿态所指向的单位方向，在第一次之前为 null。 */
		private @Nullable Vec3 way;

		private Easing(int since) {
			this.since = since;
		}

		/** 原版也同样按单位方向来指向铁轨上的矿车。 */
		private void point(Vec3 way) {
			this.way = way;
			this.yRot = (float) Math.toDegrees(Math.atan2(way.z, way.x));
			// 原版取 atan(y) * 73，在铁轨的 45 度以内接近真实角度，并在 57 度处封顶。
			// 在曲面上方向会变得竖直，矿车在那里会偏离它所在的面 33 度。
			this.xRot = (float) Math.toDegrees(Math.asin(Mth.clamp(way.y, -1.0, 1.0)));
		}
	}

	/** 让跨越中矿车的姿态沿 {@code way} 开始，即它离开的铁轨转入新区域后的方向（若已知）。 */
	public static void easing(AbstractMinecart cart, @Nullable Vec3 way) {
		Easing easing = new Easing(cart.tickCount);
		way = way == null ? null : acrossEdge(cart, way);
		if (way != null && way.lengthSqr() >= 1.0E-6) {
			easing.point(way.normalize());
		}
		EASING.put(cart, easing);
	}

	/**
	 * 在一刻的插值之后运行。跨越在服务端的两次更新之间传到客户端，因此矿车会平滑移到该处，然后静止到
	 * 下一次更新，服务端卡顿时又会静止。没有移动的跨越中矿车会按其最后一步继续移动。若一直没有更新，
	 * 它会回到停下的位置：服务端不会为静止的矿车发送任何数据。
	 */
	public static void coast(AbstractMinecart cart) {
		Easing easing = EASING.get(cart);
		if (easing == null || !(cart.getBehavior() instanceof OldMinecartBehavior)) {
			return;
		}
		if (cart.tickCount - easing.since > MAX_TICKS) {
			EASING.remove(cart);
			return;
		}
		if (easing.stopped) {
			var target = cart.getInterpolation().target();
			if (target == null || target.position().equals(easing.beforeCoast)) {
				return;
			}
			easing.stopped = false;
		}
		Vec3 moved = cart.position().subtract(cart.oldPosition());
		if (moved.lengthSqr() >= 1.0E-6 && easing.coasted == 0) {
			easing.step = moved;
		} else if (cart.getInterpolation().hasActiveInterpolation()) {
			// 矿车滑行期间收到了更新。
			easing.coasted = 0;
		} else if (easing.coasted < MAX_COAST && easing.step.lengthSqr() >= 1.0E-6) {
			if (easing.coasted++ == 0) {
				easing.beforeCoast = cart.position();
			}
			cart.setPos(cart.position().add(easing.step));
		} else if (easing.coasted == MAX_COAST) {
			easing.coasted = 0;
			easing.step = Vec3.ZERO;
			easing.stopped = true;
			cart.moveOrInterpolateTo(easing.beforeCoast, cart.getYRot(), cart.getXRot());
		}
	}

	/**
	 * 原版把铁轨上的矿车绘制在前后各 0.3 格处铁轨的中点，没有铁轨的一侧则取矿车本身。于是在棱处空隙之前
	 * 的最后一段铁轨上，矿车会上浮或下沉 0.15 格，并倾斜一半的角度。现在缺失的一侧改为沿直线延伸。
	 */
	private static void endOfRail(MinecartRenderState state) {
		if (state.posOnRail == null || state.frontPos == null || state.backPos == null || state.frontPos == state.backPos) {
			return;
		}
		if (state.frontPos == state.posOnRail) {
			state.frontPos = state.posOnRail.scale(2.0).subtract(state.backPos);
		} else if (state.backPos == state.posOnRail) {
			state.backPos = state.posOnRail.scale(2.0).subtract(state.frontPos);
		}
	}

	/**
	 * 矿车在棱的曲面上的方向：笔直横跨棱并沿着曲面，朝矿车行进的一侧。姿态只有偏航角和俯仰角而没有
	 * 翻滚角，因此只有在笔直指向横跨棱的方向时才贴合曲面。从棱处的弯轨驶出的矿车也会沿棱行进，于是
	 * 被侧翻着绘制。服务端在那里还会让矿车以比曲面更陡的角度移动，而沿该移动的姿态会让矿车竖立起来。
	 */
	private static Vec3 acrossEdge(AbstractMinecart cart, Vec3 way) {
		SeamLayout layout = SeamLayout.of(cart.level());
		Vec3 middle = cart.getBoundingBox().getCenter();
		int region = layout == null ? -1 : SeamInteraction.regionFace(layout, middle.x, middle.z);
		Vec3 gravity = region < 0 || region == SeamLayout.SPACE ? null : layout.gravity.airGravity(middle.x, middle.y, middle.z, layout.edgeRounding());
		Vec3 along = gravity == null ? Vec3.ZERO : gravity.cross(new Vec3(0.0, 1.0, 0.0));
		if (along.lengthSqr() < 1.0E-4) {
			return way;
		}
		Vec3 across = along.cross(gravity).normalize();
		double side = way.dot(across);
		if (Math.abs(side) < 1.0E-4) {
			return way;
		}
		across = across.scale(Math.signum(side));
		// 越过对角线后，曲面在该区域中是竖直的，由竖直向上或向下的方向得到的偏航角只是噪声：
		// 矿车会沿棱转向而侧翻。它朝曲面延伸而来的方向倾斜，即顺着重力向下。
		Vec3 lean = new Vec3(gravity.x, 0.0, gravity.z).normalize().scale(-Math.signum(across.y));
		return across.add(lean.scale(1.0E-3));
	}

	/**
	 * 原版在所绘制矿车所在的方块及其下方方块中查找铁轨。沿棱的曲面驶上斜坡的矿车，在斜坡顶端会被
	 * 绘制得略低于铁轨，位于该铁轨下方的方块中，于是有一帧它被当作没有铁轨来绘制：平放且掉头。
	 */
	private static void railBelowTop(AbstractMinecart cart, MinecartRenderState state) {
		if (state.posOnRail != null || !(cart.getBehavior() instanceof OldMinecartBehavior behavior) || SeamLayout.of(cart.level()) == null) {
			return;
		}
		double y = state.y + 0.125;
		Vec3 pos = behavior.getPos(state.x, y, state.z);
		if (pos != null) {
			Vec3 front = behavior.getPosOffs(state.x, y, state.z, 0.3F);
			Vec3 back = behavior.getPosOffs(state.x, y, state.z, -0.3F);
			state.posOnRail = pos;
			state.frontPos = front == null ? pos : front;
			state.backPos = back == null ? pos : back;
		}
	}

	/** 让已跨越的旧物理矿车沿其方向指向，直到它重新上轨；原版在铁轨上也同样让它倾斜。 */
	public static void pose(AbstractMinecart cart, MinecartRenderState state) {
		railBelowTop(cart, state);
		endOfRail(state);
		Easing easing = EASING.get(cart);
		if (easing == null) {
			return;
		}
		// 原版的插值会在服务端两次更新之间停止，因此无法判断方向何时结束。
		// 矿车找到铁轨后仍保留在列表中，供 coast() 使用。
		easing.onRail |= state.posOnRail != null;
		if (easing.onRail || cart.tickCount - easing.since > MAX_TICKS) {
			return;
		}
		Vec3 way = acrossEdge(cart, cart.position().subtract(cart.oldPosition()));
		// 客户端等待服务端时没有移动的一刻，会保持最后的姿态。原版会把它平放绘制。
		if (way.lengthSqr() >= 1.0E-6) {
			way = way.normalize();
			// 原版让矿车沿铁轨指向，有时与其行进方向相反。姿态保持它原有的朝向端，
			// 否则矿车会在驶入空隙时掉头，在对面的铁轨上又掉头一次，其明暗也会翻转。
			if (easing.way != null && way.dot(easing.way) < 0.0) {
				way = way.scale(-1.0);
			}
			easing.point(way);
		}
		if (!Float.isNaN(easing.yRot)) {
			state.yRot = easing.yRot;
			state.xRot = easing.xRot;
		}
	}
}
