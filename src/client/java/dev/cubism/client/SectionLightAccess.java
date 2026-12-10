package dev.cubism.client;

import net.minecraft.core.BlockPos;
import org.jspecify.annotations.Nullable;

/**
 * 原版区段编译器的缓冲区。设置其区段的原点后，它会用面以及朝向各对角线的权重来标记每个顶点的光照，
 * 参见 {@code FaceLightmaps#tagTerrain}。
 */
public interface SectionLightAccess {
	void cubism$setSectionOrigin(@Nullable BlockPos origin);
}
