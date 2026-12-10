package dev.cubism.client.render;

import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import dev.cubism.client.SeamClient;
import dev.cubism.worldgen.PlanetMap;
import dev.cubism.cube.SeamLayout;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;

/**
 * 从太空看到的立方体，是一个粗糙的网格，用于细节层级什么都不绘制的地方，以及没有细节层级的游戏。高度和颜色来自
 * 服务端（{@link PlanetMap}）。柱体立在方块所在的平坦面上，各面像方块一样在对角线处相接。
 */
public final class PlanetView {
	/**
	 * 在天空阶段中绘制，位于太阳和月亮之后。在棱附近，一个面的柱体会挡在另一个面的前方，
	 * 因此网格会测试并写入深度，写在深度范围远端的一条窄带中，位于所有地形之后。
	 */
	static final RenderPipeline PIPELINE = RenderPipelines.register(planet(GpuFormat.RGBA8_UNORM, ""));
	/**
	 * 在网格之后、在相同的三角形上绘制，用于恢复开阔天空的深度。Voxy、云和光影包读取该深度来寻找天空，
	 * 而对它们来说行星就是天空。
	 */
	static final RenderPipeline CLEAR_DEPTH = RenderPipelines.register(clearDepth(GpuFormat.RGBA8_UNORM, ""));
	/** 用于光影包颜色缓冲的管线，其格式由光影包指定。 */
	private static final Map<GpuFormat, RenderPipeline[]> PACK_PIPELINES = new HashMap<>();

	private static RenderPipeline planet(GpuFormat format, String suffix) {
		return RenderPipeline.builder(RenderPipelines.MATRICES_FOG_SNIPPET)
			.withLocation(Identifier.fromNamespaceAndPath("cubism", "pipeline/planet" + suffix))
			.withVertexShader(Identifier.fromNamespaceAndPath("cubism", "core/planet"))
			.withFragmentShader(Identifier.fromNamespaceAndPath("cubism", "core/planet"))
			.withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withColorTargetState(new ColorTargetState(Optional.of(BlendFunction.TRANSLUCENT), format, ColorTargetState.WRITE_ALL))
			.withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, true))
			.build();
	}

	private static RenderPipeline clearDepth(GpuFormat format, String suffix) {
		return RenderPipeline.builder(RenderPipelines.MATRICES_FOG_SNIPPET)
			.withLocation(Identifier.fromNamespaceAndPath("cubism", "pipeline/planet_clear_depth" + suffix))
			.withVertexShader(Identifier.fromNamespaceAndPath("cubism", "core/planet"))
			.withFragmentShader(Identifier.fromNamespaceAndPath("cubism", "core/planet"))
			.withShaderDefine("CLEAR_DEPTH")
			.withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withColorTargetState(new ColorTargetState(Optional.empty(), format, ColorTargetState.WRITE_NONE))
			.withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, true))
			.build();
	}

	/** 用于该格式颜色缓冲的网格管线和深度管线。 */
	static RenderPipeline[] pipelines(GpuFormat format) {
		if (format == GpuFormat.RGBA8_UNORM) {
			return new RenderPipeline[] {PIPELINE, CLEAR_DEPTH};
		}
		return PACK_PIPELINES.computeIfAbsent(format, f -> {
			String suffix = "_" + f.name().toLowerCase(Locale.ROOT);
			return new RenderPipeline[] {planet(f, suffix), clearDepth(f, suffix)};
		});
	}

	/** 每个柱顶位于其节点最低值之下的方块数。 */
	private static final int SINK = 6;

	/**
	 * 供光影包使用的柱体数据，通过光影包属性绑定（见 IrisShaderPackMixin）。网格不写入深度，因此光影包的云
	 * 在这里找到射线与其相交的位置。立方体坐标系的第 k 个面（+X、-X、+Y、-Y、+Z、-Z）是从 x = 64k 开始的
	 * 64×64 纹素块。其纹素沿另外两个轴按顺序排列，从 -radius 到 +radius。红色和绿色通道存储柱顶高出面顶部的
	 * 高度加上 {@link #TEXTURE_OFFSET}，低字节在前；寒冷生物群系上方的蓝色为 255。第 64 行在 x 0 处存储网格的
	 * 棱圆化量，在 x 1 处存储最高柱顶，同样使用两个字节。
	 */
	public static final Identifier TEXTURE = Identifier.fromNamespaceAndPath("cubism", "dynamic/planet");
	private static final int TEXTURE_OFFSET = 1024;
	private static @Nullable DynamicTexture texture;

	private static byte @Nullable [] data;
	private static @Nullable GpuBuffer mesh;
	private static int vertices;
	private static @Nullable SeamLayout builtFor;

	private PlanetView() {}

	public static void load(byte[] bytes) {
		close();
		data = bytes;
	}

	public static void close() {
		if (mesh != null) {
			if (!mesh.isClosed()) {
				mesh.close();
			}
			mesh = null;
		}
		builtFor = null;
		vertices = 0;
	}

	public static void clear() {
		close();
		data = null;
	}

	/** 网格缓冲，在数据或布局更新时构建。服务端尚未发送地图时为 null。 */
	static @Nullable GpuBuffer mesh() {
		prepare();
		return mesh != null && !mesh.isClosed() ? mesh : null;
	}

	/** 在数据或布局更新时构建网格和纹理。 */
	static void prepare() {
		SeamLayout layout = SeamClient.layout;
		if (data == null || layout == null || (mesh != null && !mesh.isClosed() && builtFor == layout)) {
			return;
		}
		close();
		build(layout, data);
		builtFor = layout;
	}

	static int vertices() {
		return vertices;
	}

	/**
	 * 每个单元格是一个柱体：一个处于某一高度的平顶，以及在相邻单元格更低的每一侧各有一面墙。一个面的地形会越过
	 * 它的棱一直延伸到对角线，因此柱体会像世界中的方块一样被该面的四个对角平面切割，并且每个面在比相邻面高的地方
	 * 显示切口。
	 */
	private static void build(SeamLayout layout, byte[] bytes) {
		double[] bounds = PlanetMap.bounds(layout);
		int cells = bounds.length - 1;
		int faces = SeamLayout.FACES.length;
		if (bytes.length != faces * cells * cells * PlanetMap.BYTES_PER_CELL) {
			LoggerFactory.getLogger("cubism").warn("Planet map has {} bytes, expected {}", bytes.length, faces * cells * cells * PlanetMap.BYTES_PER_CELL);
			// 来自另一个模组版本的地图。没有这个判断时，这段代码会每帧重新运行。
			data = null;
			return;
		}
		ByteBuffer in = ByteBuffer.wrap(bytes);
		int[][] height = new int[faces][cells * cells];
		int[][] color = new int[faces][cells * cells];
		boolean[][] cold = new boolean[faces][cells * cells];
		for (int face = 0; face < faces; face++) {
			for (int n = 0; n < cells * cells; n++) {
				height[face][n] = in.getShort();
				color[face][n] = 0xFF000000 | (in.get() & 0xFF) << 16 | (in.get() & 0xFF) << 8 | (in.get() & 0xFF);
				cold[face][n] = in.get() != 0;
			}
		}
		int radius = layout.radius;
		int[][] top = new int[faces][cells * cells];
		int lowest = Integer.MAX_VALUE;
		for (int face = 0; face < faces; face++) {
			for (int i = 0; i < cells; i++) {
				for (int j = 0; j < cells; j++) {
					// 位于真实地面之下，这样地形绘制的地方会覆盖网格，而网格只在没有地形绘制的地方显示：
					// 取该单元格及其旁边立在本面上的单元格中的最低值。
					int low = height[face][i * cells + j];
					for (int d = 0; d < 4; d++) {
						int ni = i + (d == 0 ? 1 : d == 1 ? -1 : 0);
						int nj = j + (d == 2 ? 1 : d == 3 ? -1 : 0);
						if (ni >= 0 && ni < cells && nj >= 0 && nj < cells && onFace(bounds, ni, nj, height[face][ni * cells + nj], radius)) {
							low = Math.min(low, height[face][ni * cells + nj]);
						}
					}
					top[face][i * cells + j] = low - SINK;
					if (onFace(bounds, i, j, height[face][i * cells + j], radius)) {
						lowest = Math.min(lowest, low - SINK);
					}
				}
			}
		}
		fillTexture(layout, top, cold, cells, PlanetMap.extraCells(layout));
		// 切口向下延伸到最低的柱体。更深处的行星是实心的，不显示切口。
		double bottom = radius + lowest - 1;
		try (ByteBufferBuilder buffer = new ByteBufferBuilder(1 << 20)) {
			BufferBuilder builder = new BufferBuilder(buffer, PrimitiveTopology.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
			int total = 0;
			for (int face = 0; face < faces; face++) {
				int[] m = layout.rotation(face);
				for (int i = 0; i < cells; i++) {
					for (int j = 0; j < cells; j++) {
						double y = radius + top[face][i * cells + j];
						int c = color[face][i * cells + j];
						double u0 = bounds[i], u1 = bounds[i + 1], v0 = bounds[j], v1 = bounds[j + 1];
						double lo = Math.max(u0, bottom), hi = Math.min(u1, y);
						if (lo < hi) {
							total += polygon(builder, m, c, 1, -1, 0, new double[] {lo, lo, v0}, new double[] {hi, hi, v0}, new double[] {hi, hi, v1}, new double[] {lo, lo, v1});
						}
						lo = Math.max(-u1, bottom);
						hi = Math.min(-u0, y);
						if (lo < hi) {
							total += polygon(builder, m, c, -1, -1, 0, new double[] {-lo, lo, v0}, new double[] {-hi, hi, v0}, new double[] {-hi, hi, v1}, new double[] {-lo, lo, v1});
						}
						lo = Math.max(v0, bottom);
						hi = Math.min(v1, y);
						if (lo < hi) {
							total += polygon(builder, m, c, 0, -1, 1, new double[] {u0, lo, lo}, new double[] {u1, lo, lo}, new double[] {u1, hi, hi}, new double[] {u0, hi, hi});
						}
						lo = Math.max(-v1, bottom);
						hi = Math.min(-v0, y);
						if (lo < hi) {
							total += polygon(builder, m, c, 0, -1, -1, new double[] {u0, lo, -lo}, new double[] {u1, lo, -lo}, new double[] {u1, hi, -hi}, new double[] {u0, hi, -hi});
						}
					}
				}
				for (int i = 0; i < cells; i++) {
					for (int j = 0; j < cells; j++) {
						int t = top[face][i * cells + j];
						double y = radius + t;
						int c = color[face][i * cells + j];
						double u0 = bounds[i], u1 = bounds[i + 1], v0 = bounds[j], v1 = bounds[j + 1];
						total += polygon(builder, m, c, 0, 1, 0, new double[] {u0, y, v0}, new double[] {u0, y, v1}, new double[] {u1, y, v1}, new double[] {u1, y, v0});
						if (i + 1 < cells && top[face][(i + 1) * cells + j] < t) {
							double low = radius + top[face][(i + 1) * cells + j];
							total += polygon(builder, m, c, 1, 0, 0, new double[] {u1, low, v0}, new double[] {u1, y, v0}, new double[] {u1, y, v1}, new double[] {u1, low, v1});
						}
						if (i > 0 && top[face][(i - 1) * cells + j] < t) {
							double low = radius + top[face][(i - 1) * cells + j];
							total += polygon(builder, m, c, -1, 0, 0, new double[] {u0, low, v0}, new double[] {u0, y, v0}, new double[] {u0, y, v1}, new double[] {u0, low, v1});
						}
						if (j + 1 < cells && top[face][i * cells + j + 1] < t) {
							double low = radius + top[face][i * cells + j + 1];
							total += polygon(builder, m, c, 0, 0, 1, new double[] {u0, low, v1}, new double[] {u0, y, v1}, new double[] {u1, y, v1}, new double[] {u1, low, v1});
						}
						if (j > 0 && top[face][i * cells + j - 1] < t) {
							double low = radius + top[face][i * cells + j - 1];
							total += polygon(builder, m, c, 0, 0, -1, new double[] {u0, low, v0}, new double[] {u0, y, v0}, new double[] {u1, y, v0}, new double[] {u1, low, v0});
						}
					}
				}
			}
			try (MeshData data = builder.buildOrThrow()) {
				mesh = RenderSystem.getDevice().createBuffer(() -> "Cube planet", 32, data.vertexBuffer());
				vertices = total;
			}
		}
	}

	/** 单元格的柱体是否立在其面上：其顶部位于该面的对角线以内。 */
	private static boolean onFace(double[] bounds, int i, int j, int height, int radius) {
		double u = (bounds[i] + bounds[i + 1]) / 2.0;
		double v = (bounds[j] + bounds[j + 1]) / 2.0;
		return Math.max(Math.abs(u), Math.abs(v)) <= radius + height;
	}

	/**
	 * 面坐标系（u、距立方体中心的高度、v）中的一个多边形，被裁剪为位于该面上的部分，即
	 * {@code |u|} 和 {@code |v|} 不超过高度的部分，就像对角线切割方块一样。它的绕序朝向
	 * {@code (nu, ny, nv)}，即外侧，以便剔除时保留朝向相机的一面。
	 */
	private static int polygon(BufferBuilder builder, int[] m, int color, double nu, double ny, double nv, double[]... corners) {
		List<double[]> points = new ArrayList<>(List.of(corners));
		for (int plane = 0; plane < 4 && points.size() >= 3; plane++) {
			points = clip(points, plane < 2 ? 0 : 2, plane % 2 == 0 ? 1.0 : -1.0);
		}
		if (points.size() < 3) {
			return 0;
		}
		double su = 0.0, sy = 0.0, sv = 0.0;
		for (int k = 0; k < points.size(); k++) {
			double[] a = points.get(k);
			double[] b = points.get((k + 1) % points.size());
			su += (a[1] - b[1]) * (a[2] + b[2]);
			sy += (a[2] - b[2]) * (a[0] + b[0]);
			sv += (a[0] - b[0]) * (a[1] + b[1]);
		}
		if (su * nu + sy * ny + sv * nv < 0.0) {
			Collections.reverse(points);
		}
		int count = 0;
		for (int k = 1; k + 1 < points.size(); k++) {
			count += emit(builder, m, color, points.get(0), points.get(k), points.get(k + 1));
		}
		return count;
	}

	/** 凸多边形中高度至少为 {@code sign} 乘以坐标 {@code axis} 的部分。 */
	private static List<double[]> clip(List<double[]> points, int axis, double sign) {
		List<double[]> out = new ArrayList<>(points.size() + 1);
		for (int k = 0; k < points.size(); k++) {
			double[] a = points.get(k);
			double[] b = points.get((k + 1) % points.size());
			double fa = a[1] - sign * a[axis];
			double fb = b[1] - sign * b[axis];
			if (fa >= 0.0) {
				out.add(a);
			}
			if ((fa < 0.0) != (fb < 0.0)) {
				double t = fa / (fa - fb);
				out.add(new double[] {a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1]), a[2] + t * (b[2] - a[2])});
			}
		}
		return out;
	}

	/** 仅来自该面的单元格，不含越过其棱的单元格。 */
	private static void fillTexture(SeamLayout layout, int[][] top, boolean[][] cellCold, int grid, int extra) {
		int cells = PlanetMap.CELLS;
		DynamicTexture target = texture;
		if (target == null) {
			target = new DynamicTexture(() -> "Cube planet columns", cells * SeamLayout.FACES.length, cells + 1, false);
			Minecraft.getInstance().getTextureManager().register(TEXTURE, target);
			texture = target;
		}
		int radius = layout.radius;
		int highest = Integer.MIN_VALUE;
		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			int[] m = layout.rotation(face);
			for (int i = 0; i < cells; i++) {
				double u = -radius + 2.0 * radius * (i + 0.5) / cells;
				for (int j = 0; j < cells; j++) {
					double v = -radius + 2.0 * radius * (j + 0.5) / cells;
					double[] c = {m[0] * u + m[1] * radius + m[2] * v, m[3] * u + m[4] * radius + m[5] * v, m[6] * u + m[7] * radius + m[8] * v};
					int axis = Math.abs(c[0]) >= Math.abs(c[1]) && Math.abs(c[0]) >= Math.abs(c[2]) ? 0 : Math.abs(c[1]) >= Math.abs(c[2]) ? 1 : 2;
					int x = (axis * 2 + (c[axis] < 0.0 ? 1 : 0)) * cells + texel(c[axis == 0 ? 1 : 0], radius);
					int y = texel(c[axis == 2 ? 1 : 2], radius);
					int cell = (i + extra) * grid + j + extra;
					int height = top[face][cell];
					highest = Math.max(highest, height);
					target.getPixels().setPixel(x, y, packed(height, cellCold[face][cell]));
				}
			}
		}
		target.getPixels().setPixel(0, cells, packed(layout.edgeRounding(), false));
		target.getPixels().setPixel(1, cells, packed(highest, false));
		target.upload();
	}

	private static int texel(double along, int radius) {
		return Mth.clamp((int) Math.floor((along + radius) / (2.0 * radius) * PlanetMap.CELLS), 0, PlanetMap.CELLS - 1);
	}

	private static int packed(int value, boolean cold) {
		int stored = Mth.clamp(value + TEXTURE_OFFSET, 0, 0xFFFF);
		return 0xFF000000 | (stored & 0xFF) << 16 | (stored >> 8) << 8 | (cold ? 0xFF : 0);
	}

	private static int emit(BufferBuilder builder, int[] m, int color, double[]... points) {
		for (double[] p : points) {
			builder.addVertex((float) (m[0] * p[0] + m[1] * p[1] + m[2] * p[2]), (float) (m[3] * p[0] + m[4] * p[1] + m[5] * p[2]),
				(float) (m[6] * p[0] + m[7] * p[1] + m[8] * p[2])).setColor(color);
		}
		return points.length;
	}
}
