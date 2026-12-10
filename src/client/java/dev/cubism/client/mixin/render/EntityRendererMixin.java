package dev.cubism.client.mixin.render;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cubism.client.CrossingCarts;
import dev.cubism.client.SeamClient;
import dev.cubism.client.render.FaceLightmaps;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 靠近对角线的实体可能站在其楔形之外、属于相邻面的空间中。它自己区域的存储在那里没有光照，
 * 因此该实体在跨越之前看起来是暗的。光照取自该方块的所有者。
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin<T extends Entity> {
	@Shadow
	protected abstract int getBlockLightLevel(T entity, BlockPos pos);

	@Shadow
	protected abstract int getSkyLightLevel(T entity, BlockPos pos);

	@ModifyReturnValue(method = "getPackedLightCoords", at = @At("RETURN"))
	private int cubism$lightFromOwner(int lightCoords, T entity, float partialTickTime) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return lightCoords;
		}
		BlockPos pos = BlockPos.containing(entity.getLightProbePosition(partialTickTime));
		int[] owner = new int[3];
		if (!layout.inRegion(pos.getX(), pos.getZ()) || layout.insideWedge(pos.getX(), pos.getY(), pos.getZ())
			|| !layout.ownerStorage(pos.getX(), pos.getY(), pos.getZ(), owner)) {
			return lightCoords;
		}
		BlockPos ownerPos = new BlockPos(owner[0], owner[1], owner[2]);
		return LightCoordsUtil.pack(this.getBlockLightLevel(entity, ownerPos), this.getSkyLightLevel(entity, ownerPos));
	}

	/** 参见 {@link CrossingCarts#curveOffset}。原版绘制矿车及其乘客时会按乘客偏移进行平移。 */
	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void cubism$hangCartOnCurve(T entity, EntityRenderState state, float partialTicks, CallbackInfo ci) {
		Vec3 offset = CrossingCarts.curveOffset(entity, partialTicks);
		if (offset != null) {
			state.passengerOffset = state.passengerOffset == null ? offset : state.passengerOffset.add(offset);
		}
	}

	/** 实体使用其所在面的光照贴图，参见 {@link FaceLightmaps#tag}。 */
	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void cubism$faceLight(T entity, EntityRenderState state, float partialTicks, CallbackInfo ci) {
		state.lightCoords = FaceLightmaps.tag(state.lightCoords, entity.getX(), entity.getY() + entity.getBbHeight() / 2.0, entity.getZ());
	}
}
