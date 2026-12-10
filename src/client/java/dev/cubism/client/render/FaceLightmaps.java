package dev.cubism.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.iris.CubeShaderPatch;
import dev.cubism.client.compat.sodium.FaceLightBlend;
import dev.cubism.client.compat.sodium.SeamFaces;
import dev.cubism.cube.SeamLayout;
import java.util.function.BiConsumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.state.LightmapRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/**
 * 原版的光照贴图是整帧共用的一张纹理，按相机下方的本地时间读取。立方体的各面本地时间不同，
 * 因此每个面都有自己的光照贴图，在面的中央读取，并在该面的地形和细节层级绘制时绑定。
 * 地形着色器在对角线处混合它们，因此越过棱看到的面拥有自己的光照，例如夜晚时棱另一侧的白天。
 * 实体、方块实体和粒子从 {@link #stacked} 中获取其所在面的光照贴图，参见 {@link #tag}。
 */
public final class FaceLightmaps {
	private static final int FACES = SeamLayout.FACES.length;
	private static final Lightmap[] MAPS = new Lightmap[FACES];
	private static final LightmapRenderState[] STATES = new LightmapRenderState[FACES];
	private static final EnvironmentAttributeProbe[] PROBES = new EnvironmentAttributeProbe[FACES];
	private static final boolean[] PENDING = new boolean[FACES];
	private static boolean ready, rendering, features;
	/** 棱另一侧面的权重，从 0 到二分之一，存放在 sample_lightmap.glsl 读取的 5 个位中。 */
	private static final int WEIGHT_STEPS = 31;
	/** 在 {@link #rendering} 期间正在绘制其光照贴图的面。 */
	private static int drawing;
	/** 供原版着色器使用的光照贴图，每张 16 行，按 {@link #slot} 的顺序排列。 */
	private static @Nullable GpuTexture stacked;
	private static @Nullable GpuTextureView stackedView;
	/** 光照贴图提取器读取某个面时，相机交给它的探针。 */
	private static @Nullable EnvironmentAttributeProbe override;

	private FaceLightmaps() {}

	public static @Nullable EnvironmentAttributeProbe probeOverride() {
		return override;
	}

	public static boolean extracting() {
		return override != null;
	}

	/** 在提取器填充相机状态之后调用。{@code fill} 读取一个状态，使用它从相机获得的探针。 */
	public static void extract(ClientLevel level, LightmapRenderState camera, BiConsumer<LightmapRenderState, EnvironmentAttributeProbe> fill) {
		SeamLayout layout = SeamLayout.of(level);
		// 光影包绘制地形时不在对角线处混合，因此在那里面会在棱处突变为自己的光照。
		// 在地面上各面保持相机的光照，并随着进入轨道转为自己的光照。
		float own = SeamClient.IRIS && CubeShaderPatch.packInUse() ? CubeSky.orbit() : 1.0F;
		ready = false;
		if (layout == null || own <= 0.0F) {
			return;
		}
		for (int f = 0; f < FACES; f++) {
			if (PROBES[f] == null) {
				PROBES[f] = new EnvironmentAttributeProbe();
				STATES[f] = new LightmapRenderState();
			}
			// 面顶部的中央：那里的表面具有该面的本地时间。
			PROBES[f].tick(level, new Vec3(layout.offsetX(f) + 0.5, layout.centerY + layout.radius, 0.5));
			override = PROBES[f];
			try {
				fill.accept(STATES[f], PROBES[f]);
			} finally {
				override = null;
			}
			LightmapRenderState state = STATES[f];
			state.skyFactor = Mth.lerp(own, camera.skyFactor, state.skyFactor);
			state.skyLightColor = lerp(own, camera.skyLightColor, state.skyLightColor);
			state.ambientColor = lerp(own, camera.ambientColor, state.ambientColor);
			// 面的其他所有内容都与相机的相同。
			state.blockFactor = camera.blockFactor;
			state.blockLightTint = camera.blockLightTint;
			state.brightness = camera.brightness;
			state.darknessEffectScale = camera.darknessEffectScale;
			state.nightVisionEffectIntensity = camera.nightVisionEffectIntensity;
			state.nightVisionColor = camera.nightVisionColor;
			state.bossOverlayWorldDarkening = camera.bossOverlayWorldDarkening;
			state.needsUpdate = true;
			PENDING[f] = true;
		}
		ready = true;
	}

	private static Vector3fc lerp(float t, Vector3fc from, Vector3fc to) {
		return new Vector3f(Mth.lerp(t, from.x(), to.x()), Mth.lerp(t, from.y(), to.y()), Mth.lerp(t, from.z(), to.z()));
	}

	/**
	 * 在一张光照贴图绘制完成后调用：将其复制到 {@link #stacked} 中对应的行，并在相机的光照贴图绘制完成后
	 * 绘制各面的光照贴图。
	 */
	public static void rendered(GpuTexture texture) {
		if (!ready) {
			return;
		}
		var device = RenderSystem.getDevice();
		if (stacked == null) {
			stacked = device.createTexture("Cubism face lightmaps", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
				GpuFormat.RGBA8_UNORM, Lightmap.TEXTURE_SIZE, Lightmap.TEXTURE_SIZE * slot(FACES, 0), 1, 1);
			stackedView = device.createTextureView(stacked);
		}
		// 在 OpenGL 下复制需要 GlCommandEncoderMixin，否则原版会以偏移把它绘制到错误的位置。
		if (rendering) {
			copyFace(texture, drawing);
		} else {
			copy(texture, 0);
		}
		render();
	}

	/**
	 * 位于 {@code x y z} 的实体、方块实体或粒子的光照，并在光照未占用的位中附带原版着色器所需的信息，
	 * 以便像地形向对角线混合那样在 {@link #stacked} 中进行混合（参见 TerrainShaderPatch）。
	 * 在天空光照之上：其所在面，以及 x 和 z 上较近的棱是否为 -x 或 -z 处的棱。在方块光照和天空光照
	 * 的顶部之上：越过这两条棱的面的权重，各 5 位。光影包会读取自己的光照，因此在那里保持原样。
	 * 被原版重新打包的光照会丢失这些信息，并采用相机的光照。
	 */
	public static int tag(int lightCoords, double x, double y, double z) {
		return tagging() ? tagTerrain(lightCoords, x, y, z) : lightCoords;
	}

	/**
	 * 原版地形某个顶点的光照，按 {@link #tag} 中的方式标记。网格会在帧与帧之间保留它，而只有一行的
	 * 光照贴图只读取光照位，因此无论各面的光照贴图是否就绪，它都会被标记。
	 */
	public static int tagTerrain(int lightCoords, double x, double y, double z) {
		SeamLayout layout = SeamClient.layout;
		int bx = Mth.floor(x), bz = Mth.floor(z);
		if (layout == null || !layout.inRegion(bx, bz)) {
			return lightCoords;
		}
		int face = layout.faceIndexAt(bx);
		double lx = x - layout.offsetX(face), ly = y - layout.centerY;
		int xSide = lx >= 0 ? 0 : 1, zSide = z >= 0 ? 0 : 1;
		int wx = weight(layout, face, xSide, ly - Math.abs(lx)), wz = weight(layout, face, 2 + zSide, ly - Math.abs(z));
		return lightCoords & 0x00FF00FF | face + 1 << 24 | xSide << 27 | zSide << 28
			| wx << 8 | (wz & 7) << 13 | (wz >> 3) << 29;
	}

	/** 在对角线上方 {@code height} 处越过某一侧的面的权重：二分之一对应 {@link #WEIGHT_STEPS}。 */
	private static int weight(SeamLayout layout, int face, int side, double height) {
		if (height >= FaceLightBlend.WIDTH || neighbor(layout, face, side) < 0) {
			return 0;
		}
		return (int) Math.round((1.0 - Mth.clamp(height / FaceLightBlend.WIDTH, 0.0, 1.0)) * WEIGHT_STEPS);
	}

	/** {@link #stacked} 中放置某个面光照贴图的行：它自己的，以及它所越过的每个面的那一侧。 */
	private static void copyFace(GpuTexture texture, int face) {
		SeamLayout layout = SeamClient.layout;
		copy(texture, slot(face, 0));
		if (layout == null) {
			return;
		}
		for (int other = 0; other < FACES; other++) {
			for (int side = 0; side < 4; side++) {
				if (neighbor(layout, other, side) == face) {
					copy(texture, slot(other, side + 1));
				}
			}
		}
	}

	/** 槽位 0 是相机的光照贴图；然后对每个面依次是它自己的，以及越过 +X、-X、+Z 和 -Z 的光照贴图。 */
	private static int slot(int face, int part) {
		return 1 + face * 5 + part;
	}

	private static void copy(GpuTexture texture, int slot) {
		int size = Lightmap.TEXTURE_SIZE;
		RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(texture, stacked, 0, 0, slot * size, 0, 0, size, size);
	}

	private static boolean tagging() {
		return ready && stackedView != null && !(SeamClient.IRIS && CubeShaderPatch.packInUse());
	}

	/** 在原版准备一帧的实体、方块实体和粒子时设置，此时它们获得 {@link #stacked}。 */
	public static void preparingFeatures(boolean preparing) {
		features = preparing;
	}

	/** 紧接在相机的光照贴图之后绘制各面的光照贴图。 */
	private static void render() {
		if (rendering || !ready) {
			return;
		}
		rendering = true;
		try {
			for (int f = 0; f < FACES; f++) {
				if (PENDING[f]) {
					if (MAPS[f] == null) {
						MAPS[f] = new Lightmap();
					}
					drawing = f;
					MAPS[f].render(STATES[f]);
					PENDING[f] = false;
				}
			}
		} finally {
			rendering = false;
		}
	}

	public static boolean ready() {
		return ready;
	}

	/**
	 * 在面的存储坐标系中，越过其 +X、-X、+Z 和 -Z 棱的各面的光照贴图，供地形着色器在对角线附近
	 * 向其混合。没有光照贴图的面获得 {@code fallback}。
	 */
	public static GpuTextureView[] neighbors(int face, GpuTextureView fallback) {
		GpuTextureView[] views = {fallback, fallback, fallback, fallback};
		SeamLayout layout = SeamClient.layout;
		if (layout == null || face < 0 || face >= FACES) {
			return views;
		}
		for (int side = 0; side < 4; side++) {
			int other = neighbor(layout, face, side);
			if (other >= 0 && MAPS[other] != null) {
				views[side] = MAPS[other].getTextureView();
			}
		}
		return views;
	}

	/** 在面的存储坐标系中，越过其 +X、-X、+Z 或 -Z 棱的面，或为 -1。 */
	private static int neighbor(SeamLayout layout, int face, int side) {
		int[] m = layout.rotation(face);
		int sign = side % 2 == 0 ? 1 : -1, column = side < 2 ? 0 : 2;
		for (int other = 0; other < FACES; other++) {
			int[] n = layout.rotation(other);
			if (n[1] == sign * m[column] && n[4] == sign * m[3 + column] && n[7] == sign * m[6 + column]) {
				return other;
			}
		}
		return -1;
	}

	/** 某个面的光照贴图；若该面没有，则为 {@code fallback}。 */
	public static GpuTextureView of(int face, GpuTextureView fallback) {
		return !ready || SeamClient.layout == null || face < 0 || face >= FACES || MAPS[face] == null ? fallback : MAPS[face].getTextureView();
	}

	/**
	 * 在请求相机光照贴图的地方，返回当前正在绘制的折叠面的光照贴图；对于实体、方块实体和粒子，返回 {@link #stacked}。
	 * 相机所在面在 Sodium 为地形绑定光照贴图的地方获得其光照贴图（参见 FaceLightBlend）。没有 Sodium 时
	 * 地形也会被标记，因此所有内容都获得 {@link #stacked}：没有标记的光照读取相机所在的行。
	 */
	public static GpuTextureView view(GpuTextureView requested, GpuTextureView camera) {
		if (requested != camera) {
			return requested;
		}
		if (tagging() && (features || !SeamClient.SODIUM)) {
			return stackedView;
		}
		return SeamClient.SODIUM ? of(SeamFaces.working(), requested) : requested;
	}
}
