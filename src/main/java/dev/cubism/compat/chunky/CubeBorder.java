package dev.cubism.compat.chunky;

import dev.cubism.cube.SeamLayout;
import org.popcraft.chunky.platform.Border;
import org.popcraft.chunky.platform.util.Vector2;
import org.popcraft.chunky.shape.ShapeType;

/**
 * Chunky 为立方体世界读取的边界：存储中沿 +X 排列的六个面区域构成的矩形。Chunky 会将选区对齐到区块中心，
 * 因此它还会在两侧多取矩形外的一行区块。这些区块不接触任何面区域，生成为空，见 {@link SeamLayout#emptyChunk}。
 */
public record CubeBorder(SeamLayout layout) implements Border {
	@Override
	public Vector2 getCenter() {
		return Vector2.of(this.layout.offsetX(0) - this.layout.spacing / 2.0 + this.getRadiusX(), 0.0);
	}

	@Override
	public double getRadiusX() {
		return SeamLayout.FACES.length * this.layout.spacing / 2.0;
	}

	@Override
	public double getRadiusZ() {
		return this.layout.spacing / 2.0;
	}

	@Override
	public String getShape() {
		return ShapeType.RECTANGLE;
	}
}
