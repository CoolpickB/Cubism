package dev.cubism.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import net.minecraft.client.renderer.BindGroupLayouts;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.cubism.time.CubeTime;
import dev.cubism.time.CubeTimeLevel;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector2f;
import org.joml.Vector2fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.jspecify.annotations.Nullable;
import java.util.Optional;

/**
 * 立方体的大气：包围圆角立方体的一层壳，在地面处厚，在建筑高度上限处薄。着色器让每条视线穿过这层壳。
 * 视线上的每一小块大气都具有太阳在该处赋予它的时间所对应的原版天空颜色和雾颜色，
 * 因此相邻面上空的天空显示的是该面的白天或黑夜。在视线离开壳的地方，会透出带有星星的太空。
 *
 * <p>相机朝向太阳时，原版用日出和日落的辉光给雾着色。这个朝向会随相机所在的面而变化，
 * 因此这里每一小块大气都在其自身地平线上获得朝向太阳的辉光。
 *
 * <p>颜色来自一张原版一天内时间线的表，每帧在相机处采样，因此生物群系和天气会像原版一样改变颜色。
 * 这里的所有状态仅在渲染线程上使用。
 */
public final class CubeSky {
	private static final int TABLE_SIZE = 96;

	private static final RenderPipeline.Snippet SNIPPET = RenderPipeline.builder(RenderPipelines.MATRICES_FOG_SNIPPET)
		.withVertexShader(Identifier.fromNamespaceAndPath("cubism", "core/air"))
		.withFragmentShader(Identifier.fromNamespaceAndPath("cubism", "core/air"))
		.withBindGroupLayout(BindGroupLayouts.SAMPLER0)
		.withVertexBinding(0, DefaultVertexFormat.POSITION)
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withCull(false)
		.buildSnippet();
	/** 星星下方的黑色太空。 */
	private static final RenderPipeline SPACE = RenderPipelines.register(
		RenderPipeline.builder(SNIPPET)
			.withLocation(Identifier.fromNamespaceAndPath("cubism", "pipeline/space"))
			.withShaderDefine("SPACE")
			.withColorTargetState(ColorTargetState.DEFAULT)
			.build()
	);
	/** 星星上方的大气。其 alpha 表示大气遮住了多少星光。 */
	private static final RenderPipeline AIR = RenderPipelines.register(
		RenderPipeline.builder(SNIPPET)
			.withLocation(Identifier.fromNamespaceAndPath("cubism", "pipeline/air"))
			.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
			.build()
	);
	
	private static final RenderPipeline AIR_OFFSCREEN = RenderPipelines.register(
		RenderPipeline.builder(SNIPPET)
			.withLocation(Identifier.fromNamespaceAndPath("cubism", "pipeline/air_offscreen"))
			.withShaderDefine("OFFSCREEN")
			.withColorTargetState(new ColorTargetState(Optional.empty(), GpuFormat.RGBA16_FLOAT, ColorTargetState.WRITE_ALL))
			.build()
	);
	private static final RenderPipeline AIR_BLIT = RenderPipelines.register(
		RenderPipeline.builder()
			.withLocation(Identifier.fromNamespaceAndPath("cubism", "pipeline/air_blit"))
			.withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
			.withFragmentShader(Identifier.fromNamespaceAndPath("cubism", "core/air_blit"))
			.withBindGroupLayout(BindGroupLayouts.GLOBALS)
			.withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withCull(false)
			.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
			.build()
	);
	private static final Vector4f ZERO_CLEAR = new Vector4f(0.0F, 0.0F, 0.0F, 0.0F);

	private static @Nullable GpuBuffer box;
	private static @Nullable DynamicTexture table;
	private static @Nullable GpuTexture airTarget;
	private static @Nullable GpuTextureView airTargetView;
	private static int airTargetWidth;
	private static int airTargetHeight;
	private static boolean airReady;
	// 表中的颜色每刻最多变化一次。每帧 96 乘 4 次属性采样曾占用
	// 渲染线程的 7%（#19）。
	private static long tableTick = Long.MIN_VALUE;
	private static float tableOrbit;
	private static @Nullable ClientLevel tableLevel;
	private static boolean active;
	private static final Matrix4f FRAME = new Matrix4f();
	private static final Vector3f SUN = new Vector3f();
	private static float radius;
	/** 在此高度范围内，大气从相机下方那个面的大气过渡到整个行星的大气。 */
	private static final double ORBIT_START = 64.0;
	private static final double ORBIT_SPAN = 400.0;
	/** 地面上为 0，远高于大气时为 1：天空在多大程度上是从远处看到的行星的天空。 */
	private static float orbit;
	/** 在面中央读取的天空雾距离，无论相机在何处都相同。 */
	private static float planetSkyEnd = 1.0F;
	/** 在平流层顶部以下为 0，在其上方 {@link #FOG_CLEAR_SPAN} 个方块处或接近通往太空的侧边界时为 1：天气被清除的程度。 */
	private static float fogClear;
	/** 小于相机进入太空（没有天气）时在平流层之上的高度（SeamLayout）。 */
	private static final double FOG_CLEAR_SPAN = 20.0;
	private static double sq(double v) {
		return v * v;
	}
	private static float starMax;
	private static float moonBrightness;

	private static @Nullable Matrix3f celestial;
	private static final Matrix3f TILT = new Matrix3f();
	private static final Vector3f SURFACE_UP = new Vector3f(0.0F, 1.0F, 0.0F);
	private static final Matrix4f CUBE_FROM_FEET = new Matrix4f();
	private static final Vector3f LAST_CUBE_CAMERA = new Vector3f();
	private static final Vector2f PLANE_SCROLL = new Vector2f();
	private static final Vector3f VIEW_UP = new Vector3f(0.0F, 1.0F, 0.0F);
	private static boolean cubeLevel;
	private static float core;
	/** 相机处正午时的天空颜色，即一天中最亮的颜色。 */
	private static final Vector3f DAY_SKY = new Vector3f();
	/** {@link #DAY_SKY} 中最亮的通道。 */
	private static float daySkyMax = 1.0E-4F;
	private static float centerY;

	private CubeSky() {}

	/** 来自上一次提取的相机所在面中的天空坐标系，其各列依次是侧向、太阳和太阳的轴。 */
	public static @Nullable Matrix3f celestial() {
		return celestial;
	}

	/**
	 * 供把太阳放在面坐标系 +Y 周围的光影包使用的天空坐标系。该上方在棱处会转过四分之一圈，
	 * 因此坐标系会倾斜，直到相机下方的表面法线为 +Y。这样太阳的高度角与本地时间一致，
	 * 但在相机跨越棱的地方，太阳会在视野中旋转。
	 */
	public static @Nullable Matrix3f tiltedCelestial() {
		return celestial == null ? null : new Matrix3f(TILT).mul(celestial);
	}

	/** 光影包的阴影贴图沿地面最远能覆盖的距离，超过各预设中最远的阴影距离。 */
	private static final float SHADOW_REACH = 256.0F;
	private static final float REACH_STEP = 8.0F;
	private static final int REACH_DIRECTIONS = 8;

	/**
	 * 打过补丁的光影包从哪个光源投射其唯一的阴影贴图：+1 表示太阳，-1 表示其对面的月亮。光影包按每个点
	 * 自身的时间照亮该点，而由阴影贴图之外另一光源照亮的点读不到阴影。没有阴影的阳光是刺眼的强光，
	 * 而没有阴影的月光几乎看不出来。因此只要阴影贴图覆盖范围内有任何地面被太阳照亮，贴图就保持跟随太阳。
	 * 在棱附近，那是相邻面上的地面，而相邻面可能是白天，相机处却是黑夜。
	 */
	public static float shadowLightSign() {
		if (celestial == null) {
			return 1.0F;
		}
		Vector3f sun = celestial.getColumn(1, new Vector3f());
		Vector3f axis = celestial.getColumn(2, new Vector3f());
		if (packLightIsSun(sun, axis, SURFACE_UP)) {
			return 1.0F;
		}
		// 在相机高度的圆角壳上，沿相机周围的各个方向远离相机行走。
		Matrix3f cubeFromFace = CUBE_FROM_FEET.get3x3(new Matrix3f());
		Matrix3f faceFromCube = new Matrix3f(cubeFromFace).transpose();
		Vector3f camera = CUBE_FROM_FEET.getTranslation(new Vector3f());
		Vector3f up = cubeFromFace.transform(new Vector3f(SURFACE_UP));
		float height = Math.max(camera.distance(clampToCore(camera)), 1.0F);
		Vector3f first = up.cross(Math.abs(up.y) < 0.9F ? new Vector3f(0.0F, 1.0F, 0.0F) : new Vector3f(1.0F, 0.0F, 0.0F), new Vector3f()).normalize();
		Vector3f second = up.cross(first, new Vector3f());
		Vector3f point = new Vector3f();
		Vector3f direction = new Vector3f();
		Vector3f normal = new Vector3f();
		Vector3f faceNormal = new Vector3f();
		for (int i = 0; i < REACH_DIRECTIONS; i++) {
			double angle = i * 2.0 * Math.PI / REACH_DIRECTIONS;
			point.set(camera);
			direction.set(first).mul((float) Math.cos(angle)).fma((float) Math.sin(angle), second);
			for (float walked = REACH_STEP; walked <= SHADOW_REACH; walked += REACH_STEP) {
				point.fma(REACH_STEP, direction);
				Vector3f base = clampToCore(point);
				normal.set(point).sub(base).normalize();
				point.set(base).fma(height, normal);
				direction.fma(-direction.dot(normal), normal).normalize();
				if (packLightIsSun(sun, axis, faceFromCube.transform(normal, faceNormal))) {
					return 1.0F;
				}
			}
		}
		return -1.0F;
	}

	private static Vector3f clampToCore(Vector3f point) {
		return new Vector3f(Mth.clamp(point.x, -core, core), Mth.clamp(point.y, -core, core), Mth.clamp(point.z, -core, core));
	}

	/**
	 * 在相机的面坐标系中，光影包是用太阳还是月亮照亮具有此上方的地面。它按 cubismSunAngle 和
	 * 光影包的 timeAngle 的方式取得时间。光影包在日落后和日出前约 12 度处切换光源，
	 * 而不是在地平线处。
	 */
	private static boolean packLightIsSun(Vector3f sun, Vector3f axis, Vector3f up) {
		double local = Math.acos(Mth.clamp(sun.dot(up) / 0.81649658, -1.0, 1.0));
		if (sun.dot(axis.cross(up, new Vector3f())) < 0.0F) {
			local = -local;
		}
		double d = Mth.frac(local / (2.0 * Math.PI));
		double sunAngle = Mth.frac((2.0 * d + 0.5 - Math.cos(d * Math.PI) * 0.5) / 3.0 + 0.25);
		double tAmin = Mth.frac(sunAngle - 0.033333333);
		double tAlin = tAmin < 0.433333333 ? tAmin * 1.15384615385 : tAmin * 0.882352941176 + 0.117647058824;
		double hA = tAlin > 0.5 ? 1.0 : 0.0;
		double tAfrc = Mth.frac(tAlin * 2.0);
		double tAfrs = tAfrc * tAfrc * (3.0 - 2.0 * tAfrc);
		double tAmix = hA < 0.5 ? 0.3 : -0.1;
		double timeAngle = (tAfrc * (1.0 - tAmix) + tAfrs * tAmix + hA) * 0.5;
		return timeAngle < 0.5325 || timeAngle > 0.9675;
	}

	public static void setCelestial(@Nullable Matrix3f frame) {
		celestial = frame;
	}

	/** 相机下方的单位表面法线，位于相机的面坐标系中。 */
	public static Vector3f surfaceUp() {
		return SURFACE_UP;
	}

	/**
	 * 设置相机所在面上某一点的表面法线。它在每个关卡中都会设置，包括立方体没有太阳的地方，
	 * 因为下界着色器会读取它。在立方体之外，它竖直向上。
	 */
	public static void setSurfaceUp(@Nullable SeamLayout layout, Vec3 body) {
		if (layout == null) {
			SURFACE_UP.set(0.0F, 1.0F, 0.0F);
			return;
		}
		double[] up = CubeTime.surfaceNormal(layout, body.x, body.y, body.z);
		SURFACE_UP.set((float) up[0], (float) up[1], (float) up[2]).normalize();
	}

	/**
	 * 设置从相机所在面的坐标系到立方体坐标系的旋转、立方体坐标系中的相机以及视图的上方。
	 * 它在每个立方体关卡中都会设置，因为下界着色器会读取它。
	 */
	public static void setCubeFrame(SeamLayout layout, Vec3 camera, Vector3fc viewUp) {
		cubeLevel = true;
		VIEW_UP.set(viewUp);
		int face = layout.regionOfX(Mth.floor(camera.x));
		int[] m = layout.rotation(face);
		FRAME.identity();
		for (int row = 0; row < 3; row++) {
			for (int column = 0; column < 3; column++) {
				FRAME.setRowColumn(row, column, m[row * 3 + column]);
			}
		}
		// 围绕立方体的中心，即某个方块的中心（参见 CubeTime.surfaceNormal）。
		double x = camera.x - layout.offsetX(face) - 0.5;
		double y = camera.y - layout.centerY - 0.5;
		double z = camera.z - 0.5;
		Vector3f cube = new Vector3f((float) (m[0] * x + m[1] * y + m[2] * z), (float) (m[3] * x + m[4] * y + m[5] * z), (float) (m[6] * x + m[7] * y + m[8] * z));
		FRAME.setColumn(3, new Vector4f(cube, 1.0F));
		CUBE_FROM_FEET.set(FRAME);
		// 相机的步进，位于旋转到使视图上方为 y 的坐标系中。该坐标系在棱上平滑旋转，
		// 而相机所在面的坐标系在跨越时会立即旋转。传送造成的跳变不计入。
		Vector3f step = cube.sub(LAST_CUBE_CAMERA, new Vector3f());
		if (step.lengthSquared() < 16.0F * 16.0F) {
			FRAME.get3x3(new Matrix3f()).transpose().transform(step);
			new Quaternionf().rotationTo(VIEW_UP, new Vector3f(0.0F, 1.0F, 0.0F)).transform(step);
			PLANE_SCROLL.add(step.x, step.z);
		}
		LAST_CUBE_CAMERA.set(cube);
	}

	/**
	 * 相机在地面上移动了多远，位于旋转到使视图上方为 y 的坐标系中。光影包中位于相机上方某个平面上的效果
	 * 会随之滚动，以取代在跨越时会跳变的相机 x 和 z。
	 */
	public static Vector2fc planeScroll() {
		return PLANE_SCROLL;
	}

	/**
	 * 相机面坐标系中视图的上方，即棱处相机在棱上旋转后的上方。平面效果位于其下方，
	 * 因此它们随视图显示的地面一起旋转。一天中时间的上方在宽得多的范围内旋转。
	 */
	public static Vector3fc viewUp() {
		return VIEW_UP;
	}

	/** 在立方体的每个关卡中（包括下界）为 true，取自上一帧。 */
	public static boolean cubeLevel() {
		return cubeLevel;
	}

	/** 在立方体之外，该平面是平坦的地面，滚动量就是光影包所使用的相机 x 和 z。 */
	public static void setFlatScroll(Vec3 camera) {
		cubeLevel = false;
		VIEW_UP.set(0.0F, 1.0F, 0.0F);
		PLANE_SCROLL.set((float) camera.x, (float) camera.z);
		// 下一个立方体关卡从一次跳变开始，这次跳变不计入。
		LAST_CUBE_CAMERA.set(Float.MAX_VALUE);
	}

	/** 把相机面坐标系中相对相机的位置转换为以中心为原点的立方体坐标。 */
	public static Matrix4f cubeFromFeet() {
		return CUBE_FROM_FEET;
	}

	/** 一个盒子尺寸的一半，该盒子的圆角壳即为立方体上方的等高层。 */
	public static float core() {
		return core;
	}

	public static float centerY() {
		return centerY;
	}

	/** 加载该类，以便在着色器编译之前注册管线。 */
	public static void init() {}

	public static boolean active() {
		return active;
	}

	/** 月亮的亮度：夜晚为满亮度，白天天空中则很暗淡。 */
	public static float moonBrightness() {
		return moonBrightness;
	}

	public static Vector3fc daySky() {
		return DAY_SKY;
	}

	/** 地面上为 0，远高于大气时为 1：相机进入轨道的程度。 */
	public static float orbit() {
		return orbit;
	}

	public static float fogClear() {
		return fogClear;
	}

	/** 立方体坐标系中朝向太阳的方向。 */
	public static Vector3fc sun() {
		return SUN;
	}

	public static float starMax() {
		return starMax;
	}

	private static void fillTable(ClientLevel level, CubeTime.State time, DynamicTexture texture, Vec3 sample, Vec3 planet) {
		float maxStars = 0.0F;
		float maxSky = 1.0E-4F;
		for (int i = 0; i < TABLE_SIZE; i++) {
			long sampleTicks = (long) i * CubeTime.DAY_TICKS / TABLE_SIZE;
			Vector3fc sky = time.sampleAt(sampleTicks, () -> level.environmentAttributes().getValue(EnvironmentAttributes.SKY_COLOR, sample, null));
			Vector3fc fog = time.sampleAt(sampleTicks, () -> level.environmentAttributes().getValue(EnvironmentAttributes.FOG_COLOR, sample, null));
			float stars = time.sampleAt(sampleTicks, () -> level.environmentAttributes().getValue(EnvironmentAttributes.STAR_BRIGHTNESS, sample, null));
			Vector4fc glow = time.sampleAt(sampleTicks, () -> level.environmentAttributes().getValue(EnvironmentAttributes.SUNRISE_SUNSET_COLOR, sample, null));
			if (orbit > 0.0F) {
				// 生物群系的颜色属于相机下方的地面。从远处看到的行星只有一套颜色，无论相机位于何处上空，
				// 都在同一位置读取，否则相机跨越生物群系时整个天空都会变化。
				Vector3fc planetSky = time.sampleAt(sampleTicks, () -> level.environmentAttributes().getValue(EnvironmentAttributes.SKY_COLOR, planet, null));
				Vector3fc planetFog = time.sampleAt(sampleTicks, () -> level.environmentAttributes().getValue(EnvironmentAttributes.FOG_COLOR, planet, null));
				float planetStars = time.sampleAt(sampleTicks, () -> level.environmentAttributes().getValue(EnvironmentAttributes.STAR_BRIGHTNESS, planet, null));
				Vector4fc planetGlow = time.sampleAt(sampleTicks, () -> level.environmentAttributes().getValue(EnvironmentAttributes.SUNRISE_SUNSET_COLOR, planet, null));
				sky = new Vector3f(sky).lerp(planetSky, orbit);
				fog = new Vector3f(fog).lerp(planetFog, orbit);
				stars = Mth.lerp(orbit, stars, planetStars);
				glow = new org.joml.Vector4f(glow).lerp(planetGlow, orbit);
			}
			texture.getPixels().setPixel(i, 0, ARGB.colorFromFloat(stars, sky.x(), sky.y(), sky.z()));
			texture.getPixels().setPixel(i, 1, ARGB.colorFromFloat(1.0F, fog.x(), fog.y(), fog.z()));
			texture.getPixels().setPixel(i, 2, ARGB.colorFromFloat(glow.w(), glow.x(), glow.y(), glow.z()));
			maxStars = Math.max(maxStars, stars);
			float brightest = Math.max(sky.x(), Math.max(sky.y(), sky.z()));
			if (brightest > maxSky) {
				maxSky = brightest;
				DAY_SKY.set(sky);
			}
		}
		texture.upload();
		starMax = Math.max(maxStars, 0.01F);
		daySkyMax = maxSky;
	}

	/**
	 * 为下一帧采样一天中的颜色以及相机和太阳的位置。本地时间和上方取自身体中心，
	 * 与相机的属性探针是同一点（参见 CameraMixin）。
	 */
	public static void extract(ClientLevel level, Vec3 camera, Vec3 body, double ticks) {
		SeamLayout layout = SeamLayout.of(level);
		CubeTime.State time = ((CubeTimeLevel) level).cubism$cubeTime();
		active = layout != null && time != null;
		if (!active) {
			return;
		}
		// 光影包在地面上也会读取行星的纹理，用于其极光。
		PlanetView.prepare();
		Vec3 sample = layout.ownerStorage(camera);
		Vec3 planet = new Vec3(layout.offsetX(0) + 0.5, layout.centerY + layout.radius, 0.5);
		DynamicTexture texture = table;
		if (texture == null) {
			texture = new DynamicTexture(() -> "Cube sky colors", TABLE_SIZE, 3, false);
			table = texture;
		}
		if (level.getGameTime() != tableTick || orbit != tableOrbit || level != tableLevel) {
			tableTick = level.getGameTime();
			tableOrbit = orbit;
			tableLevel = level;
			fillTable(level, time, texture, sample, planet);
		}
		radius = layout.radius;
		// LevelExtractorMixin 已在本帧设置了表面上方和相机的坐标系。
		TILT.rotation(new Quaternionf().rotationTo(SURFACE_UP, new Vector3f(0.0F, 1.0F, 0.0F)));
		core = layout.radius - CubeTime.EDGE_BLEND;
		centerY = layout.centerY;

		// 相机处原版的雾遵循那里的本地时间，着色器需要它来匹配地平线。
		long cameraTicks = Math.floorMod((long) ticks + CubeTime.offsetTicks(layout, body.x, body.y, body.z), CubeTime.DAY_TICKS);
		double cubeX = FRAME.m30();
		double cubeY = FRAME.m31();
		double cubeZ = FRAME.m32();
		FRAME.m33(cameraTicks);
		// 相机在圆角立方体上方的高度，从云高度到远超大气顶部。
		double over = Math.sqrt(sq(cubeX - Math.clamp(cubeX, -core, core)) + sq(cubeY - Math.clamp(cubeY, -core, core))
			+ sq(cubeZ - Math.clamp(cubeZ, -core, core))) - CubeTime.EDGE_BLEND - ORBIT_START;
		orbit = Mth.smoothstep(Mth.clamp((float) (over / ORBIT_SPAN), 0.0F, 1.0F));
		double aboveAir = over + ORBIT_START - (layout.stratosphereTop() - layout.radius);
		// 在棱附近，实体在到达平流层之上之前，就会依据其侧向距离进入太空。
		double ax = Math.abs(cubeX);
		double ay = Math.abs(cubeY);
		double az = Math.abs(cubeZ);
		double side = Math.max(Math.min(ax, ay), Math.min(Math.max(ax, ay), az));
		double toSide = side - layout.sideSpaceLevel() + 4.0 + FOG_CLEAR_SPAN;
		fogClear = Mth.smoothstep(Mth.clamp((float) (Math.max(aboveAir, toSide) / FOG_CLEAR_SPAN), 0.0F, 1.0F));
		double[] sun = CubeTime.sunDirection(ticks);
		SUN.set(sun[0], sun[1], sun[2]);

		Vector3fc cameraSky = level.environmentAttributes().getValue(EnvironmentAttributes.SKY_COLOR, sample, null);
		float daylight = Math.max(cameraSky.x(), Math.max(cameraSky.y(), cameraSky.z())) / daySkyMax;
		planetSkyEnd = level.environmentAttributes().getValue(EnvironmentAttributes.SKY_FOG_END_DISTANCE, new Vec3(layout.offsetX(0) + 0.5, layout.centerY + layout.radius, 0.5), null);
		// 从轨道上看，无论相机下方的本地时间如何，月亮都被太阳照亮。
		moonBrightness = Mth.lerp(orbit, 1.0F - 0.85F * Mth.clamp(daylight, 0.0F, 1.0F), 1.0F);
	}

	/** 绘制黑色太空，供调用者随后绘制星星。 */
	public static void renderSpace(RenderPass renderPass) {
		draw(renderPass, SPACE, "Cube space");
	}

	public static void renderAirOffscreen(int fullWidth, int fullHeight) {
		airReady = false;
		if (!active || table == null || fullWidth <= 0 || fullHeight <= 0) {
			return;
		}
		int scale = orbit > 0.1F ? 2 : 4;
		int w = Math.max(1, (fullWidth + scale - 1) / scale);
		int h = Math.max(1, (fullHeight + scale - 1) / scale);
		if (airTarget == null || airTarget.isClosed() || airTargetWidth != w || airTargetHeight != h) {
			closeOffscreenAir();
			GpuDevice device = RenderSystem.getDevice();
			airTarget = device.createTexture(
				"Cube air lowres",
				GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING,
				GpuFormat.RGBA16_FLOAT,
				w, h, 1, 1
			);
			airTargetView = device.createTextureView(airTarget);
			airTargetWidth = w;
			airTargetHeight = h;
		}
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		try (RenderPass pass = encoder.createRenderPass(() -> "Cube air lowres", airTargetView, Optional.of(ZERO_CLEAR))) {
			draw(pass, AIR_OFFSCREEN, "Cube air offscreen");
		}
		airReady = true;
	}


	public static void clearOffscreenAir() {
		airReady = false;
	}

	public static void closeOffscreenAir() {
		airReady = false;
		if (airTargetView != null) {
			airTargetView.close();
			airTargetView = null;
		}
		if (airTarget != null) {
			airTarget.close();
			airTarget = null;
		}
		airTargetWidth = 0;
		airTargetHeight = 0;
	}

	/** 在太空和星星之上绘制大气。 */
	public static void renderAir(RenderPass renderPass) {
		if (airReady && airTargetView != null) {
			airReady = false;
			renderPass.pushDebugGroup(() -> "Cube air blit");
			renderPass.setPipeline(RenderSystem.getCompiledPipeline(AIR_BLIT));
			RenderSystem.bindDefaultUniforms(renderPass);
			renderPass.setUniform("InSampler", airTargetView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			renderPass.draw(3, 1, 0, 0);
			renderPass.popDebugGroup();
			return;
		}
		draw(renderPass, AIR, "Cube air");
	}

	/** 当相机处于轨道时，在星星之上把粗略的行星绘制到 {@code format} 格式的颜色缓冲区中。 */
	public static void renderPlanet(RenderPass renderPass, GpuFormat format) {
		GpuBuffer vertices = orbit > 0.0F ? PlanetView.mesh() : null;
		if (vertices == null) {
			return;
		}
		var transforms = RenderSystem.getDynamicUniforms().writeTransform(
			RenderSystem.getModelViewMatrixCopy(), new Vector4f(radius, starMax, orbit, planetSkyEnd), SUN, FRAME
		);
		renderPass.pushDebugGroup(() -> "Cube planet");
		RenderPipeline[] pipelines = PlanetView.pipelines(format);
		renderPass.setPipeline(RenderSystem.getCompiledPipeline(pipelines[0]));
		RenderSystem.bindDefaultUniforms(renderPass);
		renderPass.setUniform("DynamicTransforms", transforms);
		renderPass.setVertexBuffer(0, vertices.slice());
		renderPass.draw(PlanetView.vertices(), 1, 0, 0);
		renderPass.setPipeline(RenderSystem.getCompiledPipeline(pipelines[1]));
		RenderSystem.bindDefaultUniforms(renderPass);
		renderPass.setUniform("DynamicTransforms", transforms);
		renderPass.setVertexBuffer(0, vertices.slice());
		renderPass.draw(PlanetView.vertices(), 1, 0, 0);
		renderPass.popDebugGroup();
	}

	private static void draw(RenderPass renderPass, RenderPipeline pipeline, String label) {
		DynamicTexture texture = table;
		if (texture == null) {
			return;
		}
		GpuBuffer vertices = box;
		if (vertices == null) {
			vertices = buildBox();
			box = vertices;
		}
		var transforms = RenderSystem.getDynamicUniforms().writeTransform(
			RenderSystem.getModelViewMatrixCopy(), new Vector4f(radius, starMax, orbit, planetSkyEnd), SUN, FRAME
		);
		renderPass.pushDebugGroup(() -> label);
		renderPass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
		RenderSystem.bindDefaultUniforms(renderPass);
		renderPass.setUniform("DynamicTransforms", transforms);
		renderPass.setUniform("Sampler0", texture.getTextureView(), RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR));
		renderPass.setVertexBuffer(0, vertices.slice());
		renderPass.draw(36, 1, 0, 0);
		renderPass.popDebugGroup();
	}

	/** 相机周围的一个盒子。着色器将其每个像素转换为一条视线。 */
	private static GpuBuffer buildBox() {
		try (ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(36 * DefaultVertexFormat.POSITION.getVertexSize())) {
			BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.TRIANGLES, DefaultVertexFormat.POSITION);
			float s = 50.0F;
			for (int axis = 0; axis < 3; axis++) {
				for (int sign = -1; sign <= 1; sign += 2) {
					Vector3f[] corners = new Vector3f[4];
					for (int c = 0; c < 4; c++) {
						float u = (c == 1 || c == 2) ? s : -s;
						float v = c >= 2 ? s : -s;
						float[] p = new float[3];
						p[axis] = sign * s;
						p[(axis + 1) % 3] = u;
						p[(axis + 2) % 3] = v;
						corners[c] = new Vector3f(p[0], p[1], p[2]);
					}
					for (int index : new int[] {0, 1, 2, 0, 2, 3}) {
						builder.addVertex(corners[index].x, corners[index].y, corners[index].z);
					}
				}
			}
			try (MeshData mesh = builder.buildOrThrow()) {
				return RenderSystem.getDevice().createBuffer(() -> "Cube sky box", 32, mesh.vertexBuffer());
			}
		}
	}
}