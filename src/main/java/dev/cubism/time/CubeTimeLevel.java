package dev.cubism.time;

import org.jspecify.annotations.Nullable;

/** 为 {@link CubeTime} 添加到 {@link net.minecraft.world.level.Level} 上。 */
public interface CubeTimeLevel {
	/** 除立方体外的任何 level 中均为 null。 */
	CubeTime.@Nullable State cubism$cubeTime();

	void cubism$setCubeTime(CubeTime.State state);

	int cubism$skyDarken();

	void cubism$setSkyDarken(int skyDarken);
}
