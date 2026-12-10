package dev.cubism.client.mixin.player;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cubism.client.CubeFlight;
import dev.cubism.seam.SeamInteraction;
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
 * 本地玩家的镜头在棱附近显示 {@link CubeFlight} 的空中坐标系，无论飞行还是在地面上。模型原先在面坐标系中直立，
 * 因此在棱附近相对视角倾斜，并在越过棱时从一个面的坐标系跳到下一个面的坐标系。现在模型立于空中坐标系中，
 * 该坐标系随地表转动，在棱处没有跳变。姿态的角度在空中坐标系中取得，模型在飞行时绕其中心、在地面上绕其脚
 * 转入该坐标系。
 */
@Mixin(AvatarRenderer.class)
public abstract class AvatarRendererMixin {
	/** 在棱附近显示本地玩家的每个渲染状态的视图坐标系。仅限渲染线程。 */
	@Unique
	private static final Map<AvatarRenderState, Pose> AIR = new WeakHashMap<>();

	/** 模型所立的坐标系，以及身体处于飞行状态的程度，后者把转动支点置于中心。 */
	@Unique
	private record Pose(Quaternionf frame, float flight) {}

	@Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V", at = @At("TAIL"))
	private void cubism$poseInAirFrame(Avatar entity, AvatarRenderState state, float partialTicks, CallbackInfo ci) {
		if (!(entity instanceof LocalPlayer player)) {
			return;
		}
		Quaternionf air = CubeFlight.viewFrame(player, partialTicks);
		if (Math.abs(air.x) < 1.0E-6F && Math.abs(air.y) < 1.0E-6F && Math.abs(air.z) < 1.0E-6F) {
			AIR.remove(state);
			return;
		}
		// 在太空中身体漂浮，其碰撞箱在立方体坐标系中保持直立，而视图坐标系随
		// 行星转动，因此它像飞行时一样绕其中心转动，否则脚会摆出碰撞箱之外。
		SeamLayout layout = SeamLayout.of(player.level());
		boolean floating = layout != null && SeamInteraction.regionFace(layout, player.getX(), player.getZ()) == SeamLayout.SPACE;
		AIR.put(state, new Pose(air, floating ? 1.0F : CubeFlight.flightWeight(partialTicks)));
		Vec3 seat = CubeFlight.seatShift(player, partialTicks);
		if (seat != null) {
			state.passengerOffset = state.passengerOffset == null ? seat : state.passengerOffset.add(seat);
		}
		float headRot = Mth.rotLerp(partialTicks, entity.yHeadRotO, entity.yHeadRot);
		// 本帧的视线方向。头部偏航角晚一刻跟随它，而在倾斜坐标系中接近正下方时，视线的微小转动
		// 会让偏航角转动很多，因此滞后的偏航角配上本帧的俯仰角会让模型抖动。
		float[] head = CubeFlight.anglesIn(air, player.getViewYRot(partialTicks), player.getViewXRot(partialTicks));
		// 身体保持相对头部的偏航角。若把身体自身的方向转入空中坐标系，它会偏离
		// 视线，因为面的水平面不是空中坐标系的水平面。滑翔时，原版会把身体
		// 转向面坐标系中的水平飞行方向，在棱旁边这会背离视线，并且
		// 越过棱后身体要花几秒才转回来。滑翔的倾侧已经体现了飞行，因此在那里
		// 身体跟随头部。
		float bodyRot = state.isFallFlying ? head[0] : head[0] + Mth.wrapDegrees(state.bodyRot - headRot);
		state.bodyRot = bodyRot;
		state.yRot = Mth.wrapDegrees(head[0] - bodyRot);
		state.xRot = head[1];
		// 滑翔的倾侧在空中坐标系的水平面上比较飞行方向和视线方向。
		Quaternionf toAir = new Quaternionf(air).conjugate();
		Vec3 look = cubism$turn(toAir, entity.getViewVector(partialTicks));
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
		Pose pose = AIR.get(state);
		if (pose == null) {
			return;
		}
		// 姿态已经缩放，因此中心以模型单位表示。飞行时身体绕其中心转动。在
		// 地面上则绕脚转动，脚踩在地表上。
		float center = state.boundingBoxHeight / 2.0F / entityScale;
		poseStack.rotateAround(pose.frame(), 0.0F, center * pose.flight(), 0.0F);
	}

	@Unique
	private static Vec3 cubism$turn(Quaternionf q, Vec3 v) {
		Vector3f turned = q.transform(new Vector3f((float) v.x, (float) v.y, (float) v.z));
		return new Vec3(turned.x, turned.y, turned.z);
	}
}
