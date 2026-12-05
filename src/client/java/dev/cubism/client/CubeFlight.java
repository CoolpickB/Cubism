package dev.cubism.client;

import dev.cubism.client.compat.BarrelRoll;
import dev.cubism.client.render.SeamRenderer;
import dev.cubism.cube.SeamLayout;
import dev.cubism.cube.CubeSurface;
import dev.cubism.debug.LoadTrace;
import dev.cubism.gravity.GravityEntityAccess;
import dev.cubism.gravity.GravityLock;
import dev.cubism.gravity.GravityMotion;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Flight, avatar and gaze references for the local player. Elytra and eye placement follow a retained gravity
 * reference. Powered flight and the upright avatar share a camera-independent reference softening changes of face.
 *
 * <p>Stabilized gaze has a separate, damped reference in cube-world coordinates:
 * rapid changes of body orientation do not wrench the view around. Mouse look acts on that reference without
 * filtering. Classic face transitions instead follow the rounded surface's full tilt.
 * All state here is used on the client thread only.
 */
public final class CubeFlight {
	private static final float EASE_TICKS = 8.0F;
	/** The radius of the view turn over an edge with the Edge Camera Tilt option off. */
	private static final double TILT_OFF_RADIUS = 2.0;
	/** The pitch in the air frame stays this far from straight up or down, where it gives no yaw. */
	private static final float MAX_PITCH = 89.9F;
	private static final GravityView gaze = new GravityView();
	/** Level the screen with its supporting face. A slower response softens oblique, ninety-degree handoffs. */
	private static final GravityView surface = new GravityView(0.18);
	/** Powered controls settle independently of the slower screen-leveling reference. */
	private static final GravityView controls = new GravityView(0.35);
	/** Eyes and gliding use their own retained up, independently of free gaze and the screen's roll limiter. */
	private static final GravityView eyes = new GravityView(0.35);
	private static boolean hasEyes;
	private static int eyeFace = -1;
	private static Vec3 eyePosition = Vec3.ZERO;
	private static boolean hasControls;
	private static int controlFace = -1;
	private static Vec3 controlPosition = Vec3.ZERO;
	private static LocalPlayer viewPlayer;
	private static SeamLayout viewLayout;
	private static boolean hasGaze;

	private static float weight;
	private static float weightO;
	/** Creative flight's blend, used by the reduced-tilt option to release its ground-height smoothing. */
	private static float wideWeight;
	private static float wideWeightO;
	/** How far a Steadfast lock holds the frame, and the last frame it held, so the frame eases when the lock begins or ends. */
	private static float lockWeight;
	private static float lockWeightO;
	private static final Quaternionf lastLocked = new Quaternionf();
	private static boolean hasLastLocked;
	/** True while vanilla moves the player in the air frame, where velocity and look are in that frame. */
	private static boolean inFrame;
	private static final Quaternionf physicsFrame = new Quaternionf();
	private static float worldYRot;
	private static float worldXRot;
	/**
	 * The view frame of the local player in the space region, carried from tick to tick by the shortest turn of its up.
	 * Space is stored in the frame of the UP face, and a frame made from that up alone spun about its up directly
	 * under the DOWN face, where the turn to the up is half a turn about no clear axis.
	 */
	private static final Quaternionf spaceFrame = new Quaternionf();
	private static boolean hasSpaceFrame;
	/**
	 * The view frame of flight in the space region and of space past the exosphere. It does not follow the pull:
	 * the look turns about its up, as on the ground, and a look past straight up or down turns the frame over with it,
	 * so the view can loop with no roll.
	 */
	private static final Quaternionf freeFrame = new Quaternionf();
	/** Whether the view is independent of gravity. Physics continues in its separate ground-relative frame. */
	private static boolean free;
	private static int freeRegion = -1;
	private static final Quaternionf lastView = new Quaternionf();
	private static final double FREE_RETURN_GAP = 8.0;
	/** Hold the chosen look through free-flight leveling and a short settling tail. */
	private static int freeReturnTicks;
	private static final int FREE_RETURN_TICKS = 20;
	/** The last ticks before a crossing and the ticks after it, for the load trace. */
	private static final ArrayDeque<String> RECENT_TICKS = new ArrayDeque<>();
	private static int traceTicksLeft;

	private CubeFlight() {}

	/** Release the old player and level on disconnect; the next tick initializes a fresh view. */
	public static void reset() {
		viewPlayer = null;
		viewLayout = null;
		hasGaze = false;
		hasControls = false;
		hasEyes = false;
		free = false;
		freeRegion = -1;
		freeReturnTicks = 0;
	}

	/** A settings change starts fresh gaze history without disturbing motion, body orientation or a free-space view. */
	public static void cameraModeChanged() {
		if (viewPlayer == null || viewLayout == null) {
			return;
		}
		int face = SeamInteraction.regionFace(viewLayout, viewPlayer.getX(), viewPlayer.getZ());
		if (face >= 0 && face != SeamLayout.SPACE) {
			hasGaze = false;
			lastUpFace = -1;
			screenUpState = ScreenUp.NONE;
			glideRoll = glideRollO = 0.0F;
		}
	}

	/**
	 * Where the view frame of the player is taken, as an offset from the player. The turn over an edge depends on the
	 * height, so a step of a stair or a slab tilted the view by a few degrees in one tick, and a jump bobbed it. On foot
	 * the point eases after the ground, and a jump does not raise it. In a vehicle it is at the player. A glide eases it
	 * to the player, and creative flight holds it until the view has blended into the flight frame (see freeViewFrame).
	 */
	private static Vec3 viewOffset = Vec3.ZERO;
	private static Vec3 viewOffsetO = Vec3.ZERO;
	private static double groundY;
	private static int viewFace = -1;
	private static final double VIEW_EASE = 0.35;
	/**
	 * The most the eased point trails the target. A fall then moves the view at the speed of the fall, a block behind,
	 * where a snap at a larger gap tilted the view by up to 20 degrees in one tick.
	 */
	private static final double VIEW_MAX_LAG = 1.0;

	private static void tickViewY(LocalPlayer player, boolean flies) {
		SeamLayout layout = SeamLayout.of(player.level());
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, player.getX(), player.getZ());
		double y = player.getY();
		viewOffsetO = viewOffset;
		if (face != viewFace && face >= 0 && viewFace >= 0) {
			// The up of the old face is sideways in the new one. Kept as a height in the new face, a lag of half a block
			// moved the view 4 to 7 degrees at the crossing.
			int[] m = layout.motion(viewFace, face);
			viewOffset = SeamInteraction.rotate(m, viewOffset);
			viewOffsetO = SeamInteraction.rotate(m, viewOffsetO);
			// A fall over the edge moves up in the frame of the new face. Held as a jump from the crossing, the view
			// fell a third of a block behind and the turn slowed to half for two ticks. Until the next landing there is
			// no ground to hold to.
			groundY = Double.POSITIVE_INFINITY;
			traceLine(String.format(Locale.ROOT, "  view: face %d -> %d ground=%b y=%.2f offset=%.2f %.2f %.2f", viewFace, face, player.onGround(), y, viewOffset.x, viewOffset.y, viewOffset.z));
		}
		if (player.onGround()) {
			groundY = y;
		}
		// Held at the ground of the take-off, a flight that ends high up would blend the view back in from a point far below.
		boolean flown = flies && wideWeightO >= 1.0F;
		if (player.isPassenger() || face < 0 || viewFace < 0 || flown) {
			viewOffset = Vec3.ZERO;
			viewOffsetO = Vec3.ZERO;
			groundY = y;
		} else if (player.isFallFlying()) {
			// A glide starts in the air, where the point was held at the ground. Set to the player at once, it moved up
			// to a block in one tick and the tilt jumped.
			viewOffset = viewOffset.scale(1.0 - VIEW_EASE);
			groundY = y;
		} else {
			Vec3 target = new Vec3(0.0, player.onGround() ? 0.0 : Math.min(0.0, groundY - y), 0.0);
			// The point stays at its height as the player moves up or down, then eases after the target. Eased as an
			// offset alone, it rose with the player: about 0.4 blocks in a jump, and a full step on stairs.
			Vec3 held = viewOffset.subtract(0.0, y - player.yo, 0.0);
			Vec3 lag = held.add(target.subtract(held).scale(VIEW_EASE)).subtract(target);
			viewOffset = target.add(lag.length() > VIEW_MAX_LAG ? lag.scale(VIEW_MAX_LAG / lag.length()) : lag);
		}
		viewFace = face;
	}

	/** Eases the frame in or out, then makes a crossing of a diagonal when the player flew past it. */
	public static void tick(LocalPlayer player) {
		SeamLayout tickLayout = SeamLayout.of(player.level());
		if (viewPlayer != player || viewLayout != tickLayout) {
			viewPlayer = player;
			viewLayout = tickLayout;
			hasGaze = false;
			hasControls = false;
			hasEyes = false;
			hasSpaceFrame = false;
			hasLastLocked = false;
			free = false;
			freeRegion = -1;
			freeReturnTicks = 0;
			lastView.identity();
			weight = wideWeight = lockWeight = 0.0F;
			lastUpFace = viewFace = -1;
			screenUpState = ScreenUp.NONE;
			glideRoll = glideRollO = 0.0F;
		}
		weightO = weight;
		wideWeightO = wideWeight;
		lockWeightO = lockWeight;
		boolean wide = tickLayout != null && player.getAbilities().flying && !player.isFallFlying() && !player.isPassenger();
		// The free view hides the reduced-tilt blend. Settle it there instead of carrying a delayed tilt on return.
		wideWeight = free ? (wide ? 1.0F : 0.0F) : Mth.clamp(wideWeight + (wide ? 1.0F : -1.0F) / EASE_TICKS, 0.0F, 1.0F);
		boolean held = tickLayout != null && GravityLock.locked(player);
		lockWeight = Mth.clamp(lockWeight + (held ? 1.0F : -1.0F) / EASE_TICKS, 0.0F, 1.0F);
		if (held) {
			lastLocked.set(lockedFrame(tickLayout, player));
			hasLastLocked = true;
		}
		boolean flies = SeamLayout.of(player.level()) != null && SeamCrossing.flies(player);
		weight = Mth.clamp(weight + (flies ? 1.0F : -1.0F) / EASE_TICKS, 0.0F, 1.0F);
		if (flies || !player.isPassenger() && !player.isSpectator() || SeamCrossing.ridden(player.getRootVehicle()) == player) {
			cross(player, flies);
		}
		tickEyes(player);
		tickSpaceFrame(player);
		tickControls(player);
		tickFreeFrame(player, wide, held);
		tickViewY(player, flies);
		tickGaze(player);
		carryLook(player);
		lastView.set(screenFrame(player, 1.0F));
		freeReturnTicks = Math.max(0, freeReturnTicks - 1);
		traceTick(player);
		traceLook(player);
	}

	/** The up of the view frame at the end of the last tick, in the face frame, and the face region it was in. */
	private static final Vector3f lastUp = new Vector3f(0.0F, 1.0F, 0.0F);
	private static int lastUpFace = -1;

	/** The cosine of the largest turn of the up at a crossing that the look turns with: 30 degrees. */
	private static final float SEAM_CARRY_MIN_COS = 0.866F;

	/** The roll of the screen about the look that eases out after a glide tilted the view frame, in radians. */
	private static float glideRoll;
	private static float glideRollO;
	private static final float GLIDE_ROLL_KEEP = 0.9F;

	private static Vec3 lastPosition = Vec3.ZERO;
	private static final double TELEPORT_DISTANCE = 8.0;

	/** A coordinate handoff never enters the spring: both its orientation and angular velocity live in cube axes. */
	private static void tickGaze(LocalPlayer player) {
		SeamLayout layout = SeamLayout.of(player.level());
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, player.getX(), player.getZ());
		if (face < 0 || BarrelRoll.rolling(player)) {
			hasGaze = false;
			return;
		}
		if (free) {
			// Retain the exact free orientation in cube axes. Leaving space then starts both springs from the view
			// already on screen, including when the same tick transports the player onto a face.
			retainFreeView(player, layout, face);
			return;
		}
		Quaternionf target = SeamRenderer.motionRotation(layout.rotation(face)).mul(targetViewFrame(player, 1.0F));
		Quaternionf ground = face == SeamLayout.SPACE ? target : SeamRenderer.motionRotation(layout.rotation(face));
		if (!hasGaze || lastUpFace < 0 || teleported(layout, lastUpFace, face, player.position())) {
			gaze.reset(target);
			surface.reset(ground);
			screenUpState = ScreenUp.NONE;
			lastUpFace = -1;
		} else {
			gaze.tick(target);
			surface.tick(ground);
			if (freeReturnTicks > 0 && surface.frame(1).transform(new Vector3f(0, 1, 0))
				.distanceSquared(ground.transform(new Vector3f(0, 1, 0))) > 1.0E-6F) {
				freeReturnTicks = FREE_RETURN_TICKS;
			}
		}
		hasGaze = true;
	}

	/** Whether the player is farther from where the last tick put it, carried over a face change, than a step can reach. */
	private static boolean teleported(SeamLayout layout, int lastFace, int face, Vec3 position) {
		return teleported(layout, lastFace, face, lastPosition, position);
	}

	private static boolean teleported(SeamLayout layout, int lastFace, int face, Vec3 last, Vec3 position) {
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
		// A large planet needs orbital speeds above the old eight-block teleport threshold.
		double reach = Math.max(TELEPORT_DISTANCE, viewPlayer == null ? 0.0 : viewPlayer.getDeltaMovement().length() * 2.0 + 1.0);
		return last.distanceToSqr(position) > reach * reach;
	}

	private static void tickEyes(LocalPlayer player) {
		SeamLayout layout = SeamLayout.of(player.level());
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, player.getX(), player.getZ());
		if (face < 0) {
			hasEyes = false;
			return;
		}
		Vec3 down = GravityMotion.down(player, player.getBoundingBox().getCenter());
		Quaternionf target = SeamRenderer.motionRotation(layout.rotation(face)).mul(
			new Quaternionf().rotationTo(0, 1, 0, (float) -down.x, (float) -down.y, (float) -down.z));
		if (!hasEyes || teleported(layout, eyeFace, face, eyePosition, player.position())) {
			eyes.reset(target);
		} else {
			eyes.tick(target);
		}
		hasEyes = true;
		eyeFace = face;
		eyePosition = player.position();
	}

	/**
	 * Carries the selected reference's incline. Stabilized uses only its forward component and levels sideways
	 * against the supporting face; Classic follows the full rounded-surface turn.
	 */
	private static void carryLook(LocalPlayer player) {
		glideRollO = glideRoll;
		glideRoll *= GLIDE_ROLL_KEEP;
		SeamLayout layout = SeamLayout.of(player.level());
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, player.getX(), player.getZ());
		Quaternionf view = viewFrame(player, 1.0F);
		Quaternionf level = screenFrame(player, 1.0F);
		Vector3f up = view.transform(new Vector3f(0.0F, 1.0F, 0.0F));
		Vector3f last = new Vector3f(lastUp);
		int lastFace = lastUpFace;
		lastUp.set(up);
		lastUpFace = face;
		if (inFrame || face < 0) {
			return;
		}
		if (BarrelRoll.rolling(player)) {
			// The roll of the mod holds the screen up. When it stops, the screen up starts again from the yaw.
			screenUpState = ScreenUp.NONE;
			glideRoll = 0.0F;
			glideRollO = 0.0F;
			return;
		}
		boolean tiltEnds = screenUpState == ScreenUp.TILTED && isIdentity(view);
		// A world that was just joined or a teleport keeps no screen up from before: it would stay in the frame of the old
		// place, tilted wrong, until the look changed.
		Vec3 position = player.position();
		boolean placed = lastFace < 0 || teleported(layout, lastFace, face, position);
		lastPosition = position;
		if (placed) {
			screenUpState = ScreenUp.NONE;
		}
		syncScreenUp(player, level);
		if (placed) {
			upright(screenUp, syncedLook, level);
			lastUp.set(up);
		}
		screenUpO.set(screenUp);
		if (free) {
			// In free space the transported screen up is authoritative. Reprojecting a normal almost parallel
			// to the look amplifies rounding error at every tick and slowly rolls repeated pitch-only turns.
			screenUp.fma(-screenUp.dot(syncedLook), syncedLook).normalize();
			return;
		}
		boolean classic = classicView(player);
		if (!classic) {
			upright(screenUp, syncedLook, level);
		}
		// A return from free flight levels the screen around the chosen look. Carrying the incline at the same time
		// would swing a look at the planet toward its horizon. Tick interpolation serves camera and targeting alike.
		// The tilt ended and the yaw took the screen heading. The last step of the tilt is a fraction of a degree, but
		// carried after that it moved a yaw close to straight down by 20 degrees, and the screen rolled with it.
		if (freeReturnTicks <= 0 && !placed && !tiltEnds) {
			carryIncline(player, layout, face, lastFace, last, up, level);
		}
		if (classic) {
			return;
		}
		// Bound the final screen orientation, after gaze has been carried and the new look projected. Limiting
		// the reference normal before that pitch change still allowed a near-vertical look to flip screen up.
		Vector3f before = look(player.yRotO, player.xRotO);
		Vector3f after = look(player.getYRot(), player.getXRot());
		Vector3f carriedUp = new Quaternionf().rotationTo(before, after).transform(new Vector3f(screenUpO));
		float roll = (float) Math.atan2(new Vector3f(carriedUp).cross(screenUp).dot(after), carriedUp.dot(screenUp));
		float limit = (freeReturnTicks > 0 ? 9.0F : 2.5F) * Mth.DEG_TO_RAD;
		new Quaternionf().rotationAxis(Mth.clamp(roll, -limit, limit), after).transform(carriedUp, screenUp);
		screenUp.fma(-screenUp.dot(after), after).normalize();
	}

	private static void carryIncline(LocalPlayer player, SeamLayout layout, int face, int lastFace,
									Vector3f last, Vector3f up, Quaternionf level) {
		if (face != lastFace) {
			// The crossing turned the look by the face motion, so the last up turns the same way.
			int[] m = layout.motion(lastFace, face);
			last.set(m[0] * last.x + m[1] * last.y + m[2] * last.z, m[3] * last.x + m[4] * last.y + m[5] * last.z, m[6] * last.x + m[7] * last.y + m[8] * last.z);
		}
		if (last.distanceSquared(up) < 1.0E-12F) {
			return;
		}
		// A glide keeps its look where the player put it: carried, a fast glide over a small rounding turned the look 90
		// degrees in a few ticks, down to the new face and into the ground there. The screen still levels with the tilt.
		// The level comes over some ticks: at once, a fast glide over a small rounding rolled the screen with a jerk.
		if (player.isFallFlying()) {
			Vector3f before = new Vector3f(screenUp);
			upright(screenUp, syncedLook, level);
			glideRoll += (float) Math.atan2(new Vector3f(screenUp).cross(before).dot(syncedLook), screenUp.dot(before));
			return;
		}
		if (face != lastFace && last.dot(up) < SEAM_CARRY_MIN_COS) {
			// The view did not tilt with the ground, so the up turns by a whole face at the seam. The camera eases that
			// turn (see CameraMixin), and the look keeps its direction. Carried, it turned 90 degrees in one tick.
			return;
		}
		float yRot = player.getYRot();
		float xRot = player.getXRot();
		Quaternionf carry;
		if (classicView(player)) {
			// Classic follows the full change of surface up, including the sideways bank at an oblique crossing.
			carry = new Quaternionf().rotationTo(last, up);
		} else {
			Vector3f look = look(yRot, xRot);
			Vector3f normal = level.transform(new Vector3f(0, 1, 0));
			Vector3f forward = heading(look, level);
			// Stabilized gaze follows only the forward incline; sideways gravity cannot yaw or bank the screen.
			float change = incline(up, normal, forward) - incline(last, normal, forward);
			change = (float) Math.atan2(Math.sin(change), Math.cos(change));
			float facePitch = (float) Math.atan2(-look.dot(normal), screenUp.dot(normal));
			change = Mth.clamp(facePitch + change, -MAX_PITCH * Mth.DEG_TO_RAD, MAX_PITCH * Mth.DEG_TO_RAD) - facePitch;
			carry = new Quaternionf().rotationAxis(change, new Vector3f(normal).cross(forward).normalize());
		}
		Vector3f carried = carry.transform(look(yRot, xRot));
		player.setYRot(yaw(carried, yRot));
		player.setXRot(pitch(carried));
		// The camera shows the carry from the last look over the tick, so the sway moves only at the end of the tick.
		player.yBob += player.getYRot() - yRot;
		player.xBob += player.getXRot() - xRot;
		// The head and body keep their yaw relative to the look, or the model in third person turns a tick late.
		player.yHeadRot += player.getYRot() - yRot;
		player.yBodyRot += player.getYRot() - yRot;
		carry.transform(screenUp);
		syncedLook.set(look(player.getYRot(), player.getXRot()));
		upright(screenUp, syncedLook, level);
	}

	/** The forward/backward component of gravity's tilt, measured in the supporting plane. */
	private static float incline(Vector3f up, Vector3f normal, Vector3f forward) {
		return (float) Math.atan2(up.dot(forward), up.dot(normal));
	}

	/**
	 * The up of the screen for the local player in the face frame, at the end of this tick and at its start. It is kept
	 * as a direction and turned with the look, as games with round planets keep the camera. Worked out from the
	 * angles, it comes from the small part of a look close to straight down that is not straight down, so near there
	 * a small change spun the screen, and the screen shook or rolled over.
	 */
	private static final Vector3f screenUp = new Vector3f(0.0F, 1.0F, 0.0F);
	private static final Vector3f screenUpO = new Vector3f(0.0F, 1.0F, 0.0F);
	/** The look that {@link #screenUp} belongs to. */
	private static final Vector3f syncedLook = new Vector3f(0.0F, 0.0F, 1.0F);
	/** Whether {@link #screenUp} is unset, or was last synced in the face frame or in a tilted view frame. */
	private enum ScreenUp { NONE, FLAT, TILTED }
	private static ScreenUp screenUpState = ScreenUp.NONE;

	/**
	 * Gives the yaw the heading of the screen when the view frame turns back to the face frame, where the screen up
	 * comes from the yaw again. A look near straight down can be a little past it, and its yaw then points away from
	 * the screen heading: the screen spun half a turn the tick the tilt ended, and the keys walked the other way.
	 */
	private static void yawToScreenHeading(LocalPlayer player) {
		float yRot = player.getYRot();
		float change = yaw(heading(look(yRot, player.getXRot()), new Quaternionf()), yRot) - yRot;
		player.setYRot(yRot + change);
		player.yRotO += change;
		swayHand(player, change, 0.0F);
	}

	/**
	 * Moves the sway of the held item with a change of the look that the screen does not show. The sway trails the yaw
	 * and pitch, so a yaw that jumps half a turn at a look close to straight down swung the hand across the screen.
	 */
	private static void swayHand(LocalPlayer player, float yawChange, float pitchChange) {
		player.yBob += yawChange;
		player.yBobO += yawChange;
		player.xBob += pitchChange;
		player.xBobO += pitchChange;
	}

	/** The up of the screen that vanilla shows for a look of yaw and pitch in the face frame. */
	private static Vector3f faceScreenUp(float yRot, float xRot) {
		return new Quaternionf().rotationYXZ((float) Math.PI - yRot * Mth.DEG_TO_RAD, -xRot * Mth.DEG_TO_RAD, 0.0F).transform(new Vector3f(0.0F, 1.0F, 0.0F));
	}

	/**
	 * Brings the screen up in line with the look of the player. Over a flat face it is the up that vanilla shows. A
	 * change of the look from elsewhere, such as vanilla or the server, carries it along by the shortest turn.
	 */
	private static void syncScreenUp(LocalPlayer player, Quaternionf view) {
		boolean identity = isIdentity(view) && !free;
		if (identity && screenUpState == ScreenUp.TILTED) {
			yawToScreenHeading(player);
		}
		Vector3f look = look(player.getYRot(), player.getXRot());
		if (screenUpState == ScreenUp.NONE || identity) {
			screenUp.set(faceScreenUp(player.getYRot(), player.getXRot()));
			screenUpO.set(faceScreenUp(player.yRotO, player.xRotO));
		} else if (!look.equals(syncedLook, 1.0E-6F)) {
			new Quaternionf().rotationTo(syncedLook, look).transform(screenUp);
			if (!free) {
				upright(screenUp, look, view);
			}
		}
		syncedLook.set(look);
		screenUpState = identity ? ScreenUp.FLAT : ScreenUp.TILTED;
	}

	/**
	 * Project the leveling reference onto the screen. At the exact viewing pole, retain its heading; waiting until
	 * ten degrees beyond the pole to resume leveling would produce a sudden roll during an oblique handoff.
	 */
	private static void upright(Vector3f up, Vector3f look, Quaternionf view) {
		Vector3f viewUp = view.transform(new Vector3f(0.0F, 1.0F, 0.0F));
		float along = viewUp.dot(look);
		if (new Vector3f(viewUp).cross(look).lengthSquared() > 1.0E-8F) {
			up.set(viewUp).fma(-along, look).normalize();
		} else {
			up.fma(-up.dot(look), look).normalize();
		}
	}

	/** The direction the screen faces level in the view frame, from the look and the screen up. */
	private static Vector3f heading(Vector3f look, Quaternionf view) {
		Vector3f viewUp = view.transform(new Vector3f(0.0F, 1.0F, 0.0F));
		return new Vector3f(look).mul(screenUp.dot(viewUp)).fma(-look.dot(viewUp), screenUp).normalize();
	}

	/** The up of the screen of the local player for the camera, in the face frame. */
	public static Vector3f screenUp(LocalPlayer player, float partialTicks) {
		syncScreenUp(player, screenFrame(player, 1.0F));
		Vector3f before = look(player.yRotO, player.xRotO);
		Vector3f after = look(player.getYRot(), player.getXRot());
		Quaternionf turn = new Quaternionf().rotationTo(before, after);
		Vector3f carriedUp = turn.transform(new Vector3f(screenUpO));
		float roll = (float) Math.atan2(new Vector3f(carriedUp).cross(screenUp).dot(after), carriedUp.dot(screenUp));
		// Follow the same shortest look arc as targeting, then interpolate only the bounded roll about it.
		// Blending up vectors and reprojecting can accelerate roll mid-tick or collapse near a viewing pole.
		turn = new Quaternionf().slerp(turn, partialTicks);
		Vector3f forward = turn.transform(before);
		Vector3f up = turn.transform(new Vector3f(screenUpO));
		return new Quaternionf().rotationAxis(roll * partialTicks, forward).transform(up).normalize();
	}

	/** The roll about the look that the camera adds to {@link #screenUp}, in radians. */
	public static float glideRoll(float partialTicks) {
		return Mth.lerp(partialTicks, glideRollO, glideRoll);
	}

	/** Ticks before Steadfast ends in which the view wobbles, and the largest roll of the wobble in degrees. */
	private static final float WOBBLE_TICKS = 100.0F;
	private static final float WOBBLE_DEGREES = 5.0F;

	/**
	 * A roll of the view, in radians, that warns that Steadfast runs out: it grows over the last 5 s. The effect of
	 * worn heavy boots is ambient and lasts 1 s at a time, and it does not wobble.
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

	/** The up of the screen that vanilla shows, for the camera. */
	public static Vector3f vanillaScreenUp(float yRot, float xRot) {
		return faceScreenUp(yRot, xRot);
	}

	private static java.io.PrintWriter lookLog;
	private static int lookTicksLeft;

	/** Writes a line to the look log when {@link ClientConfig#traceLook} is on. */
	public static void traceLine(String line) {
		if (!ClientConfig.traceLook || lookLog == null || lookTicksLeft <= 0) {
			return;
		}
		lookLog.println(line);
	}

	/** Writes one line per tick while the view frame is tilted and for 20 ticks after: for finding where the look and the keys disagree. */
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
			// The log flushes once a run ends: a flush on every line stalled the frame on a slow disk.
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

	/** Logs the position, velocity and view of the player for 10 ticks before and 30 after each crossing. */
	private static void traceTick(LocalPlayer player) {
		if (!LoadTrace.active()) {
			return;
		}
		Quaternionf view = viewFrame(player, 1.0F);
		Vec3 delta = player.getDeltaMovement();
		String line = String.format(Locale.ROOT, "  tick pos=%.3f %.3f %.3f vel=%.3f %.3f %.3f yaw=%.1f pitch=%.1f ground=%b tilt=%.1f",
			player.getX(), player.getY(), player.getZ(), delta.x, delta.y, delta.z, player.getYRot(), player.getXRot(),
			player.onGround(), Math.toDegrees(view.angle()));
		// The server crosses a vehicle that the player does not steer, so no client crossing starts the tick lines.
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

	/** A camera-independent control reference, transported in cube axes through every storage handoff. */
	private static void tickControls(LocalPlayer player) {
		SeamLayout layout = SeamLayout.of(player.level());
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, player.getX(), player.getZ());
		if (face < 0) {
			hasControls = false;
			return;
		}
		Quaternionf target = SeamRenderer.motionRotation(layout.rotation(face));
		if (face == SeamLayout.SPACE) {
			target.mul(bodyFrame(player, 1.0F));
		}
		if (!hasControls || teleported(layout, controlFace, face, controlPosition, player.position())) {
			controls.reset(target);
		} else {
			controls.tick(target);
		}
		controlPosition = player.position();
		controlFace = face;
		hasControls = true;
	}

	/** Powered flight uses ground-relative controls; an elytra uses the physical body frame. */
	public static Quaternionf frame(Entity entity, float partialTicks) {
		if (!(entity instanceof LocalPlayer player) || !SeamCrossing.flies(player)) {
			return new Quaternionf();
		}
		SeamLayout layout = SeamLayout.of(entity.level());
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, entity.getX(), entity.getZ());
		if (face >= 0 && player.getAbilities().flying && !player.isFallFlying()) {
			return groundFrame(player, layout, face, partialTicks);
		}
		return bodyFrame(entity, partialTicks);
	}

	/** The retained ground normal also carries an ordinary avatar continuously through a storage handoff. */
	private static Quaternionf groundFrame(LocalPlayer player, SeamLayout layout, int face, float partialTicks) {
		return hasControls && player == viewPlayer && layout == viewLayout
			? SeamRenderer.motionRotation(layout.rotation(face)).conjugate().mul(controls.frame(partialTicks))
			: face == SeamLayout.SPACE ? bodyFrame(player, partialTicks) : new Quaternionf();
	}

	/**
	 * The frame of a lock for the local player, eased with the lock: a lock that begins or ends in the air would turn
	 * the view in one tick from the frame of its face to the frame of the pull. Other entities have the frame of the lock at once.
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

	/** The unlocked smooth orientation reference at a body center. */
	private static Quaternionf frameAt(SeamLayout layout, Vec3 center, boolean local) {
		Vec3 gravity = layout.gravity.directionAt(center.x, center.y, center.z);
		if (gravity == null) {
			return local && hasSpaceFrame && SeamInteraction.regionFace(layout, center.x, center.z) == SeamLayout.SPACE
				? new Quaternionf(spaceFrame) : new Quaternionf();
		}
		Vector3f up = new Vector3f((float) -gravity.x, (float) -gravity.y, (float) -gravity.z);
		return local && hasSpaceFrame && SeamInteraction.regionFace(layout, center.x, center.z) == SeamLayout.SPACE
			? new Quaternionf().rotationTo(spaceFrame.transform(new Vector3f(0.0F, 1.0F, 0.0F)), up).mul(spaceFrame)
			: new Quaternionf().rotationTo(new Vector3f(0.0F, 1.0F, 0.0F), up);
	}

	/**
	 * Carries {@link #spaceFrame} to the up at the player. It starts upright in the storage frame, or turned half a turn
	 * when the up points down there, so the first turn is never more than a quarter turn.
	 */
	private static void tickSpaceFrame(LocalPlayer player) {
		SeamLayout layout = SeamLayout.of(player.level());
		Vec3 center = player.position().add(0.0, player.getBbHeight() / 2.0, 0.0);
		if (layout == null || SeamInteraction.regionFace(layout, center.x, center.z) != SeamLayout.SPACE) {
			hasSpaceFrame = false;
			return;
		}
		Vec3 gravity = layout.gravity.directionAt(center.x, center.y, center.z);
		if (gravity == null) {
			// A genuine zero of the field supplies no new up. Retain the previous orientation.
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
	 * Starts, keeps or ends {@link #freeFrame}. It holds in creative or spectator flight in the space region, and for
	 * every player past the exosphere. This is a view-only boundary: gravity persists in vacuum. The last leveled
	 * reference starts the free view without a roll; the retained springs ease its return without changing the look.
	 */
	private static void tickFreeFrame(LocalPlayer player, boolean flying, boolean held) {
		SeamLayout layout = SeamLayout.of(player.level());
		int region = layout == null || !layout.hasSpace() ? -1 : SeamInteraction.regionFace(layout, player.getX(), player.getZ());
		boolean placed = region >= 0 && (lastUpFace < 0 || teleported(layout, lastUpFace, region, player.position()));
		if (freeRegion >= 0 && region >= 0 && region != freeRegion) {
			Quaternionf motion = SeamRenderer.motionRotation(layout.motion(freeRegion, region));
			freeFrame.premul(motion);
			lastView.premul(motion);
		}
		freeRegion = region;
		if (placed) {
			free = false;
			freeReturnTicks = 0;
			lastView.set(region == SeamLayout.SPACE ? targetViewFrame(player, 1.0F) : new Quaternionf());
		}
		boolean holds = false;
		if (region >= 0 && !held && !player.isFallFlying() && !player.isPassenger() && !BarrelRoll.rolling(player)) {
			Vec3 p = layout.cubeOffset(region, player.getX(), player.getY(), player.getZ());
			// A gap on the way back keeps the frame from starting and ending each tick at the exosphere. The space
			// region has its own gap between the limits to leave and to come back.
			double gap = free ? FREE_RETURN_GAP : 0.0;
			holds = region == SeamLayout.SPACE && (flying || p.length() > layout.gravity.exosphereRadius() - gap);
		}
		if (!holds) {
			if (free) {
				// Mouse input can turn the free frame between ticks, immediately before flight ends. Seed the
				// springs from that latest orientation, rather than the preceding tick's potentially inverted up.
				if (region >= 0) {
					retainFreeView(player, layout, region);
				}
				free = false;
				freeReturnTicks = FREE_RETURN_TICKS;
			}
			return;
		}
		if (!free) {
			freeFrame.set(lastView);
			free = true;
			freeReturnTicks = 0;
		}
	}

	private static void retainFreeView(LocalPlayer player, SeamLayout layout, int face) {
		syncScreenUp(player, freeFrame);
		Quaternionf toCube = SeamRenderer.motionRotation(layout.rotation(face));
		Quaternionf held = new Quaternionf(toCube).mul(freeFrame);
		gaze.reset(held);
		// A looping free frame can have its up almost along the look. Its projection is then ill-conditioned:
		// even bounded endpoint roll can spin between render fractions. Start leveling from the actual screen up.
		Vector3f up = held.transform(new Vector3f(0, 1, 0));
		Vector3f shown = toCube.transform(new Vector3f(screenUp));
		surface.reset(new Quaternionf().rotationTo(up, shown).mul(held));
		hasGaze = true;
	}

	private static boolean freeView(Entity entity) {
		return free && entity == viewPlayer && SeamLayout.of(entity.level()) == viewLayout;
	}

	private static boolean isIdentity(Quaternionf q) {
		return Math.abs(q.x) < 1.0E-6F && Math.abs(q.y) < 1.0E-6F && Math.abs(q.z) < 1.0E-6F;
	}

	/** The look of yaw and pitch, in degrees, as a unit direction. */
	public static Vector3f look(float yRot, float xRot) {
		// Vanilla's lookup-table trig quantizes small automatic turns; converting back each tick accumulated drift.
		double yaw = Math.toRadians(yRot);
		double pitch = Math.toRadians(xRot);
		double horizontal = Math.cos(pitch);
		return new Vector3f((float) (-Math.sin(yaw) * horizontal), (float) -Math.sin(pitch), (float) (Math.cos(yaw) * horizontal));
	}

	/**
	 * Yaw of a unit direction, in degrees, near a yaw it continues from. At the exact viewing pole keep the heading;
	 * the precise look calculation still retains real mouse turns immediately beside that pole.
	 */
	private static float yaw(Vector3f look, float near) {
		if (look.x * look.x + look.z * look.z < 1.0E-12F) {
			return near;
		}
		return near + Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-look.x, look.z)) - near);
	}

	private static float pitch(Vector3f look) {
		// Near a pole, float Y rounds toward +/-1 while X/Z still retain precise angular information.
		return (float) Math.toDegrees(Math.atan2(-look.y, Math.hypot(look.x, look.z)));
	}

	/** Yaw and pitch in a frame for a look of yaw and pitch in the face frame. */
	public static float[] anglesIn(Quaternionf frame, float yRot, float xRot) {
		Vector3f local = new Quaternionf(frame).conjugate().transform(look(yRot, xRot));
		return new float[] {yaw(local, yRot), pitch(local)};
	}

	/** Whether this local player's camera has initialized its shared look and orientation history. */
	public static boolean hasView(Entity entity) {
		return hasGaze && entity == viewPlayer && SeamLayout.of(entity.level()) == viewLayout && !BarrelRoll.rolling(entity);
	}

	/** Classic applies to cube faces only; orbital/free-space cameras retain their continuous reference. */
	public static boolean classicView(Entity entity) {
		if (ClientConfig.stabilizedFaceCamera() || !(entity instanceof LocalPlayer) || BarrelRoll.rolling(entity)) {
			return false;
		}
		SeamLayout layout = SeamLayout.of(entity.level());
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, entity.getX(), entity.getZ());
		return face >= 0 && face != SeamLayout.SPACE && !freeView(entity);
	}

	/** The selected face camera reference, or the retained orbital/free-space reference. */
	public static Quaternionf viewFrame(Entity entity, float partialTicks) {
		if (freeView(entity)) {
			return new Quaternionf(freeFrame);
		}
		if (classicView(entity)) {
			return targetViewFrame(entity, partialTicks);
		}
		if (hasView(entity)) {
			int face = SeamInteraction.regionFace(viewLayout, entity.getX(), entity.getZ());
			if (face >= 0) {
				return SeamRenderer.motionRotation(viewLayout.rotation(face)).conjugate().mul(gaze.frame(partialTicks));
			}
		}
		return targetViewFrame(entity, partialTicks);
	}

	/** Roll and mouse yaw use the leveled supporting face, or the rounded-surface reference in Classic mode. */
	public static Quaternionf screenFrame(Entity entity, float partialTicks) {
		if (classicView(entity)) {
			return viewFrame(entity, partialTicks);
		}
		if (freeView(entity)) {
			return new Quaternionf(freeFrame);
		}
		SeamLayout layout = SeamLayout.of(entity.level());
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, entity.getX(), entity.getZ());
		if (hasView(entity) && face >= 0) {
			return SeamRenderer.motionRotation(layout.rotation(face)).conjugate().mul(surface.frame(partialTicks));
		}
		return face >= 0 && face != SeamLayout.SPACE ? new Quaternionf() : viewFrame(entity, partialTicks);
	}

	/** Gravity and the accessibility/Steadfast overrides supply an up target, never a forced gaze direction. */
	private static Quaternionf targetViewFrame(Entity entity, float partialTicks) {
		SeamLayout layout = SeamLayout.of(entity.level());
		// Under Steadfast the pull stays straight down in the face frame, so the view does too.
		if (layout == null || entity instanceof LocalPlayer && BarrelRoll.rolling(entity)) {
			return new Quaternionf();
		}
		return withLock(layout, entity, partialTicks, () -> freeViewFrame(layout, entity, partialTicks));
	}

	private static Quaternionf freeViewFrame(SeamLayout layout, Entity entity, float partialTicks) {
		Vec3 center = entity.getPosition(partialTicks).add(0.0, entity.getBbHeight() / 2.0, 0.0);
		boolean local = entity instanceof LocalPlayer;
		if (classicView(entity)) {
			int face = SeamInteraction.regionFace(layout, entity.getX(), entity.getZ());
			return ClassicFaceCamera.frame(layout, face, center, viewOffsetO.lerp(viewOffset, partialTicks),
				ClientConfig.edgeCameraTilt(), Mth.lerp(partialTicks, wideWeightO, wideWeight), flightWeight(partialTicks));
		}
		Quaternionf physical = frameAt(layout, center, local);
		if (!local || ClientConfig.edgeCameraTilt() || SeamInteraction.regionFace(layout, center.x, center.z) == SeamLayout.SPACE) {
			return physical;
		}
		Vec3 point = center.add(viewOffsetO.lerp(viewOffset, partialTicks));
		Vec3 down = CubeSurface.down(layout, point.x, point.y, point.z, TILT_OFF_RADIUS);
		Quaternionf ground = down == null ? new Quaternionf()
			: new Quaternionf().rotationTo(0.0F, 1.0F, 0.0F, (float) -down.x, (float) -down.y, (float) -down.z);
		float blend = flightWeight(partialTicks);
		return ground.slerp(physical, blend * blend * (3.0F - 2.0F * blend));
	}

	/** Smoothed eye/free-flight reference carried in cube axes. The grounded avatar uses {@link #modelFrame}. */
	public static Quaternionf bodyFrame(Entity entity, float partialTicks) {
		SeamLayout layout = SeamLayout.of(entity.level());
		if (layout == null) {
			return new Quaternionf();
		}
		if (hasEyes && entity == viewPlayer && layout == viewLayout && !GravityLock.locked(entity)) {
			int face = SeamInteraction.regionFace(layout, entity.getX(), entity.getZ());
			if (face >= 0) {
				return SeamRenderer.motionRotation(layout.rotation(face)).conjugate().mul(eyes.frame(partialTicks));
			}
		}
		Vec3 center = entity.getPosition(partialTicks).add(0.0, entity.getBbHeight() / 2.0, 0.0);
		Vec3 down = GravityMotion.down(entity, center);
		Vector3f up = new Vector3f((float) -down.x, (float) -down.y, (float) -down.z);
		return entity instanceof LocalPlayer && hasSpaceFrame && SeamInteraction.regionFace(layout, center.x, center.z) == SeamLayout.SPACE
			? new Quaternionf().rotationTo(spaceFrame.transform(new Vector3f(0.0F, 1.0F, 0.0F)), up).mul(spaceFrame)
			: new Quaternionf().rotationTo(0.0F, 1.0F, 0.0F, up.x, up.y, up.z);
	}

	/**
	 * The avatar settles upright to its supporting face, including ordinary jumps. Its ground reference is retained
	 * in cube axes, so a handoff does not instantly turn the skin by ninety degrees. Only that short transition
	 * tilts a grounded avatar; the separately smoothed eye reference cannot leave its feet floating on a flat face.
	 * Elytra uses its free-flight reference. Turned models retain the collision center as their pivot.
	 */
	public static Quaternionf modelFrame(LocalPlayer player, float partialTicks) {
		SeamLayout layout = SeamLayout.of(player.level());
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, player.getX(), player.getZ());
		if (face < 0) {
			return new Quaternionf();
		}
		if (player.isFallFlying()) {
			return bodyFrame(player, partialTicks);
		}
		return groundFrame(player, layout, face, partialTicks);
	}

	/**
	 * The frame of a Steadfast lock: the face frame, which is the storage frame on a face. In space, whose storage is in
	 * the frame of the UP face, it is the frame of the face of the lock.
	 */
	private static Quaternionf lockedFrame(SeamLayout layout, Entity entity) {
		if (SeamInteraction.regionFace(layout, entity.getX(), entity.getZ()) != SeamLayout.SPACE) {
			return new Quaternionf();
		}
		Vec3 down = layout.faceDown(GravityLock.lockFace(layout, entity));
		return new Quaternionf().rotationTo(0.0F, 1.0F, 0.0F, (float) -down.x, (float) -down.y, (float) -down.z);
	}

	/** How far the body is in flight, from 0 on the ground to 1 in flight. */
	public static float flightWeight(float partialTicks) {
		return Mth.lerp(partialTicks, weightO, weight);
	}

	/**
	 * Mouse yaw follows the leveled surface reference; pitch follows screen right. The two mouse axes are independent:
	 * slope compensation here made a horizontal turn unexpectedly climb or dive. Automatic incline changes belong
	 * to carryLook. Input uses the displayed frame and turns both interpolation endpoints at once.
	 */
	public static boolean turn(LocalPlayer player, double xo, double yo) {
		float partialTicks = player.level().tickRateManager().isEntityFrozen(player) ? 1.0F
			: Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true);
		Quaternionf frame = screenFrame(player, partialTicks);
		// Past the exosphere the frame can be the storage frame, where vanilla would clamp the pitch.
		if (isIdentity(frame) && isIdentity(viewFrame(player, 1.0F)) && !free) {
			return false;
		}
		// The mouse handler turns the player every frame, also by nothing. The look through the frame and back changes
		// by a rounding error each time, which adds up to a slow drift.
		if (xo == 0.0 && yo == 0.0) {
			return true;
		}
		float yawChange = (float) xo * 0.15F;
		float pitchChange = (float) yo * 0.15F;
		Vector3f shownUp = screenUp(player, partialTicks);
		Vec3 direction = viewLook(player, partialTicks, player.getViewVector(partialTicks));
		Vector3f look = new Vector3f((float) direction.x, (float) direction.y, (float) direction.z);
		Vector3f up = frame.transform(new Vector3f(0.0F, 1.0F, 0.0F));
		Quaternionf yawTurn = new Quaternionf().rotationAxis(-yawChange * Mth.DEG_TO_RAD, up);
		// The pitch from the look and the screen up, which goes past 90 where the look went over straight down.
		float pitch = (float) Math.toDegrees(Math.atan2(-look.dot(up), shownUp.dot(up)));
		// Automatic leveling can temporarily carry the displayed view past a limit. Bound only the new input:
		// pulling the existing pitch back into range here turns a small mouse movement into a reverse snap.
		float change = pitchChange >= 0.0F ? Math.min(pitchChange, Math.max(0.0F, MAX_PITCH - pitch))
			: Math.max(pitchChange, Math.min(0.0F, -MAX_PITCH - pitch));
		// Past the exosphere the pitch past the limit turns the frame over with the look, about the screen right.
		float over = free ? pitchChange - change : 0.0F;
		change += over;
		// Down about the right of the screen, then right about the up of the frame. Both keep the screen upright. The
		// last look turns the same way, as vanilla adds the change to both.
		Vector3f right = new Vector3f(shownUp).cross(look).normalize();
		Quaternionf turn = new Quaternionf(yawTurn)
			.mul(new Quaternionf().rotationAxis(change * Mth.DEG_TO_RAD, right));
		Vector3f turned = turn.transform(look(player.getYRot(), player.getXRot()));
		Vector3f oldLook = turn.transform(look(player.yRotO, player.xRotO));
		turn.transform(screenUp);
		turn.transform(screenUpO);
		if (over != 0.0F) {
			freeFrame.premul(new Quaternionf().rotationAxis(over * Mth.DEG_TO_RAD, yawTurn.transform(right))).normalize();
		}
		float newYRot = yaw(turned, player.getYRot());
		float newXRot = pitch(turned);
		// The hand sways by the turn the screen shows, as in vanilla, and not by the larger turn of the yaw near straight down.
		swayHand(player, newYRot - player.getYRot() - yawChange, newXRot - player.getXRot() - change);
		player.setYRot(newYRot);
		player.setXRot(newXRot);
		player.yRotO = yaw(oldLook, newYRot);
		player.xRotO = pitch(oldLook);
		syncedLook.set(look(player.getYRot(), player.getXRot()));
		return true;
	}

	/**
	 * The yaw that the movement keys walk along: the forward of the screen, level in the view frame. Near an edge the
	 * view frame tilts the camera, so a look that the screen shows 45 degrees down can be straight down in the face.
	 * There the yaw of the face turned far with a small mouse move and flipped past the vertical, and W walked away
	 * from where the screen looked.
	 */
	public static float moveYaw(LocalPlayer player) {
		Quaternionf frame = screenFrame(player, 1.0F);
		if (inFrame || isIdentity(frame)) {
			return player.getYRot();
		}
		syncScreenUp(player, frame);
		return yaw(heading(look(player.getYRot(), player.getXRot()), frame), player.getYRot());
	}

	/**
	 * Free steering in space uses physical up. Ordinary movement over a face, including a jump, keeps its heading
	 * projected onto that face so pressing forward does not push the feet down into an uphill obstacle.
	 * Creative and elytra flight already move in their physics frame.
	 */
	public static @Nullable Quaternionf airborneMoveFrame(LocalPlayer player) {
		SeamLayout layout = SeamLayout.of(player.level());
		if (inFrame || layout == null || SeamInteraction.regionFace(layout, player.getX(), player.getZ()) != SeamLayout.SPACE) {
			return null;
		}
		Quaternionf frame = bodyFrame(player, 1.0F);
		return isIdentity(frame) ? null : frame;
	}

	/** The yaw in a view frame of the heading of the screen, for {@link #airborneMoveFrame}. */
	public static float yawInFrame(LocalPlayer player, Quaternionf frame) {
		syncScreenUp(player, screenFrame(player, 1.0F));
		Vector3f heading = new Quaternionf(frame).conjugate().transform(heading(look(player.getYRot(), player.getXRot()), frame));
		return yaw(heading, player.getYRot());
	}

	/** A vector in a frame, turned into the face frame. */
	public static Vec3 fromFrame(Quaternionf frame, Vec3 v) {
		return turn(frame, v);
	}

	/**
	 * Starts vanilla flight physics in its control frame: velocity and look turn into that frame. An identity frame
	 * still enters, so ordinary airborne steering cannot mistake ground-aligned creative flight for a fall.
	 */
	public static boolean enterFrame(LocalPlayer player) {
		Quaternionf frame = frame(player, 1.0F);
		if (!SeamCrossing.flies(player) || SeamLayout.of(player.level()) == null) {
			return false;
		}
		physicsFrame.set(frame);
		worldYRot = player.getYRot();
		worldXRot = player.getXRot();
		syncScreenUp(player, screenFrame(player, 1.0F));
		Quaternionf toAir = new Quaternionf(frame).conjugate();
		Vector3f look = look(worldYRot, worldXRot);
		Vector3f localLook = toAir.transform(new Vector3f(look));
		// Elytra aerodynamics needs the actual look, with yaw and pitch taken from the same transformed vector.
		// The leveled screen's heading differs from that look's projection near an oblique cube edge. Powered
		// movement, and a glide looking exactly along flight up, still use the screen's stable heading.
		Vector3f heading = player.isFallFlying() && localLook.x * localLook.x + localLook.z * localLook.z > 1.0E-10F
			? localLook : toAir.transform(heading(look, frame));
		player.setDeltaMovement(turn(toAir, player.getDeltaMovement()));
		player.setYRot(yaw(heading, worldYRot));
		player.setXRot(pitch(localLook));
		((GravityEntityAccess) player).cubism$setPhysicsFrame(physicsFrame);
		inFrame = true;
		return true;
	}

	/** Ends flight physics in the air frame: the velocity turns back, and the look is the one from before. */
	public static void leaveFrame(LocalPlayer player) {
		inFrame = false;
		((GravityEntityAccess) player).cubism$setPhysicsFrame(null);
		player.setDeltaMovement(turn(physicsFrame, player.getDeltaMovement()));
		player.setYRot(worldYRot);
		player.setXRot(worldXRot);
	}

	public static boolean inFrame() {
		return inFrame;
	}

	/**
	 * Runs a move of vanilla, which collides with blocks in the face frame, from inside the air frame: the move and the
	 * velocity turn into the face frame for it and back after.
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
			((GravityEntityAccess) player).cubism$setPhysicsFrame(physicsFrame);
			inFrame = true;
		}
	}

	/** Powered ascent/descent uses exactly the same reference as flight travel and braking. */
	public static Vec3 upInFrame(LocalPlayer player, Vec3 change) {
		return turn(frame(player, 1.0F), change);
	}

	/**
	 * The eye as the camera shows it: the eye stands along the up of the air frame, about the center of the body. The
	 * eye of vanilla stands along the up of the face.
	 */
	public static Vec3 eyePosition(Entity entity, float partialTicks, Vec3 vanillaEye) {
		Quaternionf frame = bodyFrame(entity, partialTicks);
		if (isIdentity(frame)) {
			return vanillaEye;
		}
		float halfHeight = entity.getBbHeight() / 2.0F;
		Vector3f eye = frame.transform(new Vector3f(0.0F, entity.getEyeHeight() - halfHeight, 0.0F));
		return SeamCrossing.clearEye(entity, vanillaEye, entity.getPosition(partialTicks).add(eye.x, halfHeight + eye.y, eye.z));
	}

	/** Includes the camera's crouch interpolation, cart placement and collision clearance, even between renders. */
	public static Vec3 pickEye(Entity entity, float partialTicks, Vec3 vanillaEye) {
		var camera = Minecraft.getInstance().gameRenderer.mainCamera();
		if (SeamLayout.of(entity.level()) != null && camera.entity() == entity && camera.isInitialized()) {
			return ((CameraEye) camera).cubism$eyePosition(partialTicks);
		}
		return eyePosition(entity, partialTicks, vanillaEye);
	}

	/** Camera and targeting share direction interpolation, avoiding storage-yaw flips near vertical. */
	public static Vec3 viewLook(Entity entity, float partialTicks, Vec3 vanillaLook) {
		if (!(entity instanceof LocalPlayer player) || SeamLayout.of(entity.level()) == null) {
			return vanillaLook;
		}
		// Both endpoints are already transported by a storage handoff. Interpolate directions, so storage yaw
		// cannot flip at a pole and the removed sideways component of gravity cannot return between ticks.
		Vector3f before = look(player.yRotO, player.xRotO);
		Vector3f after = look(player.getYRot(), player.getXRot());
		Quaternionf turn = new Quaternionf().slerp(new Quaternionf().rotationTo(before, after), partialTicks);
		Vector3f shown = turn.transform(before).normalize();
		return new Vec3(shown.x, shown.y, shown.z);
	}

	/** A direction in the face frame, turned into the air frame. */
	public static Vec3 inAirFrame(LocalPlayer player, Vec3 v) {
		return turn(frame(player, 1.0F).conjugate(), v);
	}

	private static Vec3 turn(Quaternionf q, Vec3 v) {
		Vector3d turned = new Quaterniond(q).normalize().transform(new Vector3d(v.x, v.y, v.z));
		return new Vec3(turned.x, turned.y, turned.z);
	}

	/**
	 * Moves the player into the region of the next face when it flew or walked past the diagonal, the same way the server
	 * moves other entities. The server follows with the first movement in the new region, so a walker does not wait a
	 * tick for the server to move it. The last tick moves along, so the frame between the two ticks stays in place.
	 */
	private static void cross(LocalPlayer player, boolean flies) {
		SeamLayout layout = SeamLayout.of(player.level());
		if (layout == null) {
			return;
		}
		// A ridden vehicle carries the player over, as the player alone would cross.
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
		// A walker crosses by the rule of the server: far enough past the diagonal, or with ground under it in the new frame.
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
	 * Turns the player into the region of the next face when the server moved the vehicle it rides and does not steer
	 * there. The vehicle then places it as its rider, after this.
	 */
	public static void carriedAcross(LocalPlayer player, int from, int to, double vehiclePivotY) {
		SeamLayout layout = SeamLayout.of(player.level());
		if (layout != null) {
			int[] m = layout.motion(from, to);
			SeamCrossing.Turned turned = SeamCrossing.turned(layout, player, to);
			// The rider stands upright about the pivot of its vehicle, as the vehicle does (ClientPacketListenerMixin).
			// About its own center it came out a few tenths of a block off the seat, and the camera swept there.
			Vec3 pivot = new Vec3(0.0, vehiclePivotY - player.getY(), 0.0);
			turned = new SeamCrossing.Turned(SeamInteraction.move(m, player.position().add(pivot)).subtract(pivot), turned.velocity(), turned.yRot(), turned.xRot());
			turnPlayer(player, m, turned);
		}
	}

	private static void turnPlayer(LocalPlayer player, int[] m, SeamCrossing.Turned turned) {
		Vector3f oldLook = turnLook(m, look(player.yRotO, player.xRotO));
		turnBody(player, m, turned);
		// The chunk cache sorts chunks into the vanilla and the seam store by this center. The server moves it only when
		// it follows the crossing, and until then the chunks of the new region would be seam chunks.
		((ClientLevel) player.level()).getChunkSource().updateViewCenter(SectionPos.blockToSectionCoord(player.getX()), SectionPos.blockToSectionCoord(player.getZ()));
		// The hand sways behind the look. It keeps the same lag behind the turned look, or it swings at the crossing.
		float yRot = player.getYRot();
		float xRot = player.getXRot();
		player.yBob = turned.yRot() - Mth.wrapDegrees(yRot - player.yBob);
		player.yBobO = turned.yRot() - Mth.wrapDegrees(yRot - player.yBobO);
		player.xBob = turned.xRot() - (xRot - player.xBob);
		player.xBobO = turned.xRot() - (xRot - player.xBobO);
		// The body and head keep their yaw relative to the look, or the model spins to catch up.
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
		// A rider crosses when the packet of its vehicle comes, between two ticks, and the frames until the next tick
		// blend from the last screen up. Unturned, it rolled the view about 30 degrees, and the seam correction held that
		// roll and the light of entities and the held item that turns with it, then eased it out.
		screenUpO.set(turnLook(m, screenUpO));
		syncedLook.set(look(player.getYRot(), player.getXRot()));
		((TurnableAvatarState) player.avatarState()).cubism$turn(m, player.getBbHeight() / 2.0);
		if (LoadTrace.active()) {
			RECENT_TICKS.forEach(LoadTrace::event);
			RECENT_TICKS.clear();
			traceTicksLeft = 30;
		}
	}

	/** The camera rotation that vanilla, with the roll of the Do a Barrel Roll mod, shows for a look in the face frame. */
	public static Quaternionf rolledView(float yRot, float xRot, float roll) {
		return new Quaternionf().rotationYXZ((float) Math.PI - yRot * Mth.DEG_TO_RAD, -xRot * Mth.DEG_TO_RAD, -roll * Mth.DEG_TO_RAD);
	}

	/** Where the sky and the light read the local time: the body center, which a crossing carries over exactly. */
	public static Vec3 timeFocus(Entity body, float partialTicks) {
		return body.getPosition(partialTicks).add(0.0, body.getBbHeight() / 2.0, 0.0);
	}

	/**
	 * Puts a body where the crossing turns it, with its velocity and yaw. The last positions turn along, so the frame
	 * between the two ticks stays in place. The crossing can move the body off a block (see SeamCrossing.turned); the
	 * last positions move with it, or the camera passes through that block on the way during the first tick. Returns
	 * how far the yaw of a body other than the player turned, in degrees.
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
