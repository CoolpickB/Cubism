package dev.cubism.client.mixin.render;

import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.cubism.client.SectionLightAccess;
import dev.cubism.client.render.FaceLightmaps;
import net.minecraft.core.BlockPos;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * 原版地形与实体一样，从各面的光照贴图中读取光照。标记在写入顶点时加入：方块模型光照器
 * 在此之前加入发光亮度，并且它只保留光照位。
 */
@Mixin(BufferBuilder.class)
public abstract class BufferBuilderMixin implements SectionLightAccess {
	@Unique private @Nullable BlockPos cubism$sectionOrigin;

	@Override
	public void cubism$setSectionOrigin(@Nullable BlockPos origin) {
		this.cubism$sectionOrigin = origin;
	}

	@ModifyVariable(method = "addVertex(FFFIFFIIFFF)V", at = @At("HEAD"), argsOnly = true, ordinal = 2)
	private int cubism$tagFaceLight(
		int lightCoords, float x, float y, float z, int color, float u, float v, int overlayCoords, int originalLight, float nx, float ny, float nz
	) {
		BlockPos origin = this.cubism$sectionOrigin;
		return origin == null ? lightCoords : FaceLightmaps.tagTerrain(lightCoords, origin.getX() + x, origin.getY() + y, origin.getZ() + z);
	}
}
