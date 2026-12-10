package dev.cubism.client.mixin.render;

import dev.cubism.client.SeamClient;
import dev.cubism.seam.SeamStates;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 接缝旁的区段会依据相邻面的方块生成网格。在楔形之外，面区域只保存被清除的空气和残留的地物方块，
 * 因此那里的方块和光照改为从所有者面读取。否则，楔形阶梯会显示被暗淡的已清除空气照亮的石头侧面。
 * 方块通过 {@link SeamStates} 转入本面的坐标系。
 */
@Mixin(RenderSectionRegion.class)
public abstract class RenderSectionRegionMixin implements BlockAndTintGetter {
	@Shadow @Final private ClientLevel level;
	@Shadow @Final private LevelLightEngine lightEngine;

	@Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
	private void cubism$readBlockAcrossSeam(BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
		BlockPos owner = cubism$ownerPos(pos);
		if (owner != null) {
			cir.setReturnValue(SeamStates.meshStateAcross(SeamClient.layout, this.level, owner, pos.getX(), pos.getY(), pos.getZ()));
		}
	}

	@Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
	private void cubism$readFluidAcrossSeam(BlockPos pos, CallbackInfoReturnable<FluidState> cir) {
		BlockPos owner = cubism$ownerPos(pos);
		if (owner != null) {
			cir.setReturnValue(SeamStates.meshStateAcross(SeamClient.layout, this.level, owner, pos.getX(), pos.getY(), pos.getZ()).getFluidState());
		}
	}

	@Override
	public int getBrightness(LightLayer layer, BlockPos pos) {
		BlockPos owner = cubism$ownerPos(pos);
		return this.lightEngine.getLayerListener(layer).getLightValue(owner != null ? owner : pos);
	}

	@Override
	public int getRawBrightness(BlockPos pos, int darkening) {
		BlockPos owner = cubism$ownerPos(pos);
		return this.lightEngine.getRawBrightness(owner != null ? owner : pos, darkening);
	}

	/** 真实方块的位置；若该位置在其楔形之内或不在任何区域中，则为 null。 */
	@Unique
	private static @Nullable BlockPos cubism$ownerPos(BlockPos pos) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || layout.insideWedge(pos.getX(), pos.getY(), pos.getZ())) {
			return null;
		}
		int[] owner = new int[3];
		return layout.ownerStorage(pos.getX(), pos.getY(), pos.getZ(), owner) ? new BlockPos(owner[0], owner[1], owner[2]) : null;
	}
}
