package dev.cubism.client;

import dev.cubism.client.compat.BarrelRoll;
import dev.cubism.client.render.SeamRenderer;
import dev.cubism.cube.SeamLayout;
import dev.cubism.debug.LoadTrace;
import dev.cubism.gravity.GravityEntityAccess;
import dev.cubism.gravity.GravityLock;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * 本地玩家飞行时的空中框架：使用鞘翅，或处于创造或旁观飞行中。它的上方是玩家下方圆角立方体表面的方向，
 * 即 {@code CubeGravity.airGravity} 的反向。在面的平坦部分上方，它就是该面的框架。在棱上方它随表面转动，
 * 在对角线上则位于两个面的正中，因此该框架在跨越时没有跳变。
 *
 * <p>飞行物理、鼠标视角和相机都在这个框架中工作。面框架中的视线会变为空中框架中的偏航角和俯仰角，
 * 原版在那里移动玩家，结果再转换回来。飞行开始和结束时，该框架会在 {@link #EASE_TICKS} 刻内平滑过渡。
 * 此处的所有状态都只在客户端线程上使用。
 */
public final class CubeFlight {
	private static final float EASE_TICKS = 8.0F;
	/** 关闭“棱处相机倾斜”选项时，越过棱的视角转动半径。 */
	private static final double TILT_OFF_RADIUS = 2.0;
	/** 空中框架中的俯仰角与竖直向上或向下保持这么远的距离，因为在那里无法得到偏航角。 */
	private static final float MAX_PITCH = 89.9F;

	private static float weight;
	private static float weightO;
	/** 玩家在创造或旁观模式下飞行的距离，此时越过棱的转动半径随高度增长。 */
	private static float wideWeight;
	private static float wideWeightO;
	/** Steadfast 锁定对框架的保持程度，以及它保持的最后一个框架，使框架在锁定开始或结束时平滑过渡。 */
	private static float lockWeight;
	private static float lockWeightO;
	private static final Quaternionf lastLocked = new Quaternionf();
	private static boolean hasLastLocked;
	/** 原版在空中框架中移动玩家时为 true，此时速度和视线都处于该框架中。 */
	private static boolean inFrame;
	private static final Quaternionf physicsFrame = new Quaternionf();
	private static float worldYRot;
	private static float worldXRot;
	/**
	 * 本地玩家在太空区域中的视角框架，逐刻通过其上方的最短转动来延续。太空以 UP 面的框架存储，
	 * 而仅由该上方构造的框架在 DOWN 面正下方会绕其上方旋转，因为那里转向上方是绕不明确轴的半圈转动。
	 */
	private static final Quaternionf spaceFrame = new Quaternionf();
	private static boolean hasSpaceFrame;
	/**
	 * 太空区域中飞行以及外逸层之外太空的视角框架。它不跟随引力：视线像在地面上一样绕其上方转动，
	 * 越过竖直向上或向下的视线会带着框架一起翻转，因此视角可以无翻滚地翻圈。
	 */
	private static final Quaternionf freeFrame = new Quaternionf();
	/** {@link #freeFrame} 是否生效。它立即开始和结束：由相机平滑处理结束过程（参见 {@link #freeEnded}）。 */
	private static boolean free;
	private static int freeRegion = -1;
	private static final Quaternionf lastView = new Quaternionf();
	private static final double FREE_RETURN_GAP = 8.0;
	private static boolean freeEnded;
	/** 跨越前的最后几刻和跨越后的几刻，用于加载追踪。 */
	private static final ArrayDeque<String> RECENT_TICKS = new ArrayDeque<>();
	private static int traceTicksLeft;

	private CubeFlight() {}

	/**
	 * 获取玩家视角框架的位置，表示为相对玩家的偏移。越过棱的转动取决于高度，因此一级楼梯或台阶会在一刻内
	 * 让视角倾斜几度，跳跃也会让它上下晃动。步行时该点平滑跟随地面，跳跃不会抬高它。在载具中它就在玩家处。
	 * 滑翔时它平滑移向玩家，创造飞行则保持它，直到视角融入飞行框架（参见 freeViewFrame）。
	 */
	private static Vec3 viewOffset = Vec3.ZERO;
	private static Vec3 viewOffsetO = Vec3.ZERO;
	private static double groundY;
	private static int viewFace = -1;
	private static final double VIEW_EASE = 0.35;
	/**
	 * 平滑点落后于目标的最大距离。这样下落时视角以下落速度移动并落后一格，而若在更大差距时直接跳到位，
	 * 视角会在一刻内倾斜多达 20 度。
	 */
	private static final double VIEW_MAX_LAG = 1.0;

	private static void tickViewY(LocalPlayer player, boolean flies) {
		SeamLayout layout = SeamLayout.of(player.level());
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, player.getX(), player.getZ());
		double y = player.getY();
		viewOffsetO = viewOffset;
		if (face != viewFace && face >= 0 && viewFace >= 0) {
			// 旧面的上方在新面中是横向的。若在新面中保留为高度，半格的滞后会在跨越时
			// 让视角移动 4 到 7 度。
			int[] m = layout.motion(viewFace, face);
			viewOffset = SeamInteraction.rotate(m, viewOffset);
			viewOffsetO = SeamInteraction.rotate(m, viewOffsetO);
			// 越过棱的下落在新面的框架中是向上移动。若当作从跨越处开始的跳跃来保持，视角会
			// 落后三分之一格，转动在两刻内减慢一半。在下一次着地之前，
			// 没有可依附的地面。
			groundY = Double.POSITIVE_INFINITY;
			traceLine(String.format(Locale.ROOT, "  view: face %d -> %d ground=%b y=%.2f offset=%.2f %.2f %.2f", viewFace, face, player.onGround(), y, viewOffset.x, viewOffset.y, viewOffset.z));
		}
		if (player.onGround()) {
			groundY = y;
		}
		// 若保持在起飞处的地面，在高处结束的飞行会让视角从远在下方的点重新融入。
		boolean flown = flies && wideWeightO >= 1.0F;
		if (player.isPassenger() || face < 0 || viewFace < 0 || flown) {
			viewOffset = Vec3.ZERO;
			viewOffsetO = Vec3.ZERO;
			groundY = y;
		} else if (player.isFallFlying()) {
			// 滑翔在空中开始，而该点之前保持在地面。若立即设到玩家处，它会在一刻内
			// 上移多达一格，倾斜随之跳变。
			viewOffset = viewOffset.scale(1.0 - VIEW_EASE);
			groundY = y;
		} else {
			Vec3 target = new Vec3(0.0, player.onGround() ? 0.0 : Math.min(0.0, groundY - y), 0.0);
			// 玩家上下移动时该点保持其高度，然后平滑跟随目标。若仅作为偏移来平滑，
			// 它会随玩家升起：跳跃时约 0.4 格，在楼梯上则是整整一级。
			Vec3 held = viewOffset.subtract(0.0, y - player.yo, 0.0);
			Vec3 lag = held.add(target.subtract(held).scale(VIEW_EASE)).subtract(target);
			viewOffset = target.add(lag.length() > VIEW_MAX_LAG ? lag.scale(VIEW_MAX_LAG / lag.length()) : lag);
		}
		viewFace = face;
	}

	/** 让框架平滑进入或退出，然后在玩家飞过对角线时执行跨越。 */
	public static void tick(LocalPlayer player) {
		weightO = weight;
		wideWeightO = wideWeight;
		lockWeightO = lockWeight;
		SeamLayout tickLayout = SeamLayout.of(player.level());
		boolean wide = tickLayout != null && player.getAbilities().flying && !player.isFallFlying() && !player.isPassenger();
		// 自由框架会掩盖飞行半径，因此在其背后权重立即到达目标。若在自由框架结束后
		// 才平滑，视角会倾斜若干刻，视线也会随之转动。
		wideWeight = free ? (wide ? 1.0F : 0.0F) : Mth.clamp(wideWeight + (wide ? 1.0F : -1.0F) / EASE_TICKS, 0.0F, 1.0F);
		boolean held = tickLayout != null && GravityLock.locked(player);
		lockWeight = Mth.clamp(lockWeight + (held ? 1.0F : -1.0F) / EASE_TICKS, 0.0F, 1.0F);
		if (held) {
			lastLocked.set(lockedFrame(tickLayout, player));
			hasLastLocked = true;
		}
		boolean flies = SeamLayout.of(player.level()) != null && SeamCrossing.flies(player);
		weight = Mth.clamp(weight + (flies ? 1.0F : -1.0F) / EASE_TICKS, 0.0F, 1.0F);
		float startYRot = player.getYRot();
		float startXRot = player.getXRot();
		if (flies || !player.isPassenger() && !player.isSpectator() || SeamCrossing.ridden(player.getRootVehicle()) == player) {
			cross(player, flies);
		}
		float crossYRot = player.getYRot();
		float crossXRot = player.getXRot();
		tickSpaceFrame(player);
		tickFreeFrame(player, wide, held);
		tickViewY(player, flies);
		carryLook(player);
		traceTick(player);
		traceLook(player);
	}

	/** 上一刻结束时视角框架的上方（在面框架中），以及它所在的面区域。 */
	private static final Vector3f lastUp = new Vector3f(0.0F, 1.0F, 0.0F);
	private static int lastUpFace = -1;

	/** 视线随之转动的、跨越时上方最大转角的余弦值：30 度。 */
	private static final float SEAM_CARRY_MIN_COS = 0.866F;

	/** 滑翔使视角框架倾斜后逐渐消退的、屏幕绕视线的翻滚角，单位为弧度。 */
	private static float glideRoll;
	private static float glideRollO;
	private static final float GLIDE_ROLL_KEEP = 0.9F;

	private static Vec3 lastPosition = Vec3.ZERO;
	private static final double TELEPORT_DISTANCE = 8.0;

	/** 玩家与上一刻放置它的位置（经面变换延续）之间的距离，是否超过一步所能达到的范围。 */
	private static boolean teleported(SeamLayout layout, int lastFace, int face, Vec3 position) {
		Vec3 last = lastPosition;
		if (face != lastFace) {
			int[] m = layout.motion(lastFace, face);
			if (m[4] == -1 && lastFace != SeamLayout.SPACE && face != SeamLayout.SPACE) {
				return true;
			}
			last = new Vec3(
				m[0] * last.x + m[1] * last.y + m[2] * last.z + m[9],
				m[3] * last.x + m[4] * last.y + m[5] * last.z + m[10],
				m[6] * last.x + m[7] * last.y + m[8] * last.z + m[11]);
		}
		return last.distanceToSqr(position) > TELEPORT_DISTANCE * TELEPORT_DISTANCE;
	}

	/**
	 * 让视线随视角框架的上方转动，即从上一个上方到当前上方的最短转动，与具有圆形星球的游戏做法相同。
	 * 这样视线保持与上方的夹角：若在框架于其下倾斜时视线在面中保持不动，它会越过框架的正下方，那里框架中
	 * 的偏航角会翻转，于是按键会朝反方向行走，相机也会翻转，每刻来回反复。
	 */
	private static void carryLook(LocalPlayer player) {
		glideRollO = glideRoll;
		glideRoll *= GLIDE_ROLL_KEEP;
		SeamLayout layout = SeamLayout.of(player.level());
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, player.getX(), player.getZ());
		Quaternionf view = viewFrame(player, 1.0F);
		Vector3f up = view.transform(new Vector3f(0.0F, 1.0F, 0.0F));
		Vector3f last = new Vector3f(lastUp);
		int lastFace = lastUpFace;
		lastUp.set(up);
		lastUpFace = face;
		if (inFrame || face < 0) {
			return;
		}
		if (BarrelRoll.rolling(player)) {
			// 本模组的翻滚让屏幕保持向上。翻滚停止时，屏幕上方会重新由偏航角得出。
			screenUpState = ScreenUp.NONE;
			glideRoll = 0.0F;
			glideRollO = 0.0F;
			return;
		}
		boolean tiltEnds = screenUpState == ScreenUp.TILTED && isIdentity(view);
		// 刚加入的世界或传送不保留之前的屏幕上方：否则它会停留在旧位置的框架中，
		// 以错误的方式倾斜，直到视线改变。
		Vec3 position = player.position();
		boolean placed = lastFace < 0 || teleported(layout, lastFace, face, position);
		lastPosition = position;
		if (placed) {
			screenUpState = ScreenUp.NONE;
		}
		syncScreenUp(player, view);
		if (placed) {
			upright(screenUp, syncedLook, view);
			lastUp.set(up);
		}
		screenUpO.set(screenUp);
		// 自由框架只随视线转动。它结束时，屏幕在引力框架中转为竖直，而视线保持不变：
		// 若延续下来，看向星球的视线会摆向地平线。
		if (free || freeEnded) {
			upright(screenUp, syncedLook, view);
			// 结束时相机从最后的视角平滑过渡，因此屏幕上方不会在这一刻内同时移动。
			screenUpO.set(screenUp);
			return;
		}
		// 倾斜已结束，偏航角取了屏幕朝向。倾斜的最后一步只有零点几度，但若此后
		// 继续延续，它会让接近正下方的偏航角移动 20 度，屏幕也随之翻滚。
		if (placed || tiltEnds) {
			return;
		}
		if (face != lastFace) {
			// 跨越按面变换转动了视线，因此上一个上方也以同样方式转动。
			int[] m = layout.motion(lastFace, face);
			last.set(m[0] * last.x + m[1] * last.y + m[2] * last.z, m[3] * last.x + m[4] * last.y + m[5] * last.z, m[6] * last.x + m[7] * last.y + m[8] * last.z);
		}
		if (last.distanceSquared(up) < 1.0E-12F) {
			return;
		}
		// 滑翔会让视线保持在玩家所设的位置：若延续下来，在小圆角上快速滑翔会在几刻内让视线转动 90
		// 度，转向新面并扎进那里的地面。屏幕仍会随倾斜调平。
		// 调平需要若干刻完成：若立即调平，在小圆角上快速滑翔会让屏幕猛地一下翻滚。
		if (player.isFallFlying()) {
			Vector3f before = new Vector3f(screenUp);
			upright(screenUp, syncedLook, view);
			glideRoll += (float) Math.atan2(new Vector3f(screenUp).cross(before).dot(syncedLook), screenUp.dot(before));
			return;
		}
		if (face != lastFace && last.dot(up) < SEAM_CARRY_MIN_COS) {
			// 视角没有随地面倾斜，因此上方在接缝处转过整整一个面。相机会平滑这次
			// 转动（参见 CameraMixin），视线则保持方向。若延续下来，它会在一刻内转动 90 度。
			return;
		}
		float yRot = player.getYRot();
		float xRot = player.getXRot();
		Quaternionf carry = new Quaternionf().rotationTo(last, up);
		Vector3f carried = carry.transform(look(yRot, xRot));
		player.setYRot(yaw(carried, yRot));
		player.setXRot(pitch(carried));
		// 相机在这一刻内显示从上一视线开始的延续，因此摇摆只在这一刻结束时移动。
		player.yBob += player.getYRot() - yRot;
		player.xBob += player.getXRot() - xRot;
		// 头部和身体保持相对视线的偏航角，否则第三人称下的模型会晚一刻转动。
		player.yHeadRot += player.getYRot() - yRot;
		player.yBodyRot += player.getYRot() - yRot;
		carry.transform(screenUp);
		syncedLook.set(look(player.getYRot(), player.getXRot()));
		upright(screenUp, syncedLook, view);
	}

	/**
	 * 本地玩家在面框架中的屏幕上方，分别为这一刻结束时和开始时的值。它作为方向保存，并随视线转动，
	 * 与具有圆形星球的游戏保存相机的方式相同。若由角度推算，它来自接近正下方的视线中不朝正下方的那一小部分，
	 * 因此在那附近微小的变化会让屏幕旋转，屏幕会抖动或翻转。
	 */
	private static final Vector3f screenUp = new Vector3f(0.0F, 1.0F, 0.0F);
	private static final Vector3f screenUpO = new Vector3f(0.0F, 1.0F, 0.0F);
	/** {@link #screenUp} 所对应的视线。 */
	private static final Vector3f syncedLook = new Vector3f(0.0F, 0.0F, 1.0F);
	/** {@link #screenUp} 是否未设置，或者上次是在面框架中还是在倾斜的视角框架中同步的。 */
	private enum ScreenUp { NONE, FLAT, TILTED }
	private static ScreenUp screenUpState = ScreenUp.NONE;

	/**
	 * 当视角框架转回面框架、屏幕上方重新由偏航角得出时，让偏航角取屏幕的朝向。接近正下方的视线可能稍微
	 * 越过正下方，此时其偏航角背离屏幕朝向：倾斜结束的那一刻屏幕会旋转半圈，按键也会朝反方向行走。
	 */
	private static void yawToScreenHeading(LocalPlayer player) {
		float yRot = player.getYRot();
		float change = yaw(heading(look(yRot, player.getXRot()), new Quaternionf()), yRot) - yRot;
		player.setYRot(yRot + change);
		player.yRotO += change;
		swayHand(player, change, 0.0F);
	}

	/**
	 * 当视线发生屏幕上不显示的变化时，同步移动手持物品的摇摆。摇摆会跟随偏航角和俯仰角，因此在接近正下方的
	 * 视线处偏航角跳变半圈时，手会在屏幕上横扫而过。
	 */
	private static void swayHand(LocalPlayer player, float yawChange, float pitchChange) {
		player.yBob += yawChange;
		player.yBobO += yawChange;
		player.xBob += pitchChange;
		player.xBobO += pitchChange;
	}

	/** 对于面框架中给定偏航角和俯仰角的视线，原版所显示的屏幕上方。 */
	private static Vector3f faceScreenUp(float yRot, float xRot) {
		return new Quaternionf().rotationYXZ((float) Math.PI - yRot * Mth.DEG_TO_RAD, -xRot * Mth.DEG_TO_RAD, 0.0F).transform(new Vector3f(0.0F, 1.0F, 0.0F));
	}

	/**
	 * 让屏幕上方与玩家的视线保持一致。在平坦的面上，它就是原版显示的上方。来自其他地方（如原版或服务端）
	 * 的视线变化，会以最短转动带动它。
	 */
	private static void syncScreenUp(LocalPlayer player, Quaternionf view) {
		boolean identity = isIdentity(view);
		if (identity && screenUpState == ScreenUp.TILTED) {
			yawToScreenHeading(player);
		}
		Vector3f look = look(player.getYRot(), player.getXRot());
		if (screenUpState == ScreenUp.NONE || identity) {
			screenUp.set(faceScreenUp(player.getYRot(), player.getXRot()));
			screenUpO.set(faceScreenUp(player.yRotO, player.xRotO));
		} else if (!look.equals(syncedLook, 1.0E-6F)) {
			new Quaternionf().rotationTo(syncedLook, look).transform(screenUp);
			upright(screenUp, look, view);
		}
		syncedLook.set(look);
		screenUpState = identity ? ScreenUp.FLAT : ScreenUp.TILTED;
	}

	/**
	 * 在明确的情况下，让屏幕上方在视角框架中保持竖直。在距正下方或正上方 10 度以内，它只保持与视线垂直，
	 * 因为这里的每次转动都已使其保持竖直。
	 */
	private static void upright(Vector3f up, Vector3f look, Quaternionf view) {
		Vector3f viewUp = view.transform(new Vector3f(0.0F, 1.0F, 0.0F));
		float along = viewUp.dot(look);
		if (Math.abs(along) < 0.985F) {
			up.set(viewUp).fma(-along, look).normalize();
		} else {
			up.fma(-up.dot(look), look).normalize();
		}
	}

	/** 由视线和屏幕上方得出的、屏幕在视角框架中水平朝向的方向。 */
	private static Vector3f heading(Vector3f look, Quaternionf view) {
		Vector3f viewUp = view.transform(new Vector3f(0.0F, 1.0F, 0.0F));
		return new Vector3f(look).mul(screenUp.dot(viewUp)).fma(-look.dot(viewUp), screenUp).normalize();
	}

	/** 供相机使用的本地玩家屏幕上方，位于面框架中。 */
	public static Vector3f screenUp(LocalPlayer player, float partialTicks) {
		syncScreenUp(player, viewFrame(player, 1.0F));
		return new Vector3f(screenUpO).lerp(screenUp, partialTicks);
	}

	/** 相机在 {@link #screenUp} 之上附加的、绕视线的翻滚角，单位为弧度。 */
	public static float glideRoll(float partialTicks) {
		return Mth.lerp(partialTicks, glideRollO, glideRoll);
	}

	/** Steadfast 结束前视角晃动的刻数，以及晃动的最大翻滚角（单位为度）。 */
	private static final float WOBBLE_TICKS = 100.0F;
	private static final float WOBBLE_DEGREES = 5.0F;

	/**
	 * 视角的翻滚角（单位为弧度），用于警示 Steadfast 即将耗尽：它在最后 5 秒内逐渐增大。穿着沉重靴子
	 * 带来的效果是环境效果，每次持续 1 秒，不会晃动。
	 */
	public static float steadfastWobble(LocalPlayer player, float partialTicks) {
		MobEffectInstance effect = player.getEffect(GravityLock.STEADFAST);
		if (effect == null || effect.isAmbient() || effect.isInfiniteDuration()) {
			return 0.0F;
		}
		float left = effect.getDuration() - partialTicks;
		if (left >= WOBBLE_TICKS) {
			return 0.0F;
		}
		float strength = 1.0F - Math.max(left, 0.0F) / WOBBLE_TICKS;
		return strength * WOBBLE_DEGREES * Mth.DEG_TO_RAD * Mth.sin((player.tickCount + partialTicks) * Mth.TWO_PI / 20.0F);
	}

	/** 供相机使用的、原版所显示的屏幕上方。 */
	public static Vector3f vanillaScreenUp(float yRot, float xRot) {
		return faceScreenUp(yRot, xRot);
	}

	private static java.io.PrintWriter lookLog;
	private static int lookTicksLeft;

	/** 当 {@link ClientConfig#traceLook} 开启时，向视线日志写入一行。 */
	public static void traceLine(String line) {
		if (!ClientConfig.traceLook || lookLog == null || lookTicksLeft <= 0) {
			return;
		}
		lookLog.println(line);
	}

	/** 在视角框架倾斜期间及其后 20 刻内，每刻写入一行：用于找出视线与按键不一致的地方。 */
	private static void traceLook(LocalPlayer player) {
		if (!ClientConfig.traceLook) {
			return;
		}
		Quaternionf view = viewFrame(player, 1.0F);
		if (!isIdentity(view) || BarrelRoll.rolling(player) || player.hasEffect(GravityLock.STEADFAST)) {
			lookTicksLeft = 20;
		} else if (lookTicksLeft > 0) {
			lookTicksLeft--;
		} else {
			// 日志在一段记录结束时才刷新：每行都刷新会在慢速磁盘上导致画面卡顿。
			if (lookLog != null) {
				lookLog.flush();
			}
			return;
		}
		try {
			if (lookLog == null) {
				java.nio.file.Path file = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("logs").resolve("cubism-look.log");
				lookLog = new java.io.PrintWriter(java.nio.file.Files.newBufferedWriter(file), false);
			}
			SeamLayout layout = SeamLayout.of(player.level());
			int face = layout == null ? -1 : SeamInteraction.regionFace(layout, player.getX(), player.getZ());
			float[] angles = anglesIn(view, player.getYRot(), player.getXRot());
			Vec3 delta = player.getDeltaMovement();
			lookLog.println(String.format(Locale.ROOT, "t=%d face=%d pos=%.2f %.2f %.2f yaw=%.1f pitch=%.1f roll=%.1f airYaw=%.1f airPitch=%.1f moveYaw=%.1f tilt=%.1f vel=%.3f %.3f %.3f move=%s ground=%b viewY=%.2f lag=%.2f %.2f %.2f groundY=%.2f lock=%s fly=%b glide=%b sneak=%b",
				player.tickCount, face, player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot(), BarrelRoll.roll(player), angles[0], angles[1], moveYaw(player),
				Math.toDegrees(view.angle()), delta.x, delta.y, delta.z, player.input.getMoveVector(), player.onGround(), player.getY() + viewOffset.y, viewOffset.x, viewOffset.y, viewOffset.z, groundY,
				player.hasEffect(GravityLock.STEADFAST) ? player.getEffect(GravityLock.STEADFAST).getAmplifier() : "none",
				player.getAbilities().flying, player.isFallFlying(), player.isShiftKeyDown()));
		} catch (java.io.IOException e) {
			lookLog = null;
		}
	}

	/** 在每次跨越前 10 刻和后 30 刻记录玩家的位置、速度和视角。 */
	private static void traceTick(LocalPlayer player) {
		if (!LoadTrace.active()) {
			return;
		}
		Quaternionf view = viewFrame(player, 1.0F);
		Vec3 delta = player.getDeltaMovement();
		String line = String.format(Locale.ROOT, "  tick pos=%.3f %.3f %.3f vel=%.3f %.3f %.3f yaw=%.1f pitch=%.1f ground=%b tilt=%.1f",
			player.getX(), player.getY(), player.getZ(), delta.x, delta.y, delta.z, player.getYRot(), player.getXRot(),
			player.onGround(), Math.toDegrees(view.angle()));
		// 服务端会让玩家未操控的载具跨越，因此没有客户端跨越来启动逐刻记录。
		Entity vehicle = player.getVehicle();
		if (vehicle != null) {
			LoadTrace.event(line + String.format(Locale.ROOT, " vehicle=%d %.3f %.3f %.3f rot=%.1f %.1f interpolating=%b",
				vehicle.getId(), vehicle.getX(), vehicle.getY(), vehicle.getZ(), vehicle.getYRot(), vehicle.getXRot(), vehicle.isInterpolating()));
			return;
		}
		if (traceTicksLeft > 0) {
			traceTicksLeft--;
			LoadTrace.event(line);
			return;
		}
		RECENT_TICKS.addLast(line);
		if (RECENT_TICKS.size() > 10) {
			RECENT_TICKS.removeFirst();
		}
	}

	/** 从空中框架到实体所在区域的面框架的旋转。对其他实体为单位旋转。 */
	public static Quaternionf frame(Entity entity, float partialTicks) {
		SeamLayout layout = SeamLayout.of(entity.level());
		float t = Mth.lerp(partialTicks, weightO, weight);
		if (layout == null || !(entity instanceof LocalPlayer) || t <= 0.0F) {
			return new Quaternionf();
		}
		Vec3 center = entity.getPosition(partialTicks).add(0.0, entity.getBbHeight() / 2.0, 0.0);
		return withLock(layout, entity, partialTicks, () -> frameAt(layout, center, t, radiusAt(layout, center, layout.gravity.turnRadius(), partialTicks), true, free));
	}

	/**
	 * 身体中心处的转动半径：即给定的半径；对于创造和旁观飞行，则是随离地高度增长的半径
	 * （参见 {@code CubeGravity.flightRadius}），并随飞行平滑过渡。
	 */
	private static double radiusAt(SeamLayout layout, Vec3 center, double base, float partialTicks) {
		float wide = Mth.lerp(partialTicks, wideWeightO, wideWeight);
		return wide <= 0.0F ? base : Mth.lerp(wide, base, flightRadiusAt(layout, center, base));
	}

	private static double flightRadiusAt(SeamLayout layout, Vec3 center, double base) {
		int region = SeamInteraction.regionFace(layout, center.x, center.z);
		if (region < 0) {
			return base;
		}
		Vec3 c = layout.cubeOffset(region, center.x, center.y, center.z);
		double level = Math.max(Math.abs(c.x), Math.max(Math.abs(c.y), Math.abs(c.z)));
		return layout.gravity.flightRadius(level);
	}

	/**
	 * 本地玩家的锁定框架，随锁定平滑过渡：在空中开始或结束的锁定，会在一刻内把视角从其所在面的框架
	 * 转到引力框架。其他实体则立即获得锁定框架。
	 */
	private static Quaternionf withLock(SeamLayout layout, Entity entity, float partialTicks, java.util.function.Supplier<Quaternionf> free) {
		boolean locked = GravityLock.locked(entity);
		float t = entity instanceof LocalPlayer ? Mth.lerp(partialTicks, lockWeightO, lockWeight) : locked ? 1.0F : 0.0F;
		if (t <= 0.0F || !locked && !hasLastLocked) {
			return free.get();
		}
		Quaternionf held = locked ? lockedFrame(layout, entity) : new Quaternionf(lastLocked);
		return t >= 1.0F ? held : free.get().slerp(held, t * t * (3.0F - 2.0F * t));
	}

	/** 对于越过棱的给定转动半径，身体中心处的空中框架，按权重平滑过渡。 */
	private static Quaternionf frameAt(SeamLayout layout, Vec3 center, float t, double radius, boolean local, boolean useFree) {
		if (t <= 0.0F) {
			return new Quaternionf();
		}
		Vec3 gravity = layout.gravity.pullAt(center.x, center.y, center.z, radius);
		Quaternionf full = new Quaternionf();
		if (gravity != null) {
			Vector3f up = new Vector3f((float) -gravity.x, (float) -gravity.y, (float) -gravity.z);
			full = local && hasSpaceFrame && SeamInteraction.regionFace(layout, center.x, center.z) == SeamLayout.SPACE
				? new Quaternionf().rotationTo(spaceFrame.transform(new Vector3f(0.0F, 1.0F, 0.0F)), up).mul(spaceFrame)
				: new Quaternionf().rotationTo(new Vector3f(0.0F, 1.0F, 0.0F), up);
		}
		if (useFree) {
			full.set(freeFrame);
		}
		return new Quaternionf().slerp(full, t * t * (3.0F - 2.0F * t));
	}

	/**
	 * 把 {@link #spaceFrame} 延续到玩家处的上方。它起初在存储框架中竖直，或者当上方在那里朝下时转过半圈，
	 * 因此第一次转动永远不会超过四分之一圈。
	 */
	private static void tickSpaceFrame(LocalPlayer player) {
		SeamLayout layout = SeamLayout.of(player.level());
		Vec3 center = player.position().add(0.0, player.getBbHeight() / 2.0, 0.0);
		Vec3 gravity = layout == null || SeamInteraction.regionFace(layout, center.x, center.z) != SeamLayout.SPACE ? null
			: layout.gravity.pullAt(center.x, center.y, center.z, layout.gravity.turnRadius());
		if (gravity == null || gravity.lengthSqr() < 1.0E-12) {
			hasSpaceFrame = false;
			return;
		}
		Vector3f up = new Vector3f((float) -gravity.x, (float) -gravity.y, (float) -gravity.z).normalize();
		if (!hasSpaceFrame) {
			spaceFrame.identity();
			if (up.y < 0.0F) {
				spaceFrame.rotationX((float) Math.PI);
			}
			hasSpaceFrame = true;
		}
		spaceFrame.premul(new Quaternionf().rotationTo(spaceFrame.transform(new Vector3f(0.0F, 1.0F, 0.0F)), up)).normalize();
	}

	/**
	 * 开始、保持或结束 {@link #freeFrame}。它在太空区域中的创造或旁观飞行中生效，对外逸层之外的所有玩家
	 * 也生效，那里的引力逐渐消失。它从上一刻的视角框架开始，使屏幕保持原样：在引力范围之外，这一刻的视角
	 * 框架就是存储框架。它结束时，引力的视角框架立即生效，相机平滑过渡过去，就像跨越时一样（参见 {@link #freeEnded}）。
	 */
	private static void tickFreeFrame(LocalPlayer player, boolean flying, boolean held) {
		SeamLayout layout = SeamLayout.of(player.level());
		int region = layout == null || !layout.hasSpace() ? -1 : SeamInteraction.regionFace(layout, player.getX(), player.getZ());
		if (freeRegion >= 0 && region >= 0 && region != freeRegion) {
			Quaternionf motion = SeamRenderer.motionRotation(layout.motion(freeRegion, region));
			freeFrame.premul(motion);
			lastView.premul(motion);
		}
		freeRegion = region;
		boolean holds = false;
		if (region >= 0 && !held && !player.isFallFlying() && !player.isPassenger() && !BarrelRoll.rolling(player)) {
			Vec3 p = layout.cubeOffset(region, player.getX(), player.getY(), player.getZ());
			// 返回途中的间隔可防止框架在外逸层处每刻开始又结束。太空
			// 区域在离开和返回的界限之间有自己的间隔。
			double gap = free ? FREE_RETURN_GAP : 0.0;
			holds = region == SeamLayout.SPACE && (flying || p.length() > layout.gravity.exosphereRadius() - gap);
		}
		if (!holds) {
			if (free) {
				free = false;
				freeEnded = true;
			}
			lastView.set(viewFrame(player, 1.0F));
			return;
		}
		if (!free) {
			freeFrame.set(lastView);
			free = true;
		}
	}

	/** 自由框架结束后为 true 一次，供相机从它显示过的视角平滑过渡。 */
	public static boolean takeFreeEnded() {
		boolean ended = freeEnded;
		freeEnded = false;
		return ended;
	}

	public static boolean isIdentity(Quaternionf q) {
		return Math.abs(q.x) < 1.0E-6F && Math.abs(q.y) < 1.0E-6F && Math.abs(q.z) < 1.0E-6F;
	}

	/** 给定偏航角和俯仰角（单位为度）的视线，表示为单位方向。 */
	public static Vector3f look(float yRot, float xRot) {
		Vec3 look = Vec3.directionFromRotation(xRot, yRot);
		return new Vector3f((float) look.x, (float) look.y, (float) look.z);
	}

	/**
	 * 单位方向的偏航角（单位为度），取与所延续的偏航角相近的值。竖直向下或向上的视线保持所延续的偏航角：
	 * 原版把俯仰角限制在恰好 90 度，此时某个偏航角的视线有约 1E-4 的水平分量，可能指向后方，
	 * 由它读出的偏航角会让屏幕转过半圈。
	 */
	private static float yaw(Vector3f look, float near) {
		if (look.x * look.x + look.z * look.z < 1.0E-6F) {
			return near;
		}
		return near + Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-look.x, look.z)) - near);
	}

	private static float pitch(Vector3f look) {
		return (float) Math.toDegrees(Math.asin(Mth.clamp(-look.y, -1.0F, 1.0F)));
	}

	/**
	 * 活体坐骑会像地面上的玩家一样，绕自身脚部转入其乘客的视角框架，鞍也随之移动。原版在竖直坐骑的鞍处
	 * 绘制乘客。没有转动时为 null。
	 */
	public static @Nullable Vec3 seatShift(LocalPlayer player, float partialTicks) {
		if (!(player.getVehicle() instanceof LivingEntity mount)) {
			return null;
		}
		Quaternionf frame = viewFrame(player, partialTicks);
		if (isIdentity(frame)) {
			return null;
		}
		Vec3 seat = player.getPosition(partialTicks).subtract(mount.getPosition(partialTicks));
		Vector3f turned = frame.transform(new Vector3f((float) seat.x, (float) seat.y, (float) seat.z));
		return new Vec3(turned.x - seat.x, turned.y - seat.y, turned.z - seat.z);
	}

	/** 对于面框架中给定偏航角和俯仰角的视线，在某个框架中的偏航角和俯仰角。 */
	public static float[] anglesIn(Quaternionf frame, float yRot, float xRot) {
		Vector3f local = new Quaternionf(frame).conjugate().transform(look(yRot, xRot));
		return new float[] {yaw(local, yRot), pitch(local)};
	}

	/**
	 * 视角框架：实体处的空中框架，取完全权重，在地面上也是如此。在圆角棱上，地面是面框架中的斜坡，在接缝上
	 * 最高可达 45 度，而这个框架让视角随表面转动，使地面看起来是水平的。在面的平坦部分上方它是单位变换。
	 * 与 {@link #frame} 不同，它不随飞行平滑过渡。眼睛沿其上方站立，在地面上也是如此：原版的眼睛沿面的上方
	 * 站立，在跨越时会摆动约 1 格，转到下一个面的上方。
	 */
	public static Quaternionf viewFrame(Entity entity, float partialTicks) {
		SeamLayout layout = SeamLayout.of(entity.level());
		// 在 Steadfast 下，引力在面框架中保持竖直向下，因此视角也是如此。
		if (layout == null || entity instanceof LocalPlayer && BarrelRoll.rolling(entity)) {
			return new Quaternionf();
		}
		return withLock(layout, entity, partialTicks, () -> freeViewFrame(layout, entity, partialTicks));
	}

	private static Quaternionf freeViewFrame(SeamLayout layout, Entity entity, float partialTicks) {
		Vec3 center = entity.getPosition(partialTicks).add(0.0, entity.getBbHeight() / 2.0, 0.0);
		double base = layout.gravity.turnRadius();
		if (!(entity instanceof LocalPlayer)) {
			return frameAt(layout, center, 1.0F, base, false, false);
		}
		// 关闭倾斜时，地面上的视角只在对角线前的最后几格内转动，因此不会
		// 在跨越时突变。
		boolean tilt = ClientConfig.edgeCameraTilt();
		Quaternionf ground = frameAt(layout, center.add(viewOffsetO.lerp(viewOffset, partialTicks)), 1.0F, tilt ? base : TILT_OFF_RADIUS, true, free);
		float wide = Mth.lerp(partialTicks, wideWeightO, wideWeight);
		float blend = tilt ? wide : flightWeight(partialTicks);
		if (blend <= 0.0F) {
			return ground;
		}
		// 混合的是框架，而不是半径和点：这两者会让倾斜以不同速率变化，即使起飞时
		// 倾斜的开始和结束相同，中间仍会摆动。
		Quaternionf air = frameAt(layout, center, 1.0F, wide > 0.0F ? flightRadiusAt(layout, center, base) : base, true, free);
		return ground.slerp(air, blend * blend * (3.0F - 2.0F * blend));
	}

	/**
	 * Steadfast 锁定的框架：面框架，在面上即为存储框架。在太空中（其存储位于 UP 面的框架中），
	 * 它是锁定所在面的框架。
	 */
	private static Quaternionf lockedFrame(SeamLayout layout, Entity entity) {
		if (SeamInteraction.regionFace(layout, entity.getX(), entity.getZ()) != SeamLayout.SPACE) {
			return new Quaternionf();
		}
		Vec3 down = layout.faceDown(GravityLock.lockFace(layout, entity));
		return new Quaternionf().rotationTo(0.0F, 1.0F, 0.0F, (float) -down.x, (float) -down.y, (float) -down.z);
	}

	/** 身体处于飞行中的程度，从地面上的 0 到飞行中的 1。 */
	public static float flightWeight(float partialTicks) {
		return Mth.lerp(partialTicks, weightO, weight);
	}

	/**
	 * 按鼠标移动让视线绕相机所处框架的上方转动：飞行时为空中框架，靠近棱时为视角框架。原版绕面的上方转动，
	 * 而相机在那里并不显示该上方，因此向右移动会让视角横向转动，在俯仰角为 90 时则毫无作用。当相机处于面框架
	 * 中、可由原版转动视线时返回 false。
	 */
	public static boolean turn(LocalPlayer player, double xo, double yo) {
		Quaternionf frame = viewFrame(player, 1.0F);
		// 在外逸层之外，框架可能是存储框架，而原版会在那里限制俯仰角。
		if (isIdentity(frame) && !free) {
			return false;
		}
		// 鼠标处理器每帧都会转动玩家，即使转动量为零。视线经框架转换再转回时，
		// 每次都会产生舍入误差，累积起来就是缓慢的漂移。
		if (xo == 0.0 && yo == 0.0) {
			return true;
		}
		float yawChange = (float) xo * 0.15F;
		float pitchChange = (float) yo * 0.15F;
		syncScreenUp(player, frame);
		Vector3f look = look(player.getYRot(), player.getXRot());
		Vector3f up = frame.transform(new Vector3f(0.0F, 1.0F, 0.0F));
		// 由视线和屏幕上方得出的俯仰角，在视线越过正下方处会超过 90。
		float pitch = (float) Math.toDegrees(Math.atan2(-look.dot(up), screenUp.dot(up)));
		float change = Mth.clamp(pitch + pitchChange, -MAX_PITCH, MAX_PITCH) - pitch;
		// 在外逸层之外，超过界限的俯仰角会让框架随视线绕屏幕右方翻转。
		float over = free ? pitch + pitchChange - Mth.clamp(pitch + pitchChange, -MAX_PITCH, MAX_PITCH) : 0.0F;
		change += over;
		// 先绕屏幕右方向下，再绕框架上方向右。两者都保持屏幕竖直。
		// 上一视线也以同样方式转动，因为原版会把变化同时加到两者上。
		Vector3f right = new Vector3f(screenUp).cross(look).normalize();
		Quaternionf turn = new Quaternionf().rotationAxis(-yawChange * Mth.DEG_TO_RAD, up)
			.mul(new Quaternionf().rotationAxis(change * Mth.DEG_TO_RAD, right));
		Vector3f turned = turn.transform(new Vector3f(look));
		Vector3f oldLook = turn.transform(look(player.yRotO, player.xRotO));
		turn.transform(screenUp);
		turn.transform(screenUpO);
		if (over != 0.0F) {
			freeFrame.premul(new Quaternionf().rotationAxis(over * Mth.DEG_TO_RAD, right));
		}
		float newYRot = yaw(turned, player.getYRot());
		float newXRot = pitch(turned);
		// 手按屏幕所显示的转动摇摆，与原版一致，而不是按接近正下方时偏航角更大的转动。
		swayHand(player, newYRot - player.getYRot() - yawChange, newXRot - player.getXRot() - change);
		player.setYRot(newYRot);
		player.setXRot(newXRot);
		player.yRotO = yaw(oldLook, newYRot);
		player.xRotO = pitch(oldLook);
		syncedLook.set(look(player.getYRot(), player.getXRot()));
		return true;
	}

	/**
	 * 移动按键行走所沿的偏航角：屏幕的前方，在视角框架中取水平。靠近棱时视角框架会让相机倾斜，因此屏幕上
	 * 显示向下 45 度的视线，在面中可能是竖直向下。那里面的偏航角会因鼠标的微小移动而大幅转动，并在越过竖直
	 * 方向时翻转，W 会朝屏幕所看方向之外的地方行走。
	 */
	public static float moveYaw(LocalPlayer player) {
		Quaternionf frame = viewFrame(player, 1.0F);
		if (inFrame || isIdentity(frame)) {
			return player.getYRot();
		}
		syncScreenUp(player, frame);
		return yaw(heading(look(player.getYRot(), player.getXRot()), frame), player.getYRot());
	}

	/**
	 * 在太空区域中漂浮的玩家用于移动按键的视角框架，在其他地方为 null。太空以 UP 面的框架存储，因此原版会在
	 * 该框架中水平移动玩家，而在立方体的其他侧，视角显示的这种移动是倾斜或倒置的。飞行本就在空中框架中移动。
	 */
	public static @Nullable Quaternionf spaceMoveFrame(LocalPlayer player) {
		SeamLayout layout = SeamLayout.of(player.level());
		if (inFrame || layout == null || SeamInteraction.regionFace(layout, player.getX(), player.getZ()) != SeamLayout.SPACE) {
			return null;
		}
		Quaternionf frame = viewFrame(player, 1.0F);
		return isIdentity(frame) ? null : frame;
	}

	/** 屏幕朝向在视角框架中的偏航角，供 {@link #spaceMoveFrame} 使用。 */
	public static float yawInFrame(LocalPlayer player, Quaternionf frame) {
		syncScreenUp(player, frame);
		Vector3f heading = new Quaternionf(frame).conjugate().transform(heading(look(player.getYRot(), player.getXRot()), frame));
		return yaw(heading, player.getYRot());
	}

	/** 某个框架中的向量，转换到面框架中。 */
	public static Vec3 fromFrame(Quaternionf frame, Vec3 v) {
		return turn(frame, v);
	}

	/**
	 * 在空中框架中启动原版飞行物理：速度和视线转入该框架。当玩家未在飞行或框架就是面框架时返回 false，
	 * 且不做任何改变。着地后相机会平滑回到面框架，但行走会立即在面框架中进行。
	 */
	public static boolean enterFrame(LocalPlayer player) {
		Quaternionf frame = frame(player, 1.0F);
		if (!SeamCrossing.flies(player) || isIdentity(frame)) {
			return false;
		}
		physicsFrame.set(frame);
		worldYRot = player.getYRot();
		worldXRot = player.getXRot();
		syncScreenUp(player, viewFrame(player, 1.0F));
		// 偏航角来自屏幕的朝向，即使视线接近框架的正下方，屏幕仍有朝向。
		Quaternionf toAir = new Quaternionf(frame).conjugate();
		Vector3f look = look(worldYRot, worldXRot);
		Vector3f heading = toAir.transform(heading(look, frame));
		player.setDeltaMovement(turn(toAir, player.getDeltaMovement()));
		player.setYRot(yaw(heading, worldYRot));
		player.setXRot(pitch(toAir.transform(look)));
		inFrame = true;
		return true;
	}

	/** 结束空中框架中的飞行物理：速度转换回来，视线恢复为之前的视线。 */
	public static void leaveFrame(LocalPlayer player) {
		inFrame = false;
		player.setDeltaMovement(turn(physicsFrame, player.getDeltaMovement()));
		player.setYRot(worldYRot);
		player.setXRot(worldXRot);
	}

	public static boolean inFrame() {
		return inFrame;
	}

	/**
	 * 在空中框架内部运行原版的一次移动（它在面框架中与方块碰撞）：为此把移动和速度转入面框架，
	 * 之后再转换回来。
	 */
	public static void moveInFaceFrame(LocalPlayer player, Vec3 delta, Consumer<Vec3> move) {
		float yRot = player.getYRot();
		float xRot = player.getXRot();
		leaveFrame(player);
		try {
			move.accept(turn(physicsFrame, delta));
		} finally {
			player.setDeltaMovement(turn(new Quaternionf(physicsFrame).conjugate(), player.getDeltaMovement()));
			player.setYRot(yRot);
			player.setXRot(xRot);
			inFrame = true;
		}
	}

	/** 沿面的上方的速度变化，转换到空中框架的上方。 */
	public static Vec3 upInFrame(LocalPlayer player, Vec3 change) {
		return turn(frame(player, 1.0F), change);
	}

	/**
	 * 相机所显示的眼睛：眼睛绕身体中心沿空中框架的上方站立。原版的眼睛沿面的上方站立。
	 */
	public static Vec3 eyePosition(Entity entity, float partialTicks, Vec3 vanillaEye) {
		Quaternionf frame = viewFrame(entity, partialTicks);
		if (isIdentity(frame)) {
			return vanillaEye;
		}
		float halfHeight = entity.getBbHeight() / 2.0F;
		Vector3f eye = frame.transform(new Vector3f(0.0F, entity.getEyeHeight() - halfHeight, 0.0F));
		return SeamCrossing.clearEye(entity, vanillaEye, entity.getPosition(partialTicks).add(eye.x, halfHeight + eye.y, eye.z));
	}

	/** 面框架中的方向，转换到空中框架中。 */
	public static Vec3 inAirFrame(LocalPlayer player, Vec3 v) {
		return turn(frame(player, 1.0F).conjugate(), v);
	}

	private static Vec3 turn(Quaternionf q, Vec3 v) {
		Vector3f turned = q.transform(new Vector3f((float) v.x, (float) v.y, (float) v.z));
		return new Vec3(turned.x, turned.y, turned.z);
	}

	/**
	 * 当玩家飞过或走过对角线时，把它移入下一个面的区域，方式与服务端移动其他实体相同。服务端会以新区域中的
	 * 第一次移动跟进，因此行走的玩家无需等待一刻让服务端来移动它。上一刻也随之移动，因此两刻之间的画面
	 * 保持在原位。
	 */
	private static void cross(LocalPlayer player, boolean flies) {
		SeamLayout layout = SeamLayout.of(player.level());
		if (layout == null) {
			return;
		}
		// 被骑乘的载具会把玩家带过去，就像玩家单独跨越一样。
		Entity body = player.isPassenger() ? player.getRootVehicle() : player;
		Vec3 center = body.getBoundingBox().getCenter();
		int region = SeamInteraction.regionFace(layout, center.x, center.z);
		int forced = GravityLock.forcedFace(player);
		int toFace = layout.spaceHandoff(region, center.x, center.y, center.z, GravityLock.lockFace(layout, player), 0.0);
		if (toFace < 0) {
			if (region == SeamLayout.SPACE) {
				return;
			}
			toFace = forced >= 0 ? (forced == region ? -1 : forced)
				: GravityLock.locked(player) ? -1 : layout.crossingFace(center.x, center.y, center.z, SeamCrossing.MARGIN);
			if (toFace < 0) {
				return;
			}
			toFace = layout.crossingTarget(region, toFace, center.x, center.y, center.z);
		}
		// 行走者按服务端的规则跨越：越过对角线足够远，或在新框架中脚下有地面。
		if (forced < 0 && !flies && toFace != SeamLayout.SPACE && region != SeamLayout.SPACE
			&& layout.crossingFace(center.x, center.y, center.z, SeamCrossing.FORCED_MARGIN) < 0
			&& !SeamCrossing.landsOn(player.level(), body, SeamCrossing.turned(layout, body, toFace).position())) {
			return;
		}
		if (toFace == SeamLayout.SPACE) {
			((GravityEntityAccess) player).cubism$setSpaceFace(region);
			((GravityEntityAccess) body).cubism$setSpaceFace(region);
		}
		int[] m = layout.motion(region, toFace);
		SeamCrossing.Turned turned = SeamCrossing.turned(layout, player, toFace);
		if (body != player) {
			float yawChange = turnBody(body, m, SeamCrossing.turned(layout, body, toFace));
			if (body instanceof LivingEntity living) {
				living.yBodyRot += yawChange;
				living.yBodyRotO += yawChange;
				living.yHeadRot += yawChange;
				living.yHeadRotO += yawChange;
			}
		}
		turnPlayer(player, m, turned);
	}

	/**
	 * 当服务端移动了玩家所骑乘但未在那里操控的载具时，把玩家转入下一个面的区域。随后载具会在此之后
	 * 将其作为乘客放置。
	 */
	public static void carriedAcross(LocalPlayer player, int from, int to, double vehiclePivotY) {
		SeamLayout layout = SeamLayout.of(player.level());
		if (layout != null) {
			int[] m = layout.motion(from, to);
			SeamCrossing.Turned turned = SeamCrossing.turned(layout, player, to);
			// 乘客像载具一样绕载具的枢轴保持竖直（ClientPacketListenerMixin）。
			// 若绕自身中心，它会偏离座位零点几格，相机也会扫过那里。
			Vec3 pivot = new Vec3(0.0, vehiclePivotY - player.getY(), 0.0);
			turned = new SeamCrossing.Turned(SeamInteraction.move(m, player.position().add(pivot)).subtract(pivot), turned.velocity(), turned.yRot(), turned.xRot());
			turnPlayer(player, m, turned);
		}
	}

	private static void turnPlayer(LocalPlayer player, int[] m, SeamCrossing.Turned turned) {
		Vector3f oldLook = turnLook(m, look(player.yRotO, player.xRotO));
		turnBody(player, m, turned);
		// 区块缓存按这个中心把区块分到原版存储和接缝存储中。服务端只在跟进跨越时
		// 才移动它，在此之前新区域的区块会被当作接缝区块。
		((ClientLevel) player.level()).getChunkSource().updateViewCenter(SectionPos.blockToSectionCoord(player.getX()), SectionPos.blockToSectionCoord(player.getZ()));
		// 手的摇摆落后于视线。它对转动后的视线保持同样的滞后，否则会在跨越时摆动。
		float yRot = player.getYRot();
		float xRot = player.getXRot();
		player.yBob = turned.yRot() - Mth.wrapDegrees(yRot - player.yBob);
		player.yBobO = turned.yRot() - Mth.wrapDegrees(yRot - player.yBobO);
		player.xBob = turned.xRot() - (xRot - player.xBob);
		player.xBobO = turned.xRot() - (xRot - player.xBobO);
		// 身体和头部保持相对视线的偏航角，否则模型会旋转以追上视线。
		float yawChange = turned.yRot() - yRot;
		player.yBodyRot += yawChange;
		player.yBodyRotO += yawChange;
		player.yHeadRot += yawChange;
		player.yHeadRotO += yawChange;
		player.setYRot(turned.yRot());
		player.setXRot(turned.xRot());
		player.yRotO = yaw(oldLook, turned.yRot());
		player.xRotO = pitch(oldLook);
		screenUp.set(turnLook(m, screenUp));
		// 乘客在其载具的数据包到达时跨越，位于两刻之间，直到下一刻的画面
		// 都从上一个屏幕上方混合而来。若不转动，视角会翻滚约 30 度，而接缝修正会保持该
		// 翻滚以及随之转动的实体光照和手持物品，然后再逐渐消除。
		screenUpO.set(turnLook(m, screenUpO));
		syncedLook.set(look(player.getYRot(), player.getXRot()));
		((TurnableAvatarState) player.avatarState()).cubism$turn(m, player.getBbHeight() / 2.0);
		if (LoadTrace.active()) {
			RECENT_TICKS.forEach(LoadTrace::event);
			RECENT_TICKS.clear();
			traceTicksLeft = 30;
		}
	}

	/** 对于面框架中的视线，原版加上 Do a Barrel Roll 模组的翻滚后所显示的相机旋转。 */
	public static Quaternionf rolledView(float yRot, float xRot, float roll) {
		return new Quaternionf().rotationYXZ((float) Math.PI - yRot * Mth.DEG_TO_RAD, -xRot * Mth.DEG_TO_RAD, -roll * Mth.DEG_TO_RAD);
	}

	/** 天空和光照读取本地时间的位置：身体中心，跨越会精确地将其带过去。 */
	public static Vec3 timeFocus(Entity body, float partialTicks) {
		return body.getPosition(partialTicks).add(0.0, body.getBbHeight() / 2.0, 0.0);
	}

	/**
	 * 把身体连同其速度和偏航角放到跨越转动后的位置。上一位置也随之转动，因此两刻之间的画面保持在原位。
	 * 跨越可能把身体移出某个方块（参见 SeamCrossing.turned）；上一位置也随之移动，否则相机会在第一刻中
	 * 途经并穿过该方块。返回玩家以外的身体的偏航角转动了多少度。
	 */
	private static float turnBody(Entity body, int[] m, SeamCrossing.Turned turned) {
		double halfHeight = body.getBbHeight() / 2.0;
		Vec3 old = SeamInteraction.move(m, new Vec3(body.xo, body.yo + halfHeight, body.zo));
		Vec3 walked = SeamInteraction.move(m, new Vec3(body.xOld, body.yOld + halfHeight, body.zOld));
		Vec3 here = SeamInteraction.move(m, new Vec3(body.getX(), body.getY() + halfHeight, body.getZ()));
		body.setPos(turned.position());
		body.setDeltaMovement(turned.velocity());
		Vec3 nudge = turned.position().subtract(here.subtract(0.0, halfHeight, 0.0));
		body.xo = old.x + nudge.x;
		body.yo = old.y - halfHeight + nudge.y;
		body.zo = old.z + nudge.z;
		body.xOld = walked.x + nudge.x;
		body.yOld = walked.y - halfHeight + nudge.y;
		body.zOld = walked.z + nudge.z;
		if (body instanceof LocalPlayer) {
			return 0.0F;
		}
		float yawChange = Mth.wrapDegrees(turned.yRot() - body.getYRot());
		body.setYRot(turned.yRot());
		body.yRotO += yawChange;
		return yawChange;
	}

	private static Vector3f turnLook(int[] m, Vector3f v) {
		Vec3 turned = SeamInteraction.rotate(m, new Vec3(v.x, v.y, v.z));
		return new Vector3f((float) turned.x, (float) turned.y, (float) turned.z);
	}
}
