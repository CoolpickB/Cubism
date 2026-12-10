package dev.cubism.client.mixin.render;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cubism.client.CubeFlight;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * 靠近棱时，本地玩家的模型站在其视图坐标系中（参见 {@code AvatarRendererMixin}），而其下方的坐骑
 * 曾在面坐标系中直立，因此骑手会从水平的马上倾斜出去。坐骑围绕其脚部转入同一坐标系，
 * {@link CubeFlight#seatShift} 让骑手和相机随马鞍一起移动。
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin {
	/** 每个在棱附近显示本地玩家坐骑的渲染状态所对应的视图坐标系。仅限渲染线程。 */
	@Unique
	private static final Map<LivingEntityRenderState, Quaternionf> MOUNT = new WeakHashMap<>();

	@Inject(method = "extractRenderState(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;F)V", at = @At("TAIL"))
	private void cubism$mountInViewFrame(LivingEntity entity, LivingEntityRenderState state, float partialTicks, CallbackInfo ci) {
		LocalPlayer player = Minecraft.getInstance().player;
		Quaternionf frame = player != null && player.getVehicle() == entity ? CubeFlight.viewFrame(player, partialTicks) : null;
		if (frame == null || CubeFlight.isIdentity(frame)) {
			MOUNT.remove(state);
			return;
		}
		MOUNT.put(state, frame);
		// 身体的偏航角在该坐标系中取得，使坐骑朝向与骑手相同。
		state.bodyRot = CubeFlight.anglesIn(frame, state.bodyRot, 0.0F)[0];
	}

	@Inject(method = "setupRotations", at = @At("HEAD"))
	private void cubism$turnMount(LivingEntityRenderState state, PoseStack poseStack, float bodyRot, float entityScale, CallbackInfo ci) {
		Quaternionf frame = MOUNT.get(state);
		if (frame != null) {
			poseStack.rotateAround(frame, 0.0F, 0.0F, 0.0F);
		}
	}
}
