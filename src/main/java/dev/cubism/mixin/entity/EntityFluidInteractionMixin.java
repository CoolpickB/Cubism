package dev.cubism.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.cube.SeamLayout;
import net.minecraft.world.entity.EntityFluidInteraction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 当实体下方没有任何区段含有流体时，原版会跳过流体检测。在楔形之外，区段只有被清空的空气，
 * 但流体读取会越过接缝。只要包围盒伸出楔形，就会运行该检测。
 * <p>
 * 在服务端，原版检测通过 {@code getChunk(..., false)} 请求每个区块，当区块仍在加载或生成时，它会在服务端线程上等待。
 * 原版从不会在实体旁遇到这样的区块，但立方体维度会：一次服务端性能分析显示 7% 的刻时间花在这种等待上（issue #38）。
 * 于是越过接缝的检测会通过加载来读取区块。现在尚未就绪的区块会跳过检测，就像原版中不存在的区块一样。
 */
@Mixin(EntityFluidInteraction.class)
public abstract class EntityFluidInteractionMixin {
	@WrapOperation(
		method = "update",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/EntityFluidInteraction;hasFluidAndLoaded(Lnet/minecraft/world/level/Level;IIIIII)Z")
	)
	private boolean cubism$fluidAcrossSeam(Level level, int x0, int y0, int z0, int x1, int y1, int z1, Operation<Boolean> original) {
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null) {
			return original.call(level, x0, y0, z0, x1, y1, z1);
		}
		if (!level.isClientSide() && !cubism$chunksReady(level, x0, z0, x1, z1)) {
			return false;
		}
		if (original.call(level, x0, y0, z0, x1, y1, z1)) {
			return true;
		}
		// 楔形是凸的，因此当包围盒的所有角都在楔形内时，包围盒就在楔形内。
		for (int x : new int[] {x0, x1}) {
			for (int y : new int[] {y0, y1}) {
				for (int z : new int[] {z0, z1}) {
					if (!layout.insideWedge(x, y, z)) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static boolean cubism$chunksReady(Level level, int x0, int z0, int x1, int z1) {
		for (int chunkZ = SectionPos.blockToSectionCoord(z0); chunkZ <= SectionPos.blockToSectionCoord(z1); chunkZ++) {
			for (int chunkX = SectionPos.blockToSectionCoord(x0); chunkX <= SectionPos.blockToSectionCoord(x1); chunkX++) {
				if (level.getChunkSource().getChunkNow(chunkX, chunkZ) == null) {
					return false;
				}
			}
		}
		return true;
	}
}
