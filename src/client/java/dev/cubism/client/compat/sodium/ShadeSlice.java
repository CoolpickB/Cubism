package dev.cubism.client.compat.sodium;

/** 由 Sodium 的切片实现。 */
public interface ShadeSlice {
	/** 设置网格生成器即将渲染的方块，其各个面的明暗取决于该方块。 */
	void cubism$setShadePos(int x, int y, int z);
}
