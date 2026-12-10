package dev.cubism.client.mixin.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.client.SeamClient;
import dev.cubism.client.SectionLightAccess;
import dev.cubism.cube.SeamLayout;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 区段只绘制其楔形内的方块。楔形外的方块属于另一个面，由该面自行绘制；而那里残留的地物方块，
 * 例如长过对角线的树冠，会漂浮在本面的天空中。
 */
@Mixin(SectionCompiler.class)
public abstract class SectionCompilerMixin {
	/** 该工作线程正在编译的区段。其缓冲区在 compile 的 lambda 中创建，而 lambda 无法读取它。 */
	@Unique private static final ThreadLocal<SectionPos> cubism$compiling = new ThreadLocal<>();

	@Inject(method = "compile", at = @At("HEAD"))
	private void cubism$beginSection(
		SectionPos sectionPos, RenderSectionRegion region, VertexSorting vertexSorting, SectionBufferBuilderPack builders, CallbackInfoReturnable<?> cir
	) {
		cubism$compiling.set(SeamClient.layout != null && !SeamClient.SODIUM ? sectionPos : null);
	}

	@Inject(method = "getOrBeginLayer", at = @At("RETURN"))
	private void cubism$tagFaceLight(CallbackInfoReturnable<BufferBuilder> cir) {
		SectionPos section = cubism$compiling.get();
		((SectionLightAccess) cir.getReturnValue()).cubism$setSectionOrigin(section == null ? null : section.origin());
	}

	@WrapOperation(
		method = "compile",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/chunk/RenderSectionRegion;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"
		)
	)
	private BlockState cubism$skipOutsideWedge(RenderSectionRegion region, BlockPos pos, Operation<BlockState> original) {
		SeamLayout layout = SeamClient.layout;
		if (layout != null && !layout.drawsBlock(pos.getX(), pos.getY(), pos.getZ())) {
			return Blocks.AIR.defaultBlockState();
		}
		return original.call(region, pos);
	}
}
