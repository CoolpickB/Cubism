package dev.cubism.client.mixin.player;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cubism.client.CubeFlight;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * The local avatar stands on its supporting ground, while its head follows the precise interpolated gaze.
 * Airborne flight frames turn about the collision center. The camera's separate analytic eye reference must not
 * lean a grounded model or carry a storage-yaw offset into a different model frame.
 */
@Mixin(AvatarRenderer.class)
public abstract class AvatarRendererMixin {
	/** The flight frame of each render state that shows the local player. Render thread only. */
	@Unique
	private static final Map<AvatarRenderState, Quaternionf> AIR = new WeakHashMap<>();

	@Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V", at = @At("TAIL"))
	private void cubism$poseInAirFrame(Avatar entity, AvatarRenderState state, float partialTicks, CallbackInfo ci) {
		AIR.remove(state);
		if (!(entity instanceof LocalPlayer player) || SeamLayout.of(entity.level()) == null) {
			return;
		}
		Quaternionf air = CubeFlight.modelFrame(player, partialTicks);
		if (Math.abs(air.x) > 1.0E-6F || Math.abs(air.y) > 1.0E-6F || Math.abs(air.z) > 1.0E-6F) {
			AIR.put(state, air);
		}
		Quaternionf toAir = new Quaternionf(air).conjugate();
		Vec3 look = cubism$turn(toAir, CubeFlight.viewLook(player, partialTicks, entity.getViewVector(partialTicks)));
		Vector3f body = toAir.transform(CubeFlight.look(state.bodyRot, 0.0F));
		float headRot = look.horizontalDistanceSqr() > 1.0E-10
			? (float) Math.toDegrees(Math.atan2(-look.x, look.z)) : state.bodyRot;
		float bodyRot = state.isFallFlying || body.x * body.x + body.z * body.z < 1.0E-10F ? headRot
			: (float) Math.toDegrees(Math.atan2(-body.x, body.z));
		// Keep vanilla's torso lag and walking heading, but turn a quick mouse reversal before twisting the neck.
		bodyRot = headRot - Mth.clamp(Mth.wrapDegrees(headRot - bodyRot), -85.0F, 85.0F);
		state.bodyRot = bodyRot;
		state.yRot = Mth.wrapDegrees(headRot - bodyRot);
		state.xRot = (float) Math.toDegrees(Math.atan2(-look.y, look.horizontalDistance()));
		if (state.isUpsideDown) {
			state.yRot = -state.yRot;
			state.xRot = -state.xRot;
		}
		// Glide banking compares two directions expressed in the same model frame.
		Vec3 movement = cubism$turn(toAir, player.avatarState().deltaMovementOnPreviousTick().lerp(entity.getDeltaMovement(), partialTicks));
		if (movement.horizontalDistanceSqr() > 1.0E-5F && look.horizontalDistanceSqr() > 1.0E-5F) {
			double dot = movement.horizontal().normalize().dot(look.horizontal().normalize());
			double sign = movement.x * look.z - movement.z * look.x;
			state.shouldApplyFlyingYRot = true;
			state.flyingYRot = (float) (Math.signum(sign) * Math.acos(Math.min(1.0, Math.abs(dot))));
		} else {
			state.shouldApplyFlyingYRot = false;
			state.flyingYRot = 0.0F;
		}
	}

	@Inject(method = "setupRotations(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;FF)V", at = @At("HEAD"))
	private void cubism$turnIntoAirFrame(AvatarRenderState state, PoseStack poseStack, float bodyRot, float entityScale, CallbackInfo ci) {
		Quaternionf frame = AIR.get(state);
		if (frame == null) {
			return;
		}
		// The pose is already scaled, so the collision body's center is expressed in model units.
		float center = state.boundingBoxHeight / 2.0F / entityScale;
		poseStack.rotateAround(frame, 0.0F, center, 0.0F);
	}

	@Unique
	private static Vec3 cubism$turn(Quaternionf q, Vec3 v) {
		Vector3f turned = q.transform(new Vector3f((float) v.x, (float) v.y, (float) v.z));
		return new Vec3(turned.x, turned.y, turned.z);
	}
}
