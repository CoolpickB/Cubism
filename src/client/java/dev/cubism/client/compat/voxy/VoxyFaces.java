package dev.cubism.client.compat.voxy;

import dev.cubism.client.compat.sodium.SeamFaces;

import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.time.CubeTime;
import dev.cubism.client.compat.voxy.mixin.VoxyRenderDistanceTrackerAccessor;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.function.LongConsumer;
import me.cortex.voxy.client.core.IVoxyRenderSystemHolder;
import me.cortex.voxy.client.core.VoxyRenderSystem;
import me.cortex.voxy.client.core.rendering.RenderDistanceTracker;
import me.cortex.voxy.client.core.rendering.Viewport;
import me.cortex.voxy.client.core.rendering.bounding.StreamedBoundStore;
import me.cortex.voxy.common.voxelization.VoxelizedSection;
import me.cortex.voxy.common.world.WorldEngine;
import me.cortex.voxy.common.world.WorldSection;
import me.cortex.voxy.common.world.WorldUpdater;
import me.cortex.voxy.common.voxelization.WorldVoxilizedSectionMipper;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import me.cortex.voxy.common.world.other.Mapper;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LayerLightEventListener;
import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.cortex.voxy.common.world.service.VoxelIngestService;
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTrackerHolder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL45C;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 立方体上的 Voxy。Voxy 在 Sodium 的区块渲染器内部绘制，因此对于 {@link SeamFaces} 绘制的
 * 每个面，它都会用该面的折叠矩阵和相机绘制一次。每次这样的绘制都限于其面的
 * 区域，并拥有自己的视口以及 Sodium 在那里绘制的区段集合。仅在 Voxy 存在时
 * 加载此类。
 */
public final class VoxyFaces {
	private static final Logger LOGGER = LoggerFactory.getLogger("cubism");
	private static final int FACES = SeamLayout.FACES.length;
	/** 各个面以及太空：Sodium 也为太空中的空区块提供一个管理器，Voxy 需要为它准备存储和视口。 */
	private static final int REGIONS = FACES + 1;
	private static final Object[] VIEWPORT_KEYS = new Object[REGIONS];
	private static final StreamedBoundStore[] STORES = new StreamedBoundStore[REGIONS];
	private static @Nullable VoxyRenderSystem storesOf;
	private static int depthCopy, copyWidth, copyHeight, copyFormat;
	/** 每个面的地形之后帧的深度，按各面绘制的顺序排列，参见 {@link #bindTerrainFace}。 */
	private static final int[] SNAPSHOTS = new int[REGIONS];
	/** Voxy 绘制的面在地形绘制序列中的位置，或 -1。 */
	private static int drawOrder = -1;
	private static final java.util.List<Deferred> DEFERRED = new java.util.ArrayList<>();
	private static final RenderDistanceTracker[] RINGS = new RenderDistanceTracker[REGIONS];
	/** 每个 Voxy 顶层节点被多少个环持有。 */
	private static final Long2IntOpenHashMap RING_NODES = new Long2IntOpenHashMap();
	private static @Nullable RenderDistanceTracker ringsOf;
	private static boolean drawingDeferred, copied, laterFace, waterHeld, waterPass, firstWater;

	static {
		for (int f = 0; f < REGIONS; f++) {
			VIEWPORT_KEYS[f] = new Object();
		}
	}

	private VoxyFaces() {}

	public static boolean active() {
		return SeamClient.layout != null && SeamFaces.active();
	}

	public static Object viewportKey() {
		return VIEWPORT_KEYS[SeamFaces.currentFace()];
	}

	/** 当前面的 Sodium 管理器绘制的区段，Voxy 不在那里绘制自己的内容。 */
	public static StreamedBoundStore store(VoxyRenderSystem system) {
		return store(system, SeamFaces.currentFace());
	}

	public static StreamedBoundStore store(VoxyRenderSystem system, int face) {
		if (storesOf != system) {
			free();
			storesOf = system;
		}
		if (STORES[face] == null) {
			STORES[face] = new StreamedBoundStore();
		}
		return STORES[face];
	}

	public static void free() {
		for (int f = 0; f < REGIONS; f++) {
			if (STORES[f] != null) {
				STORES[f].free();
				STORES[f] = null;
			}
		}
		storesOf = null;
		freeDepthCopy();
	}

	/**
	 * 供 Voxy 着色器使用的当前面的楔形，相对于相机所在 32 方块区段的角点，
	 * Voxy 的四边形就是从该角点放置的：立方体在 x、y、z 上的中心方块，面区域宽度的一半，
	 * 然后是方块要属于该面所需的、高于 x 和 z 上到中心距离的最小高度，以及在棱处
	 * 明暗翻转的半径。每个面都直立存储，因此其楔形就是高于中心的高度不小于
	 * 在 x 和 z 上到中心距离的区域。对角线上的方块属于两个面之一，由 {@link SeamLayout#ownerFace} 决定，
	 * 因此着色器像 Sodium 的网格生成器那样保留完整的方块。
	 */
	public static float[] region(Viewport<?> viewport) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || !SeamFaces.active()) {
			// 中心远在下方时，每个方块都在楔形和区域之内。
			return new float[] {0.0F, -1.0E9F, 0.0F, 1.0E9F, 0.0F, 0.0F, 0.0F, 0.0F};
		}
		int face = SeamFaces.currentFace();
		int baseX = viewport.section.x << 5, baseY = viewport.section.y << 5, baseZ = viewport.section.z << 5;
		int normal = cubeAxisRank(layout, face, 0, 1, 0);
		return new float[] {
			layout.offsetX(face) - baseX, layout.centerY - baseY, -baseZ, layout.spacing / 2.0F,
			normal > cubeAxisRank(layout, face, 1, 0, 0) ? 0.0F : 1.0F, normal > cubeAxisRank(layout, face, 0, 0, 1) ? 0.0F : 1.0F,
			Math.max(layout.edgeRounding(), CubeTime.EDGE_BLEND), 0.0F
		};
	}

	/** 面的某条存储轴转向的立方体轴在面相持时的排序位置：Y 优先于 X 优先于 Z。 */
	private static int cubeAxisRank(SeamLayout layout, int face, int x, int y, int z) {
		int[] cube = new int[3];
		layout.toCube(face, layout.offsetX(face) + x, layout.centerY + y, z, cube);
		return cube[1] != layout.centerY ? 2 : cube[0] != 0 ? 1 : 0;
	}

	/** 将面的楔形添加到 Voxy 着色器的场景块中，并丢弃其外部方块的片元。 */
	public static String patchShader(String path, String source) {
		if (source == null) {
			return null;
		}
		if (path.endsWith("lod/gl46/bindings.glsl")) {
			return replaceOnce(path, source, "    vec3 cameraSubPos;\n};", "    vec3 cameraSubPos;\n    vec4 cubismRegion;\n    vec4 cubismTies;\n};");
		}
		if (path.endsWith("lod/quad_util.glsl")) {
			String pos = "    vec4 pos = MVP * vec4(point, 1.0f);";
			// 片元着色器根据高位中的 id 读取朝棱对面各面混合后的光照。
			source = replaceOnce(path, source, "    vec4 tinting = getLighting(lighting);", "    vec4 tinting = vec4(1.0, 1.0, 1.0, getLighting(lighting).w);");
			// 第 12 位告诉片元着色器该四边形具有其方向的明暗，着色器会在棱上翻转它。
			source = replaceOnce(path, source, "    attributes.z = addin|(face<<8);", "    attributes.z = addin|(face<<8)|(uint(isShaded)<<12)|(lighting<<16);");
			source = replaceOnce(path, source, "vec4 getQuadCornerPos(", "vec3 cubismCorner;\n\nvec4 getQuadCornerPos(");
			return replaceOnce(path, source, pos, "    cubismCorner = point;\n" + pos);
		}
		if (path.endsWith("post/blit_texture_depth_cutout.frag")) {
			// 在棱附近，一个面的水位于下一个面的地面之上，而该地面被这个面裁掉，因此
			// 水与空无一物混合，其颜色被乘以了自身的 alpha。复制到帧中时又用 alpha 混合了一次，
			// 于是另一个面上方的水显得更暗。水下有地面时 alpha 为 1。
			return replaceOnce(path, source, "    if (colour.a == 0.0) {\n        discard;\n    }", """
				    if (colour.a == 0.0) {
				        discard;
				    }
				    colour.rgb /= colour.a;""");
		}
		if (path.endsWith("post/setup_stencil_depth.frag")) {
			source = replaceOnce(path, source, "in vec2 UV;", """
				layout(binding = 1) uniform sampler2D cubismBefore;
				layout(binding = 2) uniform sampler2D cubismAfter;
				layout(location = 2) uniform int cubismFaces;

				in vec2 UV;""");
			return replaceOnce(path, source, "        discard;\n    }\n}", """
				        discard;
				    }
				    if (cubismFaces != 0) {
				        ivec2 cubismTexel = ivec2(UV*scaleFactor*vec2(textureSize(depthTex, 0)));
				        float cubismAfterDepth = texelFetch(cubismAfter, cubismTexel, 0).r;
				        if (texelFetch(depthTex, cubismTexel, 0).r != cubismAfterDepth
				            || cubismFaces == 1 && texelFetch(cubismBefore, cubismTexel, 0).r == cubismAfterDepth) {
				            discard;
				        }
				    }
				}""");
		}
		if (path.endsWith("lod/gl46/quads3.vert")) {
			source = replaceOnce(path, source, "void main() {", "layout(location = 6) out vec3 cubismPoint;\n\nvoid main() {");
			return replaceOnce(path, source, "    #ifndef USE_NV_BARRY\n    uv = getCornerUV", "    cubismPoint = cubismCorner;\n\n    #ifndef USE_NV_BARRY\n    uv = getCornerUV");
		}
		if (path.endsWith("lod/gl46/quads.frag")) {
			source = replaceOnce(path, source, "#import <voxy:lod/lighting.glsl>", "#import <voxy:lod/lighting.glsl>\n" + LIGHT_BLEND);
			source = replaceOnce(path, source, "    return (colour * uint2vec4RGBA(interData.y)) +", "    vec4 cubismTint = uint2vec4RGBA(interData.y);\n    cubismTint.rgb *= cubismLight(interData.w >> 16).rgb;\n    if (((interData.w >> 12) & 1u) == 1u) {\n        cubismTint.rgb *= cubismShade(getFace());\n    }\n    return (colour * cubismTint) +");
			// 片元的方块位于其面的正后方，与该面所指方向相反。
			return replaceOnce(path, source, "    if (any(notEqual(clamp(tile,", """
				    {
				        uint cubismFace = getFace();
				        vec3 cubismNormal = vec3(0);
				        float cubismSign = (cubismFace & 1u) == 1u ? 1.0 : -1.0;
				        if ((cubismFace >> 1) == 0u) cubismNormal.y = cubismSign;
				        else if ((cubismFace >> 1) == 1u) cubismNormal.z = cubismSign;
				        else cubismNormal.x = cubismSign;
				        ivec3 cubismBlock = ivec3(floor(cubismPoint - cubismNormal * 0.01 - cubismRegion.xyz));
				        int cubismHalf = int(cubismRegion.w);
				        if (cubismBlock.y - abs(cubismBlock.x) < int(cubismTies.x)
				            || cubismBlock.y - abs(cubismBlock.z) < int(cubismTies.y)
				            || cubismBlock.x < -cubismHalf || cubismBlock.x >= cubismHalf) {
				            discard;
				            return;
				        }
				    }

				    if (any(notEqual(clamp(tile,""");
		}
		return source;
	}

	/**
	 * 片元的光照：该面的光照贴图朝其棱对面的各面混合，在对角线处为一半，
	 * 距对角线 32 个方块处为零，与 Sodium 的地形着色器相同。面坐标系中的位置就是
	 * 片元位置减去区域位置。Voxy 用每个细节层级面方向的原版明暗为其着色，
	 * 所以这里像 {@link dev.cubism.client.render.CubeShade} 为地形所做的那样翻转棱上的明暗。
	 */
	private static final String LIGHT_BLEND = """
		layout(location = 6) in vec3 cubismPoint;
		layout(binding = 10) uniform sampler2D cubismLight0;
		layout(binding = 11) uniform sampler2D cubismLight1;
		layout(binding = 12) uniform sampler2D cubismLight2;
		layout(binding = 13) uniform sampler2D cubismLight3;
		layout(binding = 14) uniform sampler2D cubismLight4;

		vec4 cubismLight(uint id) {
		    vec2 uv = getLightmapUv(id);
		    vec4 own = textureLod(cubismLight0, uv, 0);
		    vec3 local = cubismPoint - cubismRegion.xyz;
		    vec4 weights = 0.5 * (1.0 - clamp(vec4(local.y - local.x, local.y + local.x, local.y - local.z, local.y + local.z) / 32.0, 0.0, 1.0));
		    float total = weights.x + weights.y + weights.z + weights.w;
		    if (total <= 0.0) {
		        return own;
		    }
		    vec4 other = textureLod(cubismLight1, uv, 0) * weights.x + textureLod(cubismLight2, uv, 0) * weights.y
		        + textureLod(cubismLight3, uv, 0) * weights.z + textureLod(cubismLight4, uv, 0) * weights.w;
		    // The face keeps the weight that the nearest edge leaves it, a third at a corner, as in the terrain shader of Sodium.
		    float ownWeight = 1.0 - max(max(weights.x, weights.y), max(weights.z, weights.w));
		    return (own * ownWeight + other) / (ownWeight + total);
		}

		float cubismPower(float value) {
		    return value * value * sqrt(value);
		}

		// The half size of the box that the level through a point is rounded about, as CubeGravity.levelCore gives it.
		float cubismLevelCore(vec3 a, float radius) {
		    float top = max(a.x, max(a.y, a.z));
		    if (radius <= 0.0) {
		        return top - 1.0e-6;
		    }
		    float mid = max(min(a.x, a.y), min(max(a.x, a.y), a.z));
		    if (mid <= top - radius) {
		        return top - radius;
		    }
		    float limit = cubismPower(radius);
		    if (cubismPower(a.x) + cubismPower(a.y) + cubismPower(a.z) <= limit) {
		        return 0.0;
		    }
		    float low = max(0.0, top - radius);
		    float high = top;
		    for (int i = 0; i < 20; i++) {
		        float middle = (low + high) * 0.5;
		        vec3 d = max(a - middle, 0.0);
		        if (cubismPower(d.x) + cubismPower(d.y) + cubismPower(d.z) > limit) {
		            low = middle;
		        } else {
		            high = middle;
		        }
		    }
		    return (low + high) * 0.5;
		}

		// The shade of a direction in the frame turned by the rotation (axis k, cosine c, sine s) from the face to the surface.
		float cubismTurned(vec3 v, vec3 k, float c, float s, float sideX, float sideZ) {
		    vec3 n = v * c + cross(k, v) * s + k * dot(k, v) * (1.0 - c);
		    float above = max(n.y, 0.0);
		    float below = max(-n.y, 0.0);
		    return above * above * UP_FACE_TINT + below * below * DOWN_FACE_TINT + n.x * n.x * sideX + n.z * n.z * sideZ;
		}

		// The up of the rounded surface at the fragment, in the frame of the face, as CubeShade turns it.
		vec3 cubismUp() {
		    vec3 local = cubismPoint - cubismRegion.xyz - 0.5;
		    float core = cubismLevelCore(abs(local), cubismTies.z);
		    vec3 d = local - clamp(local, -core, core);
		    vec3 w = d * sqrt(abs(d));
		    return dot(w, w) < 1.0e-12 ? vec3(0.0, 1.0, 0.0) : normalize(w);
		}

		// The shade of a face over an edge, as CubeShade gives it, over the shade of vanilla that Voxy gave the face.
		float cubismShade(uint face) {
		    vec3 up = cubismUp();
		    float s = length(up.xz);
		    if (s < 1.0e-4) {
		        return 1.0;
		    }
		    vec3 k = vec3(-up.z, 0.0, up.x) / s;
		    float c = up.y;
		    float tilt = clamp(acos(clamp(up.y, -1.0, 1.0)) / 1.5707964 * 2.0, 0.0, 1.0);
		    float side = (X_AXIS_FACE_TINT + Z_AXIS_FACE_TINT) * 0.5;
		    float sideX = mix(X_AXIS_FACE_TINT, side, tilt);
		    float sideZ = mix(Z_AXIS_FACE_TINT, side, tilt);
		    float top = max(max(max(cubismTurned(vec3(1, 0, 0), k, c, s, sideX, sideZ), cubismTurned(vec3(-1, 0, 0), k, c, s, sideX, sideZ)),
		        max(cubismTurned(vec3(0, 1, 0), k, c, s, sideX, sideZ), cubismTurned(vec3(0, -1, 0), k, c, s, sideX, sideZ))),
		        max(cubismTurned(vec3(0, 0, 1), k, c, s, sideX, sideZ), cubismTurned(vec3(0, 0, -1), k, c, s, sideX, sideZ)));
		    vec3 normal = vec3(0);
		    float facing = (face & 1u) == 1u ? 1.0 : -1.0;
		    float vanilla;
		    if ((face >> 1) == 0u) {
		        normal.y = facing;
		        vanilla = facing > 0.0 ? UP_FACE_TINT : DOWN_FACE_TINT;
		    } else if ((face >> 1) == 1u) {
		        normal.z = facing;
		        vanilla = Z_AXIS_FACE_TINT;
		    } else {
		        normal.x = facing;
		        vanilla = X_AXIS_FACE_TINT;
		    }
		    return cubismTurned(normal, k, c, s, sideX, sideZ) * UP_FACE_TINT / top / vanilla;
		}
		""";

	/** {@link #bindLightBlend} 填充的第一个纹理单元：该面，然后是 +X、-X、+Z 和 -Z 对面的面。必须与上面的绑定一致。 */
	private static final int LIGHT_UNIT = 10;

	/** 在 Voxy 绑定该面的光照贴图之后，绑定经过修补的片元着色器要混合的光照贴图。 */
	public static void bindLightBlend(int sampler) {
		var own = Minecraft.getInstance().gameRenderer.levelLightmap();
		// 在地面上使用光影包时，各面的光照贴图不会绘制，它们保留上一次在那里时的光照。
		var views = dev.cubism.client.render.FaceLightmaps.ready()
			? dev.cubism.client.render.FaceLightmaps.neighbors(SeamFaces.currentFace(), own)
			: new com.mojang.renderpearl.api.textures.GpuTextureView[] {own, own, own, own};
		bindUnit(LIGHT_UNIT, own, sampler);
		for (int side = 0; side < 4; side++) {
			bindUnit(LIGHT_UNIT + 1 + side, views[side], sampler);
		}
	}

	private static void bindUnit(int unit, com.mojang.renderpearl.api.textures.GpuTextureView view, int sampler) {
		GL45C.glBindSampler(unit, sampler);
		GL45C.glBindTextureUnit(unit, ((com.mojang.renderpearl.backend.opengl.GlTexture) view.texture()).glId());
	}

	private static String replaceOnce(String path, String source, String find, String replacement) {
		String text = source.replace("\r\n", "\n");
		if (!text.contains(find)) {
			LOGGER.warn("Cubism could not patch the Voxy shader {}: the faces of the cube will overlap", path);
			return source;
		}
		return text.replace(find, replacement);
	}

	/**
	 * Voxy 用来标记有地形像素的深度纹理，在那些像素上它不绘制细节层级。Voxy 在每次绘制后
	 * 把其细节层级的深度写入帧的深度，因此后绘制的面会把先绘制面的细节层级
	 * 当作地形，并在它位于其前方处留下空洞。每个面读取的是帧中 Voxy 首次绘制之前、
	 * 所有面的不透明地形之后的深度副本，参见 {@link #defer}。Voxy 写入的深度
	 * 会进行深度测试，因此在两个面的细节层级重叠处，较近的面仍然胜出。
	 */
	public static int terrainDepth(int sourceDepthTexture) {
		if (!active()) {
			return sourceDepthTexture;
		}
		if (!copied) {
			copied = true;
			depthCopy = copyDepth(sourceDepthTexture, depthCopy);
		}
		return depthCopy == 0 ? sourceDepthTexture : depthCopy;
	}

	/** 把深度纹理复制到 {@code target}，当深度的大小或格式改变时会重新创建它。 */
	private static int copyDepth(int source, int target) {
		int width = GL45C.glGetTextureLevelParameteri(source, 0, GL45C.GL_TEXTURE_WIDTH);
		int height = GL45C.glGetTextureLevelParameteri(source, 0, GL45C.GL_TEXTURE_HEIGHT);
		int format = GL45C.glGetTextureLevelParameteri(source, 0, GL45C.GL_TEXTURE_INTERNAL_FORMAT);
		if (width != copyWidth || height != copyHeight || format != copyFormat) {
			freeDepthCopy();
			copyWidth = width;
			copyHeight = height;
			copyFormat = format;
			target = 0;
		}
		if (target == 0) {
			target = GL45C.glCreateTextures(GL45C.GL_TEXTURE_2D);
			GL45C.glTextureStorage2D(target, 1, format, width, height);
			GL45C.glTextureParameteri(target, GL45C.GL_TEXTURE_MIN_FILTER, GL45C.GL_NEAREST);
			GL45C.glTextureParameteri(target, GL45C.GL_TEXTURE_MAG_FILTER, GL45C.GL_NEAREST);
		}
		GL45C.glCopyImageSubData(source, GL45C.GL_TEXTURE_2D, 0, 0, 0, 0, target, GL45C.GL_TEXTURE_2D, 0, 0, 0, 0, width, height, 1);
		return target;
	}

	/**
	 * 在帧中有地形的地方，无论距离多远，Voxy 都不绘制细节层级。在立方体周围，另一个面的区块
	 * 可能位于 Voxy 正在绘制的面的细节层级后方，并会透过它们显示出来。设置阶段
	 * 只标记 Voxy 正在绘制的面的地形：即其地形绘制所改变的像素，参见
	 * {@link #defer}，且之后没有其他面改变过。在其他面的地形上方会绘制细节层级，
	 * 最终复制到帧时的深度测试会保留两者中较近的那个。经过修补的设置着色器读取
	 * 该面地形绘制之前和之后的深度。
	 */
	public static void bindTerrainFace() {
		int order = drawOrder;
		boolean on = active() && order >= 0 && order < SNAPSHOTS.length && SNAPSHOTS[order] != 0;
		if (on) {
			GL45C.glBindTextureUnit(1, order > 0 ? SNAPSHOTS[order - 1] : SNAPSHOTS[order]);
			GL45C.glBindTextureUnit(2, SNAPSHOTS[order]);
			GL45C.glBindSampler(1, 0);
			GL45C.glBindSampler(2, 0);
		}
		// 第一个面之前没有深度：它标记的一切都是它自己的，除非之后的面改变了它。
		GL45C.glUniform1i(2, !on ? 0 : order == 0 ? 2 : 1);
	}

	/**
	 * Voxy 在每个面的镂空通道末尾绘制，而相机面最先绘制。之后才绘制的面
	 * 不在 {@link #terrainDepth} 复制的深度中，因此 Voxy 会把它的细节层级画在该面的
	 * 方块之上。Voxy 的所有绘制都要等到每个面的不透明地形绘制完成。当绘制需要等待时返回 true。
	 */
	public static boolean defer(VoxyRenderSystem system, Viewport<?> viewport, int depth, int color) {
		if (!active() || drawingDeferred) {
			return false;
		}
		if (viewport == null) {
			// 光影包的阴影通道没有视口，此时 Voxy 不绘制任何内容。在列表中它会被算作第一个面。
			return true;
		}
		SeamFaces.afterOpaque = () -> drawDeferred(system);
		int order = DEFERRED.size();
		DEFERRED.add(new Deferred(SeamFaces.currentFace(), viewport, depth, color, order));
		if (order < SNAPSHOTS.length) {
			SNAPSHOTS[order] = copyDepth(depth, SNAPSHOTS[order]);
		}
		return true;
	}

	/**
	 * 从太空看，各个面在视野中相互重叠。每个面绘制其细节层级时不带有之前各面的
	 * 深度，因此最后绘制的面显示在最上层，在近面之后绘制的远面会透过近面显示出来。
	 * 各面按从最远到最近的顺序绘制：先绘制背离相机的面，最后绘制相机
	 * 面。每个面绘制时都不带其他面的深度，因此在相机面之后绘制的面会在其细节层级
	 * 与已加载区块相接处覆盖掉地面。
	 */
	private static void sortFarToNear() {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || DEFERRED.size() < 2) {
			return;
		}
		Vec3 camera = Minecraft.getInstance().gameRenderer.mainCamera().position();
		Vec3 c = layout.cubeOffset(layout.regionAt(Mth.floor(camera.x), Mth.floor(camera.z)), camera.x, camera.y, camera.z);
		DEFERRED.sort(java.util.Comparator.comparingDouble(draw -> {
			if (draw.face >= SeamLayout.FACES.length) {
				return Double.NEGATIVE_INFINITY;
			}
			Vec3 down = layout.faceDown(draw.face);
			return -(down.x * c.x + down.y * c.y + down.z * c.z);
		}));
	}

	private static void drawDeferred(VoxyRenderSystem system) {
		drawingDeferred = true;
		copied = false;
		sortFarToNear();
		try {
			laterFace = false;
			int only = dev.cubism.client.ClientConfig.voxyOnly;
			DEFERRED.removeIf(draw -> only >= 0 && draw.face != only);
			for (Deferred draw : DEFERRED) {
				SeamFaces.setWorking(draw.face);
				drawOrder = draw.order;
				system.renderOpaque(draw.viewport, draw.depth, draw.color);
				laterFace = true;
			}
			if (waterHeld) {
				waterPass = true;
				firstWater = true;
				for (Deferred draw : DEFERRED) {
					SeamFaces.setWorking(draw.face);
					drawOrder = draw.order;
					system.renderOpaque(draw.viewport, draw.depth, draw.color);
					firstWater = false;
				}
			}
		} finally {
			laterFace = false;
			drawOrder = -1;
			waterHeld = false;
			waterPass = false;
			SeamFaces.setWorking(-1);
			DEFERRED.clear();
			drawingDeferred = false;
		}
	}

	/**
	 * Voxy 绘制它在上一帧中为某个视口构建的列表，然后更新其几何体并再次构建
	 * 列表。帧中的第一个面会更新几何体，因此之后的面在上一帧构建的列表
	 * 可能指向已改变的几何体，在区块加载期间会有一帧在天空中绘制出错乱的细节层级。
	 * 之后的面不更新几何体，并且只在重新构建列表后才绘制它。
	 */
	public static boolean laterFace() {
		return laterFace;
	}

	/**
	 * 使用光影包时，光影包会把细节层级的水绘制在其后方陆地的颜色之上，之后
	 * 在 Voxy 半透明深度中水的深度比陆地深度更近的地方找到水。Voxy 在每个
	 * 半透明通道之前把其不透明深度复制到半透明深度上。当每个面在其陆地之后立即绘制水时，
	 * 之后的面会把陆地画在先前面的水上，而复制会清除那片水的深度，
	 * 于是棱对面的陆地看起来像在水下。因此各面先绘制所有面的陆地，然后在
	 * 第二个通道中绘制所有面的水。在第一个通道中返回 true，此时水需要等待。
	 */
	public static boolean holdWater(Object pipeline) {
		if (!drawingDeferred || waterPass || !(pipeline instanceof me.cortex.voxy.client.core.IrisVoxyRenderPipeline)) {
			return false;
		}
		waterHeld = true;
		return true;
	}

	/** {@link #holdWater} 的第二个通道，只绘制水。 */
	public static boolean waterPass() {
		return waterPass;
	}

	/** 第二个通道的第一个面，它把所有面的不透明深度复制到半透明深度上。 */
	public static boolean firstWater() {
		return firstWater;
	}

	/** {@code order} 是该面在地形绘制序列中的位置，也是其深度在 {@link #SNAPSHOTS} 中的位置。 */
	private record Deferred(int face, Viewport<?> viewport, int depth, int color, int order) {}

	private static void freeDepthCopy() {
		if (depthCopy != 0) {
			GL45C.glDeleteTextures(depthCopy);
			depthCopy = 0;
		}
		for (int i = 0; i < SNAPSHOTS.length; i++) {
			if (SNAPSHOTS[i] != 0) {
				GL45C.glDeleteTextures(SNAPSHOTS[i]);
				SNAPSHOTS[i] = 0;
			}
		}
	}

	/**
	 * Voxy 为当前面加载的顶层节点环。Voxy 在存储中围绕相机加载一个环，
	 * 但各个面在存储中沿 +X 排列，从棱处看，下一个面的相机相距整整一个面区域。
	 * 位于该行中间的环只有在小立方体上才能覆盖每个面。每个面围绕自己的相机获得
	 * 自己的环，这些环共享 Voxy 的节点：节点随第一个持有它的环加载，随最后一个
	 * 持有它的环卸载。不在立方体中时返回 null。
	 */
	public static @Nullable RenderDistanceTracker ring(RenderDistanceTracker main) {
		if (!active()) {
			return null;
		}
		VoxyRenderDistanceTrackerAccessor source = (VoxyRenderDistanceTrackerAccessor) main;
		if (ringsOf != main) {
			java.util.Arrays.fill(RINGS, null);
			RING_NODES.clear();
			ringsOf = main;
		}
		int face = SeamFaces.currentFace();
		if (RINGS[face] == null) {
			LongConsumer add = source.cubism$add(), remove = source.cubism$remove();
			RINGS[face] = new RenderDistanceTracker(source.cubism$processRate(), source.cubism$minSec(), source.cubism$maxSec(), node -> {
				if (RING_NODES.addTo(node, 1) == 0) {
					add.accept(node);
				}
			}, node -> {
				int held = RING_NODES.get(node);
				if (held > 1) {
					RING_NODES.put(node, held - 1);
				} else if (held == 1) {
					RING_NODES.remove(node);
					remove.accept(node);
				}
			});
		}
		RINGS[face].setRenderDistance(source.cubism$renderDistance());
		return RINGS[face];
	}

	private static final ThreadLocal<Boolean> SKIP_STORE = ThreadLocal.withInitial(() -> false);

	/** {@link #fillPastWedge} 在此线程上最后看到的区段是否不应存储。 */
	public static boolean willSkipStore() {
		return SKIP_STORE.get();
	}

	/** {@link #fillPastWedge} 在此线程上最后看到的区段是否保持 Voxy 之前存储的样子，并清除该标记。 */
	public static boolean skipStore() {
		boolean skip = SKIP_STORE.get();
		SKIP_STORE.set(false);
		return skip;
	}

	/**
	 * 用拥有这些体素的面的水填充区段中超出其面楔形的体素，否则
	 * 用该面沿对角线镜像的方块填充；若镜像未加载，则用所有者的真实方块
	 * 填充。所有者未加载时，Voxy 之前存储过的区段不会再次存储，参见 {@link #skipStore}。面的区域
	 * 在其楔形之外只有空气，因此 Voxy 会沿对角线绘制地面的切面。该面的绘制
	 * 会把这些体素裁掉。
	 * 这在 Voxy 线程上运行并读取客户端关卡，就像 Sodium 的网格生成器在其线程中所做的那样。
	 */
	public static VoxelizedSection fillPastWedge(VoxelizedSection section, Mapper mapper) {
		SeamLayout layout = SeamClient.layout;
		ClientLevel level = Minecraft.getInstance().level;
		if (layout == null || level == null) {
			return section;
		}
		int bx = section.x << 4, by = section.y << 4, bz = section.z << 4;
		if (insideWedge(layout, section.x, section.y, section.z)) {
			return section;
		}
		LayerLightEventListener sky = level.getLightEngine().getLayerListener(LightLayer.SKY);
		LayerLightEventListener block = level.getLightEngine().getLayerListener(LightLayer.BLOCK);
		long[] data = section.section;
		int[] owner = new int[3];
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(), beside = new BlockPos.MutableBlockPos();
		int nonAir = 0;
		int ox = layout.inRegion(bx + 8, bz + 8) ? layout.offsetX(layout.faceIndexAt(bx + 8)) : 0;
		int stored = -1;
		try (Stored voxy = new Stored()) {
			for (int i = 0; i < 4096; i++) {
				int x = bx + (i & 15), y = by + (i >> 8 & 15), z = bz + (i >> 4 & 15);
				if (layout.insideWedge(x, y, z)) {
					if (!Mapper.isAir(data[i])) {
						nonAir++;
					}
					continue;
				}
				// Voxy 会在 Sodium 卸载区块时再次存储它，而此时下一个面往往已经不在了。没有它时的填充
				// 只是一种猜测，每次都不一样，还会覆盖掉好的结果：沿对角线的接缝和台阶时隐时现。
				// 当下一个面加载时，reingestAcrossSeam 会再次存储该区段。Voxy 尚无方块数据的
				// 区段则采用猜测：如果省略，它会显示为一个洞，旁边的体素会显示为暗色。
				// 所有者还需要其光照：在光照到达之前填充的体素光照为 0，本面中朝向它的
				// 各个面会一直是黑的，直到该区块再次被存储。
				boolean owned = layout.ownerStorage(x, y, z, owner);
				boolean known = owned && loaded(level, owner[0] >> 4, owner[2] >> 4)
					&& level.getLightEngine().lightOnInColumn(SectionPos.getZeroNode(owner[0] >> 4, owner[2] >> 4));
				// 客户端上没有所有者时，Voxy 往往已经持有它：Voxygen 会存储客户端从未
				// 加载的区块。在下一个面于对角线处更低的地方，镜像会猜测为实心，那个面就省略了旁边的
				// 侧面，天空便透过沿接缝的洞显示出来。
				boolean fromVoxy = !known && owned && voxy.read(owner[0], owner[1], owner[2]);
				int lit = fromVoxy ? Mapper.getLightId(voxy.voxel) : -1;
				if (!known && !fromVoxy) {
					if (stored < 0) {
						stored = storedBefore(section.x, section.y, section.z) ? 1 : 0;
					}
					if (stored == 1) {
						SKIP_STORE.set(true);
						return section;
					}
				}
				// 在接缝对面的真实方块是水的地方，本面地面紧邻它的侧面会显示，而 Voxy
				// 只在开放体素旁边绘制侧面。使用镜像时，紧邻下一个面海洋的侧面被隐藏，
				// 沿对角线留下缝隙。不采用空气：下一个面的天空从本面海洋的顶层开始，
				// 该层的侧面会沿对角线呈台阶状显示。
				BlockState state = known ? level.getBlockState(pos.set(owner[0], owner[1], owner[2]))
					: fromVoxy && !Mapper.isAir(voxy.voxel) ? mapper.getBlockStateFromBlockId(Mapper.getBlockId(voxy.voxel)) : Blocks.AIR.defaultBlockState();
				if (!known) {
					pos.set(x, y, z);
				}
				if (!state.isSolidRender() && !state.getFluidState().isEmpty()) {
					data[i] = voxel(mapper, lit, sky, block, pos, state.getFluidState().createLegacyBlock(), data[i]);
					nonAir++;
					continue;
				}
				// 所有者下方的方块可能是对角线上的方块，它属于本面，因此所有者是本面海洋
				// 上方的空气。Voxy 会沿对角线把水面以下水的侧面绘制成台阶状。
				// 楔形中上方有水的水旁边的体素会采用那片水，就像 SeamStates.fluidBeside 为 Sodium 所做的那样。
				// 顶层保留其侧面：那是棱对面海洋的边缘。
				if (state.isAir()) {
					long near = 0;
					for (int d = 0; d < 4 && near == 0; d++) {
						int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = z + (d == 2 ? 1 : d == 3 ? -1 : 0);
						if (layout.insideWedge(nx, y, nz) && fluidAt(level, mapper, data, bx, by, bz, nx, y, nz) && fluidAt(level, mapper, data, bx, by, bz, nx, y + 1, nz)) {
							near = nx - bx >= 0 && nx - bx < 16 && nz - bz >= 0 && nz - bz < 16 ? data[(y - by) << 8 | (nz - bz) << 4 | (nx - bx)]
								: voxel(mapper, sky, block, beside.set(nx, y, nz), level.getFluidState(beside).createLegacyBlock(), data[i]);
						}
					}
					if (near != 0) {
						data[i] = near;
						nonAir++;
						continue;
					}
				}
				// 在接缝对面的真实方块是开放的地方，楔形中紧邻它的侧面会显示。本面地面的镜像
				// 在本面于对角线处升高的任何地方都是实心的，Voxy 便省略了那个侧面：沿棱
				// 出现一道缝。不是完整立方体的方块保持其自身面的朝向，因此在这里是空气。
				if ((known || fromVoxy) && !state.isSolidRender()) {
					data[i] = voxel(mapper, lit, sky, block, pos, Blocks.AIR.defaultBlockState(), data[i]);
					continue;
				}
				// 该体素沿对角线的镜像，位于同一个面的楔形中。Voxy 的粗糙层级会合并对角线
				// 两侧的体素，而裁剪会把合并后的体素保留在面这一侧。若使用接缝对面的真实方块，
				// 下一个面的海底会沿接缝显示在本面的水上。
				int lx = x - ox, ly = y - layout.centerY;
				boolean alongX = Math.abs(lx) >= Math.abs(z);
				int mx = alongX ? ox + (lx >= 0 ? ly : -ly) : x;
				int mz = alongX ? z : (z >= 0 ? ly : -ly);
				int my = layout.centerY + (alongX ? Math.abs(lx) : Math.abs(z));
				if (mx - bx >= 0 && mx - bx < 16 && my - by >= 0 && my - by < 16 && mz - bz >= 0 && mz - bz < 16 && layout.insideWedge(mx, my, mz)) {
					data[i] = data[(my - by) << 8 | (mz - bz) << 4 | (mx - bx)];
				} else {
					boolean mirrored = loaded(level, mx >> 4, mz >> 4) && layout.insideWedge(mx, my, mz);
					if (mirrored) {
						state = level.getBlockState(pos.set(mx, my, mz));
					}
					if (!state.isSolidRender() && state.getFluidState().isEmpty()) {
						// 不是完整立方体的方块保持其自身面的朝向，这里会对其进行旋转。
						state = Blocks.AIR.defaultBlockState();
					}
					data[i] = voxel(mapper, sky, block, pos, state, data[i]);
					// 没有所有者和镜像时，pos 就是体素自身的位置，客户端在楔形之外那里没有天空光照。
					// 那里的空气光照为 0，旁边的地面会显示一个黑色的面，直到该区段被再次
					// 存储。沿对角线的开放体素大多位于天空之下。
					if (!known && !fromVoxy && !mirrored) {
						data[i] = Mapper.withLight(data[i], 15);
					}
				}
				if (!Mapper.isAir(data[i])) {
					nonAir++;
				}
			}
		}
		section.lvl0NonAirCount = nonAir;
		return section;
	}

	/** 区块区段 {@code sx sy sz} 是否完全位于其面的楔形之内。楔形是凸的，所以看它的角点即可。 */
	private static boolean insideWedge(SeamLayout layout, int sx, int sy, int sz) {
		for (int c = 0; c < 8; c++) {
			if (!layout.insideWedge((sx << 4) + (c & 1) * 15, (sy << 4) + (c >> 1 & 1) * 15, (sz << 4) + (c >> 2) * 15)) {
				return false;
			}
		}
		return true;
	}

	/** 读取 Voxy 持有的 0 级体素，用于客户端没有所有者的填充。一次只持有一个区段。 */
	private static final class Stored implements AutoCloseable {
		private final @Nullable WorldEngine engine;
		private @Nullable WorldSection held;
		private long heldKey = Long.MIN_VALUE;
		private final Long2ByteOpenHashMap filled = new Long2ByteOpenHashMap();
		/** 上一次 {@link #read} 找到的体素。 */
		long voxel;

		Stored() {
			VoxyRenderSystem system = IVoxyRenderSystemHolder.getNullable();
			this.engine = system == null ? null : system.getEngine();
			this.filled.defaultReturnValue((byte) -1);
		}

		/** Voxy 是否持有 {@code x y z} 所在的区块区段，从而也持有 {@code x y z} 的 {@link #voxel}。 */
		boolean read(int x, int y, int z) {
			if (this.engine == null) {
				return false;
			}
			long key = SectionPos.asLong(x >> 5, y >> 5, z >> 5);
			if (key != this.heldKey) {
				this.close();
				this.held = this.engine.acquireIfExists(0, x >> 5, y >> 5, z >> 5);
				this.heldKey = key;
			}
			if (this.held == null) {
				return false;
			}
			long[] data = this.held._unsafeGetRawDataArray();
			long sub = SectionPos.asLong(x >> 4, y >> 4, z >> 4);
			byte has = this.filled.get(sub);
			if (has < 0) {
				has = 0;
				for (int i = 0; i < 4096 && has == 0; i++) {
					// Voxy 会连同光照存储开放的空气，因此只有它从未存储过的区段，或没有光照的区段，才会全部为 0。
					if (data[WorldSection.getIndex((x & 16) + (i & 15), (y & 16) + (i >> 8), (z & 16) + (i >> 4 & 15))] != 0) {
						has = 1;
					}
				}
				this.filled.put(sub, has);
			}
			if (has == 0) {
				return false;
			}
			this.voxel = data[WorldSection.getIndex(x & 31, y & 31, z & 31)];
			return true;
		}

		@Override
		public void close() {
			if (this.held != null) {
				this.held.release();
				this.held = null;
			}
			this.heldKey = Long.MIN_VALUE;
		}
	}

	/**
	 * 对 Voxy 因只含空气且没有光照而存储为 0 的区段，填充其楔形之外的部分。没有光照层时
	 * 那里的天空光照是满的，但 Voxy 存储的光照为 0，而填充从未运行：旁边的地面显示出黑色的面。
	 */
	public static VoxelizedSection fillZero(VoxelizedSection section) {
		SeamLayout layout = SeamClient.layout;
		VoxyRenderSystem system = IVoxyRenderSystemHolder.getNullable();
		if (layout == null || system == null || insideWedge(layout, section.x, section.y, section.z)) {
			return section;
		}
		Mapper mapper = system.getEngine().getMapper();
		java.util.Arrays.fill(section.section, 0, 4096, Mapper.airWithLight(15));
		fillPastWedge(section, mapper);
		if (!willSkipStore()) {
			WorldVoxilizedSectionMipper.mipSection(section, mapper);
		}
		return section;
	}

	private static final ThreadLocal<VoxelizedSection> REFILL = ThreadLocal.withInitial(VoxelizedSection::createEmpty);

	/**
	 * 重新填充其他面的区段中超出楔形的体素，这些体素的所有者位于 Voxy 刚刚存储的
	 * {@code section} 中。在此之前填充时它们采用了猜测，而只要客户端从未加载它们，就没有任何东西再次存储它们。
	 */
	public static void refillAcrossSeam(WorldEngine world, VoxelizedSection section) {
		SeamLayout layout = SeamClient.layout;
		int x0 = section.x << 4, y0 = section.y << 4, z0 = section.z << 4;
		if (layout == null || !layout.inRegion(x0 + 8, z0 + 8)) {
			return;
		}
		int face = layout.faceIndexAt(x0 + 8);
		LongOpenHashSet sections = new LongOpenHashSet();
		int[] cube = new int[3], other = new int[3];
		for (int c = 0; c < 8; c++) {
			layout.toCube(face, x0 + (c & 1) * 15, y0 + (c >> 1 & 1) * 15, z0 + (c >> 2) * 15, cube);
			for (int g = 0; g < FACES; g++) {
				if (g == face) {
					continue;
				}
				layout.toStorage(g, cube[0], cube[1], cube[2], other);
				int dx = Math.abs(other[0] - layout.offsetX(g)), dy = other[1] - layout.centerY, dz = Math.abs(other[2]);
				if (layout.inRegion(other[0], other[2]) && layout.faceIndexAt(other[0]) == g && dy >= Math.max(dx, dz) - 32) {
					sections.add(SectionPos.asLong(other[0] >> 4, other[1] >> 4, other[2] >> 4));
				}
			}
		}
		Mapper mapper = world.getMapper();
		for (long key : sections) {
			int sx = SectionPos.x(key), sy = SectionPos.y(key), sz = SectionPos.z(key);
			if (insideWedge(layout, sx, sy, sz)) {
				continue;
			}
			WorldSection stored = world.acquireIfExists(0, sx >> 1, sy >> 1, sz >> 1);
			if (stored == null) {
				continue;
			}
			VoxelizedSection refill = REFILL.get().setPosition(sx, sy, sz);
			boolean any = false;
			try {
				long[] data = stored._unsafeGetRawDataArray();
				int ax = (sx & 1) << 4, ay = (sy & 1) << 4, az = (sz & 1) << 4;
				for (int i = 0; i < 4096; i++) {
					refill.section[i] = data[WorldSection.getIndex(ax + (i & 15), ay + (i >> 8), az + (i >> 4 & 15))];
					any |= !Mapper.isAir(refill.section[i]);
				}
			} finally {
				stored.release();
			}
			// Voxy 从未存储过的区段没有需要重新填充的内容。
			if (!any) {
				continue;
			}
			fillPastWedge(refill, mapper);
			if (!skipStore()) {
				WorldVoxilizedSectionMipper.mipSection(refill, mapper);
				WorldUpdater.insertUpdate(world, refill);
			}
		}
	}

	/**
	 * 客户端是否持有区块 {@code x z}。ClientLevel.hasChunk 对每个区块都为 true，因此填充会把
	 * Voxygen 存储的远处区块视为已知，并把其对面的下一个面当作空气：海洋会沿对角线呈台阶状显示。
	 */
	private static boolean loaded(ClientLevel level, int x, int z) {
		return level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false) != null;
	}

	/** {@code x y z} 处是否有流体；若该位置位于区段内则从区段读取，否则从客户端读取。 */
	private static boolean fluidAt(ClientLevel level, Mapper mapper, long[] data, int bx, int by, int bz, int x, int y, int z) {
		if (x - bx >= 0 && x - bx < 16 && y - by >= 0 && y - by < 16 && z - bz >= 0 && z - bz < 16) {
			long voxel = data[(y - by) << 8 | (z - bz) << 4 | (x - bx)];
			return !Mapper.isAir(voxel) && !mapper.getBlockStateFromBlockId(Mapper.getBlockId(voxel)).getFluidState().isEmpty();
		}
		return loaded(level, x >> 4, z >> 4) && !level.getFluidState(new BlockPos(x, y, z)).isEmpty();
	}

	/** Voxy 是否已经持有区块区段 {@code x y z} 的方块，来自之前的访问或会话。 */
	public static boolean storedBefore(int x, int y, int z) {
		VoxyRenderSystem system = IVoxyRenderSystemHolder.getNullable();
		WorldSection stored = system == null ? null : system.getEngine().acquireIfExists(0, x >> 1, y >> 1, z >> 1);
		if (stored == null) {
			return false;
		}
		try {
			long[] data = stored._unsafeGetRawDataArray();
			int sx = (x & 1) << 4, sy = (y & 1) << 4, sz = (z & 1) << 4;
			for (int i = 0; i < 4096; i++) {
				if (!Mapper.isAir(data[WorldSection.getIndex(sx + (i & 15), sy + (i >> 8), sz + (i >> 4 & 15))])) {
					return true;
				}
			}
			return false;
		} finally {
			stored.release();
		}
	}

	/**
	 * 调试用，供 {@code /cubevoxy voxel} 使用：Voxy 在 {@code x y z} 及其旁边六个位置持有的体素，以及
	 * 客户端在那里的内容，以及在楔形之外由 {@link #fillPastWedge} 读取的所有者。
	 */
	public static java.util.List<String> describe(int x, int y, int z) {
		java.util.List<String> lines = new java.util.ArrayList<>();
		VoxyRenderSystem system = IVoxyRenderSystemHolder.getNullable();
		SeamLayout layout = SeamClient.layout;
		ClientLevel level = Minecraft.getInstance().level;
		if (system == null || layout == null || level == null) {
			lines.add("No Voxy, cube or level");
			return lines;
		}
		Mapper mapper = system.getEngine().getMapper();
		int[] owner = new int[3];
		for (int d = -1; d < 6; d++) {
			Direction direction = d < 0 ? null : Direction.from3DDataValue(d);
			int px = x + (direction == null ? 0 : direction.getStepX()), py = y + (direction == null ? 0 : direction.getStepY());
			int pz = z + (direction == null ? 0 : direction.getStepZ());
			StringBuilder line = new StringBuilder((direction == null ? "here" : direction.getSerializedName()) + " " + px + " " + py + " " + pz + ": ");
			WorldSection section = system.getEngine().acquireIfExists(0, px >> 5, py >> 5, pz >> 5);
			if (section == null) {
				line.append("voxy none");
			} else {
				try {
					long voxel = section._unsafeGetRawDataArray()[WorldSection.getIndex(px & 31, py & 31, pz & 31)];
					int light = Mapper.getLightId(voxel);
					String block = Mapper.isAir(voxel) ? "air" : mapper.getBlockStateFromBlockId(Mapper.getBlockId(voxel)).getBlock().getDescriptionId();
					line.append("voxy ").append(block).append(" sky ").append(light & 15).append(" block ").append(light >> 4 & 15);
				} finally {
					section.release();
				}
			}
			BlockPos pos = new BlockPos(px, py, pz);
			if (loaded(level, px >> 4, pz >> 4)) {
				line.append(" | client ").append(level.getBlockState(pos).getBlock().getDescriptionId())
					.append(" sky ").append(level.getBrightness(LightLayer.SKY, pos)).append(" block ").append(level.getBrightness(LightLayer.BLOCK, pos));
			} else {
				line.append(" | client not loaded");
			}
			if (!layout.insideWedge(px, py, pz)) {
				line.append(" | past wedge");
				if (layout.ownerStorage(px, py, pz, owner)) {
					BlockPos at = new BlockPos(owner[0], owner[1], owner[2]);
					line.append(", owner ").append(owner[0]).append(' ').append(owner[1]).append(' ').append(owner[2]);
					if (loaded(level, owner[0] >> 4, owner[2] >> 4)) {
						line.append(' ').append(level.getBlockState(at).getBlock().getDescriptionId())
							.append(" sky ").append(level.getBrightness(LightLayer.SKY, at))
							.append(" light on ").append(level.getLightEngine().lightOnInColumn(SectionPos.getZeroNode(owner[0] >> 4, owner[2] >> 4)));
					} else {
						line.append(" not loaded");
					}
				}
			}
			lines.add(line.toString());
		}
		return lines;
	}

	/** {@code state} 的体素，若 {@code lit} 非负则使用光照 {@code lit}，否则使用 {@code pos} 处的光照。 */
	private static long voxel(Mapper mapper, int lit, LayerLightEventListener sky, LayerLightEventListener block, BlockPos pos, BlockState state, long biomeOf) {
		return lit < 0 ? voxel(mapper, sky, block, pos, state, biomeOf) : Mapper.composeMappingId((byte) lit, mapper.getIdForBlockState(state), Mapper.getBiomeId(biomeOf));
	}

	/** {@code pos} 处 {@code state} 的体素，带有其光照以及 {@code biomeOf} 的生物群系。 */
	private static long voxel(Mapper mapper, LayerLightEventListener sky, LayerLightEventListener block, BlockPos pos, BlockState state, long biomeOf) {
		int light = Math.min(15, sky.getLightValue(pos)) | Math.min(15, block.getLightValue(pos)) << 4;
		return Mapper.composeMappingId((byte) light, mapper.getIdForBlockState(state), Mapper.getBiomeId(biomeOf));
	}

	/**
	 * 让 Voxy 重新存储其他面的区块，这些区块中超出楔形的体素是从刚刚加载的区块填充的，
	 * 参见 {@link #fillPastWedge}。这些体素位于其自身面对角线上的某个区段内。
	 */
	public static void reingestAcrossSeam(ClientLevel level, int chunkX, int chunkZ) {
		SeamLayout layout = SeamClient.layout;
		int x0 = chunkX << 4, z0 = chunkZ << 4;
		if (layout == null || !layout.inRegion(x0 + 8, z0 + 8)) {
			return;
		}
		int face = layout.faceIndexAt(x0 + 8);
		LongOpenHashSet chunks = new LongOpenHashSet();
		int[] cube = new int[3], other = new int[3];
		for (int y = level.getMinY(); y <= level.getMaxY(); y += 16) {
			for (int c = 0; c < 8; c++) {
				layout.toCube(face, x0 + (c & 1) * 15, y + (c >> 1 & 1) * 15, z0 + (c >> 2) * 15, cube);
				for (int g = 0; g < FACES; g++) {
					if (g == face) {
						continue;
					}
					layout.toStorage(g, cube[0], cube[1], cube[2], other);
					int dx = Math.abs(other[0] - layout.offsetX(g)), dy = other[1] - layout.centerY, dz = Math.abs(other[2]);
					if (layout.inRegion(other[0], other[2]) && layout.faceIndexAt(other[0]) == g && dy >= Math.max(dx, dz) - 32) {
						chunks.add(ChunkPos.pack(other[0] >> 4, other[2] >> 4));
					}
				}
			}
		}
		// 在 Sodium 中，区块及其相邻区块都有了方块和光照后才算就绪。若在光照到达之前
		// 就被存储，接缝对面的区块会是暗的，并一直保持暗色，直到其中某个方块发生变化。Voxy 会在它
		// 就绪时自行存储它。
		LongCollection ready = ChunkTrackerHolder.get(level).getReadyChunks();
		for (long key : chunks) {
			LevelChunk chunk = ready.contains(key) ? level.getChunkSource().getChunk(ChunkPos.getX(key), ChunkPos.getZ(key), ChunkStatus.FULL, false) : null;
			if (chunk != null) {
				VoxelIngestService.tryAutoIngestChunk(chunk);
			}
		}
	}
}
