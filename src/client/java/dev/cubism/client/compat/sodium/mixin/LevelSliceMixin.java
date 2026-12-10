package dev.cubism.client.compat.sodium.mixin;

import dev.cubism.client.SeamClient;
import dev.cubism.client.render.CubeShade;
import dev.cubism.client.compat.sodium.ShadeSlice;
import dev.cubism.seam.SeamStates;
import dev.cubism.cube.SeamLayout;
import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Sodium 的网格生成器通过其关卡切片读取方块和光照。接缝旁的区段像原版网格生成器那样读取
 * 相邻面的方块，参见 {@code RenderSectionRegionMixin}，并按方块各面相对表面的方向为圆角棱上
 * 方块的各个面着色，参见 {@link CubeShade}。
 */
@Mixin(value = LevelSlice.class, remap = false)
public abstract class LevelSliceMixin implements ShadeSlice {
	@Shadow private ClientLevel level;

	@Unique private final BlockPos.MutableBlockPos cubism$shadePos = new BlockPos.MutableBlockPos();
	@Unique private boolean cubism$shadeSet;
	@Unique private @Nullable CardinalLighting cubism$shade;

	@Override
	public void cubism$setShadePos(int x, int y, int z) {
		this.cubism$shadePos.set(x, y, z);
		this.cubism$shadeSet = true;
		this.cubism$shade = null;
	}

	@Inject(method = "cardinalLighting", at = @At("HEAD"), cancellable = true)
	private void cubism$shadeOverEdge(CallbackInfoReturnable<CardinalLighting> cir) {
		if (this.cubism$shadeSet && SeamClient.layout != null) {
			if (this.cubism$shade == null) {
				this.cubism$shade = CubeShade.at(this.level.cardinalLighting(), this.cubism$shadePos);
			}
			cir.setReturnValue(this.cubism$shade);
		}
	}

	@Inject(method = "getBlockState(III)Lnet/minecraft/world/level/block/state/BlockState;", at = @At("HEAD"), cancellable = true)
	private void cubism$readBlockAcrossSeam(int x, int y, int z, CallbackInfoReturnable<BlockState> cir) {
		BlockPos owner = cubism$ownerPos(x, y, z);
		if (owner != null) {
			cir.setReturnValue(SeamStates.meshStateAcross(SeamClient.layout, this.level, owner, x, y, z));
		}
	}

	@Inject(method = "getBrightness", at = @At("HEAD"), cancellable = true)
	private void cubism$readLightAcrossSeam(LightLayer layer, BlockPos pos, CallbackInfoReturnable<Integer> cir) {
		BlockPos owner = cubism$ownerPos(pos.getX(), pos.getY(), pos.getZ());
		if (owner != null) {
			cir.setReturnValue(this.level.getLightEngine().getLayerListener(layer).getLightValue(owner));
		}
	}

	@Inject(method = "getRawBrightness", at = @At("HEAD"), cancellable = true)
	private void cubism$readRawLightAcrossSeam(BlockPos pos, int darkening, CallbackInfoReturnable<Integer> cir) {
		BlockPos owner = cubism$ownerPos(pos.getX(), pos.getY(), pos.getZ());
		if (owner != null) {
			cir.setReturnValue(this.level.getLightEngine().getRawBrightness(owner, darkening));
		}
	}

	/** 真实方块的位置；当该位置位于其楔形内部或不在任何区域中时为 null。 */
	@Unique
	private static @Nullable BlockPos cubism$ownerPos(int x, int y, int z) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || layout.insideWedge(x, y, z)) {
			return null;
		}
		int[] owner = new int[3];
		return layout.ownerStorage(x, y, z, owner) ? new BlockPos(owner[0], owner[1], owner[2]) : null;
	}
}
