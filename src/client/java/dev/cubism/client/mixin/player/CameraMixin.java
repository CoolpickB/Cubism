package dev.cubism.client.mixin.player;

import dev.cubism.client.compat.BarrelRoll;
import dev.cubism.client.CubeFlight;
import dev.cubism.client.CameraEye;
import dev.cubism.client.ClientConfig;
import dev.cubism.gravity.GravityLock;
import dev.cubism.client.render.SeamRenderer;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.debug.LoadTrace;
import dev.cubism.client.SeamClient;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.Minecart;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.phys.Vec3;
import org.joml.AxisAngle4f;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The camera follows the selected gaze reference of {@link CubeFlight}. A seam changes storage
 * coordinates, carrying look and interpolation history with it, without adding a second visual turn.
 *
 * <p>The retained reference also stabilizes accessibility and Steadfast transitions. Other camera providers retain
 * their residual seam correction. Eye placement follows its own retained gravity frame.
 */
@Mixin(Camera.class)
public abstract class CameraMixin implements CameraEye {
	@Unique private static final float SMOOTH_TICKS = 8.0F;
	/** A crossing while the Do a Barrel Roll mod rolls the player leaves a larger turn of the screen, which eases slower so the bank does not snap back. */
	@Unique private static final float ROLL_SMOOTH_TICKS = 20.0F;
	@Unique private float cubism$smoothTicks = SMOOTH_TICKS;
	/** A seam crossing moves the entity less than this far from where the face motion puts it, in blocks. */
	@Unique private static final double SEAM_TURN_MAX_JUMP = 8.0;

	@Shadow @Final private static Vector3fc FORWARDS;
	@Shadow @Final private static Vector3fc UP;
	@Shadow @Final private static Vector3fc LEFT;

	@Shadow private Entity entity;
	@Shadow private float eyeHeight;
	@Shadow private float eyeHeightOld;
	@Shadow @Final private Quaternionf rotation;
	@Shadow @Final private Vector3f forwards;
	@Shadow @Final private Vector3f up;
	@Shadow @Final private Vector3f left;
	@Shadow private int matrixPropertiesDirty;

	@Shadow protected abstract void setPosition(double x, double y, double z);

	/**
	 * The probe gives the sky color, the sun angle and the lightmap the local time at the point it samples. It samples
	 * the point the sky of the cube reads, or the shader pack mixes two local times near an edge.
	 */
	@ModifyArg(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/attribute/EnvironmentAttributeProbe;tick(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/phys/Vec3;)V"), index = 1)
	private Vec3 cubism$probeAtTimeFocus(Vec3 position) {
		SeamLayout layout = SeamLayout.of(this.entity.level());
		return layout == null ? position : layout.ownerStorage(CubeFlight.timeFocus(this.entity, 1.0F));
	}

	/** The extractor of the lightmap reads the probe of the camera. For the lightmap of a face it gets the probe of that face. */
	@Inject(method = "attributeProbe", at = @At("RETURN"), cancellable = true)
	private void cubism$faceProbe(CallbackInfoReturnable<net.minecraft.world.attribute.EnvironmentAttributeProbe> cir) {
		var probe = dev.cubism.client.render.FaceLightmaps.probeOverride();
		if (probe != null) {
			cir.setReturnValue(probe);
		}
	}

	@Unique private Entity cubism$lastEntity;
	@Unique private boolean cubism$stabilizedFaceCamera;
	@Unique private final Quaternionf cubism$correction = new Quaternionf();
	@Unique private float cubism$flipTime;
	@Unique private final Quaternionf cubism$frameRotation = new Quaternionf();
	@Unique private int cubism$lastFace = -1;
	@Unique private Vec3 cubism$lastPosition = Vec3.ZERO;
	/** The screen orientation reference from {@link CubeFlight#viewFrame}. */
	@Unique private Quaternionf cubism$view = new Quaternionf();
	/** The camera rotation of the frame before the last one, and the times of the two frames, for the turn rate of the camera. */
	@Unique private final Quaternionf cubism$rotationBefore = new Quaternionf();
	@Unique private float cubism$timeBefore;
	@Unique private float cubism$lastTime;
	/**
	 * How far the shown eye stands from the vanilla eye, in blocks. It moves in at once when a wall comes near and out
	 * at {@link #EYE_EASE_OUT} blocks per tick. A broken block loses its collision at once, but its chunk mesh is built
	 * again a few frames later, so an eye that jumped into the gap would look through the old faces.
	 */
	@Unique private double cubism$eyeReach = Double.MAX_VALUE;
	@Unique private float cubism$eyeReachTime;
	/** Whether the last eye stood where the frame wants it, not held back by a wall or by the ease. */
	@Unique private boolean cubism$eyeFull = true;
	@Unique private static final double EYE_EASE_OUT = 0.15;
	@Unique private Entity cubism$eyeEntity;

	@Inject(method = "alignWithEntity", at = @At("HEAD"))
	private void cubism$updateFrameRotation(float partialTicks, CallbackInfo ci) {
		float now = this.entity.tickCount + partialTicks;
		this.cubism$view = CubeFlight.viewFrame(this.entity, partialTicks);
		Quaternionf airTurn = this.cubism$airTurn(partialTicks);
		if (this.entity != this.cubism$lastEntity || this.cubism$stabilizedFaceCamera != ClientConfig.stabilizedFaceCamera()) {
			this.cubism$lastEntity = this.entity;
			this.cubism$stabilizedFaceCamera = ClientConfig.stabilizedFaceCamera();
			this.cubism$correction.identity();
			this.cubism$lastFace = -1;
			this.cubism$timeBefore = this.cubism$lastTime = now;
		}
		this.cubism$turnAcrossSeam(partialTicks, now, airTurn);
		this.cubism$rotationBefore.set(this.rotation);
		this.cubism$timeBefore = this.cubism$lastTime;
		this.cubism$lastTime = now;
		this.cubism$frameRotation.set(this.cubism$smoothedCorrection(now).mul(airTurn));
		SeamClient.lightFrame.set(this.cubism$smoothedCorrection(now).mul(this.cubism$view).mul(cubism$lightTwist(this.entity, this.cubism$view, partialTicks)));
	}

	@Unique
	private static Quaternionf cubism$view(float yRot, float xRot) {
		return new Quaternionf().rotationYXZ((float) Math.PI - yRot * Mth.DEG_TO_RAD, -xRot * Mth.DEG_TO_RAD, 0.0F);
	}

	/**
	 * The turn from the view of vanilla to the view upright in the air frame. Both look the same way, so it is a
	 * roll about the look.
	 */
	@Unique
	private Quaternionf cubism$airTurn(float partialTicks) {
		Quaternionf air = this.cubism$view;
		// The kept screen up also holds in the frames before the view tilts within the tick. A look close to straight
		// down that the first tilt carried over it has a yaw half a turn from the last one, and the yaw of vanilla
		// spun the screen between the two.
		Quaternionf now = this.entity instanceof LocalPlayer ? CubeFlight.viewFrame(this.entity, 1.0F) : air;
		float glideRoll = this.entity instanceof LocalPlayer player ? CubeFlight.glideRoll(partialTicks) + CubeFlight.steadfastWobble(player, partialTicks) : 0.0F;
		float yRot = this.entity.getViewYRot(partialTicks);
		float xRot = this.entity.getViewXRot(partialTicks);
		if (Math.abs(air.x) < 1.0E-6F && Math.abs(air.y) < 1.0E-6F && Math.abs(air.z) < 1.0E-6F
			&& Math.abs(now.x) < 1.0E-6F && Math.abs(now.y) < 1.0E-6F && Math.abs(now.z) < 1.0E-6F
			&& (!(this.entity instanceof LocalPlayer) || SeamLayout.of(this.entity.level()) == null || BarrelRoll.rolling(this.entity))) {
			return new Quaternionf().rotationAxis(glideRoll, CubeFlight.look(yRot, xRot));
		}
		if (this.entity instanceof LocalPlayer player) {
			// A live mode change can clear gaze history between ticks. Keep the shared look interpolation even
			// then, while both references are upright, so targeting still agrees with the first rendered frame.
			// Vanilla blends the yaw and the pitch of the face frame between two ticks. Over an edge the look in that frame
			// turns fast and passes near straight up or down, where the yaw swings, and the blended look left the straight
			// turn within each tick: a wobble that grew with the speed. The look is blended in the view frame instead and
			// turned with the frame at this moment. The turn from the look of vanilla to it goes before the roll.
			// Correct the actual vanilla quaternion, whose float half-angle trig loses precision near a half turn.
			// Using an ideal look here left that error in the rendered camera, even though targeting was precise.
			Quaternionf vanilla = cubism$view(yRot, xRot);
			Vector3f vanillaLook = vanilla.transform(new Vector3f(FORWARDS));
			Vec3 direction = CubeFlight.viewLook(player, partialTicks, player.getViewVector(partialTicks));
			Vector3f look = new Vector3f((float) direction.x, (float) direction.y, (float) direction.z);
			Quaternionf toLook = new Quaternionf().rotationTo(vanillaLook, look);
			// The roll that turns the up of vanilla to the kept up of the screen, about the look.
			Vector3f shown = toLook.transform(vanilla.transform(new Vector3f(UP)));
			Vector3f wanted = CubeFlight.screenUp(player, partialTicks);
			wanted.fma(-wanted.dot(look), look);
			if (wanted.lengthSquared() < 1.0E-8F) {
				return toLook;
			}
			double angle = Math.atan2(new Vector3f(shown).cross(wanted).dot(look), shown.dot(wanted.normalize()));
			// A float half-angle sine rounds to one near a half turn, losing the remaining roll when JOML
			// derives its cosine. Form the correction in double precision before storing the camera quaternion.
			return new Quaternionf(new Quaterniond().rotationAxis(angle + glideRoll, look.x, look.y, look.z)).mul(toLook);
		}
		float[] angles = CubeFlight.anglesIn(air, yRot, xRot);
		return new Quaternionf(air).mul(cubism$view(angles[0], angles[1])).mul(cubism$view(yRot, xRot).conjugate());
	}

	/**
	 * Starts a seam turn when the entity moved to another face region at the place where the face motion puts its
	 * last position. A teleport by command also changes the region, but lands elsewhere, and gets no turn.
	 */
	/** The lights of the camera turn about its up as the view turns over an edge, see {@link SeamRenderer#lightTwist}. */
	@Unique
	private static Quaternionf cubism$lightTwist(Entity entity, Quaternionf view, float partialTicks) {
		SeamLayout layout = SeamLayout.of(entity.level());
		Vec3 position = entity.getPosition(partialTicks);
		int region = layout == null ? -1 : SeamInteraction.regionFace(layout, position.x, position.z);
		return SeamRenderer.lightTwist(layout, region, view.transform(new Vector3f(0.0F, 1.0F, 0.0F)));
	}

	@Unique
	private void cubism$turnAcrossSeam(float partialTicks, float now, Quaternionf airTurn) {
		SeamLayout layout = SeamLayout.of(this.entity.level());
		Vec3 position = this.entity.getPosition(partialTicks);
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, position.x, position.z);
		if (face >= 0 && this.cubism$lastFace >= 0 && face != this.cubism$lastFace && this.entity instanceof LocalPlayer player
			&& player.level() instanceof ClientLevel level) {
			// The chunks of the old face stay in the vanilla store until the server moves the chunk center, a few ticks
			// later. With a large view distance the vanilla view area of the new face reaches into the old region, and
			// vanilla drew the old terrain there unturned, floating in the sky. The center moves before this frame.
			level.getChunkSource().updateViewCenter(SectionPos.blockToSectionCoord(player.getX()), SectionPos.blockToSectionCoord(player.getZ()));
		}
		if (face >= 0 && this.cubism$lastFace >= 0 && face != this.cubism$lastFace) {
			LoadTrace.event(String.format("client: face %d -> %d at %.1f %.1f %.1f", this.cubism$lastFace, face, position.x, position.y, position.z));
			int[] m = layout.motion(this.cubism$lastFace, face);
			Vec3 last = this.cubism$lastPosition;
			Vec3 carried = new Vec3(
				m[0] * last.x + m[1] * last.y + m[2] * last.z + m[9],
				m[3] * last.x + m[4] * last.y + m[5] * last.z + m[10],
				m[6] * last.x + m[7] * last.y + m[8] * last.z + m[11]
			);
			if (carried.distanceToSqr(position) < SEAM_TURN_MAX_JUMP * SEAM_TURN_MAX_JUMP) {
				if (CubeFlight.hasView(this.entity)
					|| ClientConfig.edgeCameraTilt() && !GravityLock.locked(this.entity) && !BarrelRoll.rolling(this.entity)) {
					// The retained gaze and carried look already describe the same camera in the new storage
					// frame. Easing a second face turn here would rotate an otherwise stationary world.
					this.cubism$correction.identity();
					this.cubism$flipTime = now;
					this.cubism$lastFace = face;
					this.cubism$lastPosition = position;
					return;
				}
				Quaternionf motion = SeamRenderer.motionRotation(m);
				// The camera rotation still holds the last frame, with any turn in progress. The correction starts from
				// where the camera turned on to by now at its last rate. From the last frame itself, the view stood still
				// for this frame and then caught up, a visible hitch while the view turns over an edge.
				Quaternionf shown = new Quaternionf(motion).mul(this.cubism$continued(this.rotation, this.cubism$rotationBefore, now));
				float yRot = this.entity.getViewYRot(partialTicks);
				float xRot = this.entity.getViewXRot(partialTicks);
				// The front view of vanilla looks back at the entity, and the last rotation holds that view.
				boolean mirrored = Minecraft.getInstance().options.getCameraType().isMirrored();
				// The camera holds the roll of the Do a Barrel Roll mod, which the crossing keeps. The correction eases only the face turn.
				float roll = BarrelRoll.rolling(this.entity) ? BarrelRoll.roll(this.entity) : 0.0F;
				Quaternionf view = new Quaternionf(airTurn).mul(mirrored ? CubeFlight.rolledView(yRot + 180.0F, -xRot, roll) : CubeFlight.rolledView(yRot, xRot, roll));
				this.cubism$correction.set(shown.mul(view.conjugate()));
				CubeFlight.traceLine(String.format(java.util.Locale.ROOT, "  seam correction=%.2f deg", Math.toDegrees(this.cubism$correction.angle())));
				this.cubism$flipTime = now;
				this.cubism$smoothTicks = roll != 0.0F ? ROLL_SMOOTH_TICKS : SMOOTH_TICKS;
			}
		}
		this.cubism$lastFace = face;
		this.cubism$lastPosition = position;
	}

	/** A rotation of the last frame, turned on to the given time at its rate since the frame before. */
	@Unique
	private Quaternionf cubism$continued(Quaternionf lastRotation, Quaternionf rotationBefore, float now) {
		Quaternionf last = new Quaternionf(lastRotation);
		float span = this.cubism$lastTime - this.cubism$timeBefore;
		float ahead = now - this.cubism$lastTime;
		if (span <= 1.0E-4F || span > 1.0F || ahead <= 0.0F) {
			return last;
		}
		Quaternionf delta = new Quaternionf(lastRotation).mul(new Quaternionf(rotationBefore).conjugate()).normalize();
		// With no turn between the frames, rounding can put |w| just over 1, and JOML then gives a NaN axis. A NaN
		// correction never eases out, and the camera drew nothing until the next crossing.
		if (Math.abs(delta.w) >= 1.0F - 1.0E-6F) {
			return last;
		}
		AxisAngle4f turn = new AxisAngle4f(delta);
		float angle = turn.angle > (float) Math.PI ? turn.angle - 2.0F * (float) Math.PI : turn.angle;
		return new Quaternionf().rotationAxis(angle * Math.min(ahead / span, 3.0F), turn.x, turn.y, turn.z).mul(last);
	}

	@Unique
	private Quaternionf cubism$smoothedCorrection(float now) {
		return this.cubism$smoothed(this.cubism$correction, now);
	}

	@Unique
	private Quaternionf cubism$smoothed(Quaternionf correction, float now) {
		float t = Mth.clamp((now - this.cubism$flipTime) / this.cubism$smoothTicks, 0.0F, 1.0F);
		float eased = t * t * (3.0F - 2.0F * t);
		return new Quaternionf(correction).slerp(new Quaternionf(), eased);
	}

	@Unique
	private boolean cubism$isTurned() {
		Quaternionf q = this.cubism$frameRotation;
		return Math.abs(q.x) > 1.0E-6F || Math.abs(q.y) > 1.0E-6F || Math.abs(q.z) > 1.0E-6F;
	}

	@Inject(method = "setRotation", at = @At("TAIL"))
	private void cubism$applyFrameRotation(float yRot, float xRot, CallbackInfo ci) {
		if (this.cubism$isTurned()) {
			this.rotation.premul(this.cubism$frameRotation).normalize();
			FORWARDS.rotate(this.rotation, this.forwards);
			UP.rotate(this.rotation, this.up);
			LEFT.rotate(this.rotation, this.left);
			this.matrixPropertiesDirty |= 3;
		}
	}

	@Inject(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setPosition(DDD)V", shift = At.Shift.AFTER))
	private void cubism$placeEyeInFrame(float partialTicks, CallbackInfo ci) {
		Vec3 eye = this.cubism$clearEye(partialTicks, this.entity.getPosition(partialTicks));
		this.setPosition(eye.x, eye.y, eye.z);
	}

	/**
	 * Vanilla puts the camera of a rider in a cart of the experimental physics on the place the cart eases through,
	 * with the eye straight up. Over an edge the eye then stood off the up of the curve: the view moved to the side
	 * while the cart moved, and for three ticks of each update of the server for a cart that stood still.
	 */
	@WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setPosition(Lnet/minecraft/world/phys/Vec3;)V"))
	private void cubism$placeCartEyeInFrame(Camera camera, Vec3 position, Operation<Void> original, float partialTicks) {
		original.call(camera, position);
		Vec3 eye = this.cubism$clearEye(partialTicks, position.subtract(0.0, Mth.lerp(partialTicks, this.eyeHeightOld, this.eyeHeight), 0.0));
		this.setPosition(eye.x, eye.y, eye.z);
	}

	@Override
	public Vec3 cubism$eyePosition(float partialTicks) {
		Vec3 feet = this.entity.getPosition(partialTicks);
		if (this.entity.getVehicle() instanceof Minecart cart && cart.getBehavior() instanceof NewMinecartBehavior behavior
			&& behavior.cartHasPosRotLerp()) {
			feet = behavior.getCartLerpPosition(partialTicks).add(cart.getPassengerRidingPosition(this.entity)
				.subtract(cart.position()).subtract(this.entity.getVehicleAttachmentPoint(cart)));
		}
		return this.cubism$clearEye(partialTicks, feet);
	}

	/** Shared placement also serves picks made during a tick, before the next rendered frame. */
	@Unique
	private Vec3 cubism$clearEye(float partialTicks, Vec3 feet) {
		float eyeHeight = Mth.lerp(partialTicks, this.eyeHeightOld, this.eyeHeight);
		Vec3 vanillaEye = feet.add(0.0, eyeHeight, 0.0);
		Quaternionf eyeTurn = CubeFlight.bodyFrame(this.entity, partialTicks);
		if (Math.abs(eyeTurn.x) > 1.0E-6F || Math.abs(eyeTurn.y) > 1.0E-6F || Math.abs(eyeTurn.z) > 1.0E-6F) {
			float halfHeight = this.entity.getBbHeight() / 2.0F;
			Vector3f eye = eyeTurn.transform(new Vector3f(0.0F, eyeHeight - halfHeight, 0.0F));
			Vec3 position = feet;
			Vec3 wantedEye = position.add(eye.x, halfHeight + eye.y, eye.z);
			float now = this.entity.tickCount + partialTicks;
			if (this.cubism$eyeEntity != this.entity || now < this.cubism$eyeReachTime - 1.0F) {
				this.cubism$eyeReach = Double.MAX_VALUE;
				this.cubism$eyeReachTime = now;
				this.cubism$eyeFull = true;
				this.cubism$eyeEntity = this.entity;
			}
			Vec3 clear = wantedEye;
			double reach = clear.distanceTo(vanillaEye);
			if (this.entity.isSpectator()) {
				this.cubism$eyeReach = Double.MAX_VALUE;
			} else {
				clear = SeamCrossing.clearEye(this.entity, vanillaEye, wantedEye);
				reach = clear.distanceTo(vanillaEye);
				// Ease only the release from an obstruction. A free eye follows the physical body, even when its
				// offset changes with gravity, a storage handoff, or an interaction sampling an earlier render time.
				double eased = this.cubism$eyeFull ? Double.MAX_VALUE
					: this.cubism$eyeReach + EYE_EASE_OUT * Math.max(0.0F, now - this.cubism$eyeReachTime);
				this.cubism$eyeReachTime = Math.max(this.cubism$eyeReachTime, now);
				double full = reach;
				if (eased < reach) {
					clear = vanillaEye.add(clear.subtract(vanillaEye).scale(eased / reach));
					reach = eased;
				}
				this.cubism$eyeReach = reach;
				this.cubism$eyeFull = reach >= full - 1.0E-4 && clear.distanceToSqr(wantedEye) < 1.0E-8;
			}
			Vec3 wanted = position.add(eye.x, halfHeight + eye.y, eye.z);
			CubeFlight.traceLine(String.format(java.util.Locale.ROOT,
				"  frame=%.3f wanted=%.3f %.3f %.3f shown=%.3f %.3f %.3f reach=%.3f of %.3f fwd=%.3f %.3f %.3f up=%.3f %.3f %.3f",
				now, wanted.x, wanted.y, wanted.z, clear.x, clear.y, clear.z, reach, wanted.distanceTo(vanillaEye),
				this.forwards.x, this.forwards.y, this.forwards.z, this.up.x, this.up.y, this.up.z));
			return clear;
		}
		this.cubism$eyeReach = Double.MAX_VALUE;
		return vanillaEye;
	}
}
