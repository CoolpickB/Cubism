package dev.cubism.client.compat.sodium;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;

/**
 * Sodium 的地形顶点着色器从一张光照贴图读取颜色。这里改为从该面的光照贴图以及
 * 其各条棱对面的四个面读取，权重朝向通往每个面的对角线递增，在对角线处为一半，
 * 因此一条棱两侧的面在那里得到相同的光照。该面坐标系中的相机位于 CubismLightBlend 块的
 * {@code TextureMat[0].xyz}，混合宽度位于 {@code TextureMat[0].w}（参见 {@link FaceLightBlend}）。
 * 加上顶点位置即可得到到每条对角线的距离，因为一个面的楔形就是高于中心的高度
 * 不小于在 x 和 z 上到中心距离的区域。
 */
public final class TerrainShaderPatch {
	private static final Logger LOGGER = LogUtils.getLogger();
	private static final String SAMPLER = "uniform sampler2D u_LightTex; // The light map texture sampler";
	private static final String LIGHT = "    v_Color = _vert_color * texture(u_LightTex, _vert_tex_light_coord);";

	private TerrainShaderPatch() {}

	public static String patch(Identifier location, String source) {
		if (source == null || !location.getNamespace().equals("sodium") || !location.getPath().equals("shaders/blocks/block_layer_opaque.vsh")) {
			return source;
		}
		String text = source.replace("\r\n", "\n");
		if (!text.contains(SAMPLER) || !text.contains(LIGHT)) {
			LOGGER.warn("Cubism could not patch the terrain shader of Sodium: the light will step at the edges of the cube");
			return source;
		}
		text = text.replace(SAMPLER, SAMPLER + "\n"
			+ "uniform sampler2D u_LightTex1;\n"
			+ "uniform sampler2D u_LightTex2;\n"
			+ "uniform sampler2D u_LightTex3;\n"
			+ "uniform sampler2D u_LightTex4;\n"
			// 动态变换的布局，使用其自己的名称。光影包用读取真实动态变换的程序绘制地形，
			// 此绑定不得替换它。
			+ "layout(std140) uniform CubismLightBlend {\n"
			+ "    mat4 CubismModelView;\n"
			+ "    mat4 TextureMat;\n"
			+ "    vec4 ColorModulator;\n"
			+ "    vec3 CubismModelOffset;\n"
			+ "};");
		return text.replace(LIGHT, String.join("\n",
			"    vec4 cubismLight = texture(u_LightTex, _vert_tex_light_coord);",
			"    if (ColorModulator.x > 0.0) {",
			"        vec3 cubismLocal = TextureMat[0].xyz + position;",
			"        vec4 cubismWeights = 0.5 * (1.0 - clamp(vec4(",
			"            cubismLocal.y - cubismLocal.x, cubismLocal.y + cubismLocal.x,",
			"            cubismLocal.y - cubismLocal.z, cubismLocal.y + cubismLocal.z) / TextureMat[0].w, 0.0, 1.0));",
			"        float cubismTotal = cubismWeights.x + cubismWeights.y + cubismWeights.z + cubismWeights.w;",
			"        if (cubismTotal > 0.0) {",
			"            vec4 cubismOther = texture(u_LightTex1, _vert_tex_light_coord) * cubismWeights.x",
			"                + texture(u_LightTex2, _vert_tex_light_coord) * cubismWeights.y",
			"                + texture(u_LightTex3, _vert_tex_light_coord) * cubismWeights.z",
			"                + texture(u_LightTex4, _vert_tex_light_coord) * cubismWeights.w;",
			// 面保留最近的棱留给它的权重。在角上两条棱各给出一半，
			// 此时该面得到三分之一，另外两个面也一样，而仅凭权重时它一点都没有。
			"            float cubismOwn = 1.0 - max(max(cubismWeights.x, cubismWeights.y), max(cubismWeights.z, cubismWeights.w));",
			"            cubismLight = (cubismLight * cubismOwn + cubismOther) / (cubismOwn + cubismTotal);",
			"        }",
			"    }",
			"    v_Color = _vert_color * cubismLight;"));
	}
}
