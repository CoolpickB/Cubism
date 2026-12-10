package dev.cubism.worldgen.structure;

import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jspecify.annotations.Nullable;

/**
 * 结构起点可以写入的存储部分。经棱折叠而来的起点只写入折叠所填充的条带，以免棱外平坦平面上的方块在其起始面的那一侧
 * 再被写入一次。
 */
public interface StartClip {
	@Nullable BoundingBox cubism$clip();

	void cubism$setClip(@Nullable BoundingBox clip);
}
