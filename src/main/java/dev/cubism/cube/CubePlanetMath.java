package dev.cubism.cube;

public final class CubePlanetMath {
	/** Pocket Edition：宽 112 个方块，约为旧版 Pocket Edition 中 256×256 方块世界的表面积。 */
	public static final int MIN_DIAMETER_CHUNKS = 7;
	/** Tiny，地表之下拥有完整原版地壳的最小立方体。 */
	public static final int TINY_DIAMETER_CHUNKS = 24;
	/** 宽约 1,000,000 个方块。此时六个面的存储延伸到 X 5.5M，位于世界限制之内，且避开 {@code SeamLayout.SPACE_X}。 */
	public static final int MAX_DIAMETER_CHUNKS = 62500;
	public static final int TOP_SURFACE_Y = 64;
	/** 默认存储列中能容纳的最深地壳，与原版一样，从地表 64 到底部 -64。 */
	public static final int CRUST_THICKNESS = 128;
	public static final int COLUMN_MIN_Y = -64;
	/**
	 * 比 {@link #CRUST_THICKNESS} 更深的核心会以这么多方块为步长降低列的底部。每一步都有自己的维度类型，
	 * 见 {@code CubismMod#cubeOverworldType}。
	 */
	public static final int COLUMN_STEP = 64;
	/** 自定义界面能将基岩核心设置到的最深位置。每个区块都会将其地壳一直生成到这里。 */
	public static final int MAX_CRUST_DEPTH = 512;
	/** 原版中深板岩顶部和基岩地面在海平面以下的深度。 */
	public static final int DEFAULT_DEEPSLATE_DEPTH = 64;
	public static final int DEFAULT_CORE_DEPTH = 128;
	/**
	 * 立方体维度最顶层方块之上的存储 Y（min_y -64，高度 384）。太空从其之上开始。它高出地表 256 个方块，与原版
	 * 一样，因此地形有原版山脉的空间（#34）。
	 */
	public static final int BUILD_TOP_Y = 320;

	private CubePlanetMath() {}

	public static int getRadiusBlocks(int diameterChunks) {
		return Math.max(MIN_DIAMETER_CHUNKS, diameterChunks) * 8;
	}

	public static int getCenterY(int diameterChunks) {
		return TOP_SURFACE_Y - getRadiusBlocks(diameterChunks);
	}

	/**
	 * 某个核心深度对应的列底部的存储 Y。地形噪声在每个区块中对整列运行，因此列只延伸到核心所需的深度。
	 */
	public static int columnMinY(int coreDepth) {
		int extra = coreDepth - CRUST_THICKNESS;
		return extra <= 0 ? COLUMN_MIN_Y : COLUMN_MIN_Y - COLUMN_STEP * Math.ceilDiv(extra, COLUMN_STEP);
	}

	/** 位于 {@code coreDepth} 个方块地壳之下的基岩核心的半径。 */
	public static int getInnerBedrockRadius(int diameterChunks, int coreDepth) {
		int r = getRadiusBlocks(diameterChunks);
		return Math.max(1, r - coreDepth);
	}

	/**
	 * 在所有布局中都保持原版高度的地表下深度：河床、湖泊和浅海都位于其中。在那里拉伸会使深石层中的河流像峡谷一样深。
	 * 薄石层保留其自身的一半，使其余部分仍保持下方原版的石头高度。
	 */
	private static final float KEPT_DEPTH = 16.0F;

	private static float keptDepth(int deepslateDepth) {
		return Math.min(KEPT_DEPTH, deepslateDepth / 2.0F);
	}

	/**
	 * 某地壳深度对应的原版地表下深度。原版在其基岩地面之上有 64 个方块的石头和 64 个方块的深板岩。在保留深度之下，
	 * 每一层带在这里被拉伸到其自身的深度，因此默认值保持原版高度。在地壳之下，深度按一个方块对一个方块继续。
	 */
	public static float vanillaDepth(float depth, int deepslateDepth, int coreDepth) {
		float kept = keptDepth(deepslateDepth);
		if (depth <= kept) {
			return depth;
		}
		if (depth <= deepslateDepth) {
			return kept + (depth - kept) * (64.0F - kept) / (deepslateDepth - kept);
		}
		if (depth <= coreDepth) {
			return 64.0F + (depth - deepslateDepth) * 64.0F / (coreDepth - deepslateDepth);
		}
		return 128.0F + depth - coreDepth;
	}

	/** 某个原版地表下深度对应的地壳深度，是 {@link #vanillaDepth} 的逆运算。 */
	public static float crustDepth(float vanillaDepth, int deepslateDepth, int coreDepth) {
		float kept = keptDepth(deepslateDepth);
		if (vanillaDepth <= kept) {
			return vanillaDepth;
		}
		if (vanillaDepth <= 64.0F) {
			return kept + (vanillaDepth - kept) * (deepslateDepth - kept) / (64.0F - kept);
		}
		if (vanillaDepth <= 128.0F) {
			return deepslateDepth + (vanillaDepth - 64.0F) * (coreDepth - deepslateDepth) / 64.0F;
		}
		return coreDepth + vanillaDepth - 128.0F;
	}

	public static final int MIN_EDGE_ROUNDING = 2;
	public static final int MAX_EDGE_ROUNDING = 96;
	public static final int DEFAULT_EDGE_ROUNDING = 16;

	/**
	 * 到半尺寸为 {@code r}、棱和角以 {@code rounding} 圆化的立方体的有符号距离。
	 * 内部为负值。以此距离作为地形高度时，等高线是圆角盒子，因此棱附近的地形会弯过棱。切比雪夫距离会产生方形
	 * 等高线，其上的地形会越过棱，在下一个面的天空中形成一块平坦的台面。
	 */
	public static double roundedCubeDistance(double dx, double dy, double dz, double r, int rounding) {
		double core = r - rounding;
		double qx = Math.abs(dx) - core;
		double qy = Math.abs(dy) - core;
		double qz = Math.abs(dz) - core;
		double ox = Math.max(qx, 0.0);
		double oy = Math.max(qy, 0.0);
		double oz = Math.max(qz, 0.0);
		return Math.sqrt(ox * ox + oy * oy + oz * oz) + Math.min(Math.max(qx, Math.max(qy, qz)), 0.0) - rounding;
	}

	/**
	 * 将 {@link #roundedCubeDistance} 的圆角立方体表面上的最近点写入 {@code out}。比圆化半径更深的点沿其面轴直接
	 * 向外映射，因此一个面列中的各点共享同一个表面点，就像原版的列一样。在该深度，映射会在两个面之间的对角线处跳变。
	 */
	public static void roundedCubeSurfacePoint(double dx, double dy, double dz, double r, int rounding, double[] out) {
		double core = r - rounding;
		double cx = Math.clamp(dx, -core, core);
		double cy = Math.clamp(dy, -core, core);
		double cz = Math.clamp(dz, -core, core);
		double ex = dx - cx;
		double ey = dy - cy;
		double ez = dz - cz;
		double length = Math.sqrt(ex * ex + ey * ey + ez * ez);
		if (length > 1.0e-6) {
			double scale = rounding / length;
			out[0] = cx + ex * scale;
			out[1] = cy + ey * scale;
			out[2] = cz + ez * scale;
			return;
		}
		out[0] = dx;
		out[1] = dy;
		out[2] = dz;
		double ax = Math.abs(dx);
		double ay = Math.abs(dy);
		double az = Math.abs(dz);
		if (ay >= ax && ay >= az) {
			out[1] = Math.copySign(r, dy);
		} else if (ax >= az) {
			out[0] = Math.copySign(r, dx);
		} else {
			out[2] = Math.copySign(r, dz);
		}
	}
}
