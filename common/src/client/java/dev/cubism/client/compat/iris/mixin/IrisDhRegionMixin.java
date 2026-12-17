package dev.cubism.client.compat.iris.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.irisshaders.iris.pipeline.transform.TransformPatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * A LOD section of Distant Horizons can be wider than the gap between two faces, so each face draws every section that
 * reaches into its region (see DhFaces). Without a pack the terrain shader of DH drops what lies outside the region.
 * The DH programs of a pack get the same test: the vertex shader passes on the position next to the camera, and the
 * fragment shader drops it outside {@code cubism_dhRegion}, which IrisFaceUniforms sets while a face draws. It also drops
 * the faces of the blocks past the wedge of the face, as DH's own shader does, see LodDataBuilderMixin.
 */
@Mixin(value = TransformPatcher.class, remap = false)
abstract class IrisDhRegionMixin {
	@Unique
	private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(void)?\\s*\\)");
	@Unique
	private static final Pattern VERSION = Pattern.compile("#version\\s+(\\d+)");

	@WrapMethod(method = "patchDHTerrain")
	private static Map<?, String> cubism$clipToRegion(String name, String vertex, String tessControl, String tessEval, String geometry, String fragment,
			Object2ObjectMap<?, String> textureMap, Set<String> overrides, Operation<Map<?, String>> original) {
		if (vertex != null && fragment != null && tessControl == null && tessEval == null && geometry == null
				&& MAIN.matcher(vertex).find() && MAIN.matcher(fragment).find()) {
			String out = cubism$version(vertex) < 130 ? "varying" : "out", in = cubism$version(fragment) < 130 ? "varying" : "in";
			vertex = cubism$wrapMain(vertex, out + " vec2 cubism_dhXZ;\n" + out + " vec3 cubism_dhVoxel;\n" + (out.equals("out") ? "flat " : "") + out + " float cubism_dhTies;\n"
				+ "uniform vec4 cubism_dhCamera;\n"
				+ "void main() {\n\tcubism_dhMain();\n\tcubism_dhXZ = gl_Vertex.xz;\n"
				+ "\tcubism_dhVoxel = gl_Vertex.xyz - 0.5 * gl_Normal + cubism_dhCamera.xyz;\n\tcubism_dhTies = cubism_dhCamera.w;\n}\n");
			fragment = cubism$wrapMain(fragment, in + " vec2 cubism_dhXZ;\n" + in + " vec3 cubism_dhVoxel;\n" + (in.equals("in") ? "flat " : "") + in + " float cubism_dhTies;\n"
				+ "uniform vec4 cubism_dhRegion;\n"
				+ "void main() {\n"
				+ "\tif (cubism_dhXZ.x < cubism_dhRegion.x || cubism_dhXZ.x > cubism_dhRegion.y || cubism_dhXZ.y < cubism_dhRegion.z || cubism_dhXZ.y > cubism_dhRegion.w) {\n"
				+ "\t\tdiscard;\n\t}\n"
				+ "\tvec3 cubism_voxel = floor(cubism_dhVoxel);\n"
				+ "\tfloat cubism_loseZ = floor(cubism_dhTies * 0.5);\n"
				+ "\tif (cubism_dhRegion.x > -1.0e29 && cubism_dhTies >= 0.0 && (cubism_voxel.y - abs(cubism_voxel.x) < cubism_dhTies - 2.0 * cubism_loseZ\n"
				+ "\t\t\t|| cubism_voxel.y - abs(cubism_voxel.z) < cubism_loseZ)) {\n"
				+ "\t\tdiscard;\n\t}\n\tcubism_dhMain();\n}\n");
		}
		return original.call(name, vertex, tessControl, tessEval, geometry, fragment, textureMap, overrides);
	}

	@Unique
	private static String cubism$wrapMain(String source, String tail) {
		return MAIN.matcher(source).replaceFirst("void cubism_dhMain()") + "\n" + tail;
	}

	@Unique
	private static int cubism$version(String source) {
		Matcher version = VERSION.matcher(source);
		return version.find() ? Integer.parseInt(version.group(1)) : 110;
	}
}
