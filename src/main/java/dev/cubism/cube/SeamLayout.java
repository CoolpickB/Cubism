package dev.cubism.cube;

import com.mojang.math.OctahedralGroup;
import org.joml.Vector3i;
import dev.cubism.CubismMod;
import it.unimi.dsi.fastutil.longs.LongSet;
import dev.cubism.time.CubeTime;
import dev.cubism.worldgen.CubeSettings;
import dev.cubism.worldgen.structure.SeamFold;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import org.jspecify.annotations.Nullable;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.chunk.ChunkGenerator;

/**
 * 每个立方体面在世界中的存储位置。每个面都以直立方式存储，形如金字塔楔形
 * {@code max(|vx|, |vz|) <= vy - centerY}，位于沿 +X 的各自区域中。存储坐标通过
 * {@code cube = A_face * (storage - offset_face - C) + C} 映射到立方体，其中 {@code C = (0, centerY, 0)}，
 * {@code A_face} 是将 UP 面转到该面的旋转。
 */
public final class SeamLayout {
	/** 按存储顺序排列的面。UP 和 EAST 相邻，因此它们的共享棱就是那一条接缝。 */
	public static final Direction[] FACES = {Direction.UP, Direction.EAST, Direction.DOWN, Direction.WEST, Direction.SOUTH, Direction.NORTH};
	/**
	 * 外太空区域，位于各面之后。它存储普通的立方体坐标，使用沿 X 移动到 {@link #SPACE_X} 的 UP 面坐标系，因此其中的
	 * 实体永远不会跨越对角线。它容纳任何面都无法存储的内容：存储顶部之上的空气，以及棱附近面条带之外的空气。
	 * 只有主世界有它。
	 */
	public static final int SPACE = FACES.length;
	/** 太空区域中立方体中心的存储 X，远离从 0 附近开始的面条带。 */
	public static final int SPACE_X = -10_000_000;
	/** 太空区域沿 X 和 Z 的半宽：行星周围数百万个方块。 */
	public static final int SPACE_HALF = 8_000_000;
	/** 实体进入太空以及返回时所在的、高于存储顶部的方块数。 */
	private static final double SPACE_LEAVE_HEIGHT = 24.0;
	private static final double SPACE_RETURN_HEIGHT = 8.0;
	/** 实体进入太空以及返回时所在的、位于面条带边缘以内的方块数。 */
	private static final double STRIP_LEAVE_MARGIN = 8.0;
	private static final double STRIP_RETURN_MARGIN = 16.0;

	/** 服务端发送给此客户端的立方体世界，按维度存储；在第一个接缝数据包之前为 null。 */
	private static volatile @Nullable Map<ResourceKey<Level>, SeamLayout> clientLevels;
	/** 正在运行的服务端的立方体世界。在每个世界创建时填入，服务端停止时清空。 */
	private static final Map<ResourceKey<Level>, SeamLayout> SERVER_LEVELS = new ConcurrentHashMap<>();
	/**
	 * 容纳已录制立方体但没有其生成器的世界的布局，例如 Flashback 回放中的世界。只有跨接缝的区块和实体追踪会读取
	 * 它们，见 {@link #forTracking}。写时复制：读取频繁而写入罕见。
	 */
	private static volatile Map<ServerLevel, SeamLayout> recorded = Map.of();
	private static final ThreadLocal<Scope> SCOPE = new ThreadLocal<>();

	/** {@link #withActive} 为此线程设置的布局。布局为 null 表示代码服务于没有立方体的生成器。 */
	private record Scope(@Nullable SeamLayout layout) {}

	/** 在下界地面之下，其梯度的原版高度按每一方块深度对应一个方块继续。 */
	private static final int NETHER_DEPTH_SPAN = 128;
	/** 下界洞穴的高度，从其地面到其基岩顶板的顶部，与原版相同。 */
	private static final int NETHER_CAVE_HEIGHT = 128;
	/** 下界面在其熔岩海处比主世界面小多少，见 {@link #nether}。 */
	private static final int NETHER_SCALE = 2;
	/** 下界的原版熔岩海平面。 */
	private static final int NETHER_LAVA_LEVEL = 32;
	/**
	 * 下界地面的最小半径。小于 Dwarf Planet 的立方体的下界保持此尺寸，宽于其主世界面的一半，使其要塞有足够空间。
	 */
	private static final int MIN_NETHER_RADIUS = 16;

	public final int radius;
	public final int centerY;
	/** 面顶部的存储 Y：主世界的地表，或下界的地面。 */
	public final int surfaceY;
	/** 面区域所容纳的、面顶部之上开阔空间的高度。 */
	public final int openHeight;
	/** 对于下界为 true，其 3D 地形噪声在每个面的坐标系中读取，见 {@link SeamDensity}。 */
	public final boolean nether;
	private final int edgeRounding;
	public final SeamFold fold;
	public final CubeGravity gravity;
	public final int innerBedrockRadius;
	/** 深板岩顶部和基岩核心在地表之下的深度，见 {@link CubePlanetMath#vanillaDepth}。 */
	public final int deepslateDepth;
	public final int coreDepth;
	/** 区域中心之间的距离。楔形顶部宽 2(R + 开阔高度) + 1 个方块，区域边缘与区块对齐。 */
	public final int spacing;
	private int overworldRadius;
	private Shape shape;
	/** 立方体的陆地设置，见 {@link CubeSettings#land}。下界没有海，因此保持为 0。 */
	private int land;
	/** 平坦立方体的方块；若使用噪声地形则为 null。 */
	private dev.cubism.worldgen.@Nullable FlatLayers flat;
	private final int[][] rotations = new int[FACES.length + 1][];
	private final int[][][] motions = new int[FACES.length + 1][FACES.length + 1][];
	/** 首次使用时填充。对 48 种旋转的搜索曾在每个跨接缝读取碰撞的方块上运行（#19）。 */
	private final @Nullable OctahedralGroup[][] blockRotations = new OctahedralGroup[FACES.length + 1][FACES.length + 1];

	/** 某尺寸的主世界立方体，使用默认的圆化和分层。 */
	public SeamLayout(int diameterChunks) {
		this(diameterChunks, CubePlanetMath.DEFAULT_EDGE_ROUNDING, CubePlanetMath.DEFAULT_DEEPSLATE_DEPTH, CubePlanetMath.DEFAULT_CORE_DEPTH);
	}

	public SeamLayout(int diameterChunks, int edgeRounding, int deepslateDepth, int coreDepth) {
		this(
			CubePlanetMath.getRadiusBlocks(diameterChunks), CubePlanetMath.TOP_SURFACE_Y,
			CubePlanetMath.BUILD_TOP_Y - CubePlanetMath.TOP_SURFACE_Y,
			CubePlanetMath.getInnerBedrockRadius(diameterChunks, coreDepth), deepslateDepth, edgeRounding, false
		);
		this.shape = new Shape(diameterChunks, edgeRounding, deepslateDepth, coreDepth, false);
	}

	/**
	 * 客户端构建与服务端相同布局所需的信息：主世界立方体的尺寸、圆化和分层，以及该布局是否为由该立方体生成的下界。
	 * 陆地和平坦设置只影响生成。
	 */
	public record Shape(int diameterChunks, int edgeRounding, int deepslateDepth, int coreDepth, boolean nether) {}

	public static SeamLayout of(Shape shape) {
		SeamLayout cube = new SeamLayout(shape.diameterChunks(), shape.edgeRounding(), shape.deepslateDepth(), shape.coreDepth());
		return shape.nether() ? nether(cube) : cube;
	}

	public Shape shape() {
		return this.shape;
	}

	public static SeamLayout of(CubeSettings settings) {
		int[] depths = settings.layerDepths();
		SeamLayout layout = new SeamLayout(settings.diameterChunks(), settings.edgeRounding(), depths[0], depths[1]);
		// 平坦立方体没有海，因此陆地设置只会移动海洋生物群系。
		layout.land = settings.flat().isPresent() ? 0 : settings.land();
		layout.flat = settings.flat().orElse(null);
		return layout;
	}

	private SeamLayout(int radius, int surfaceY, int openHeight, int innerBedrockRadius, int deepslateDepth, int edgeRounding, boolean nether) {
		this.nether = nether;
		// 下限将原版海平面（地表之下一个方块）保持在等高线的圆化部分上，
		// 在那里 seaLevelAt 可以求解它。
		this.edgeRounding = Math.clamp(edgeRounding, CubePlanetMath.MIN_EDGE_ROUNDING, CubePlanetMath.MAX_EDGE_ROUNDING);
		this.radius = radius;
		this.overworldRadius = radius;
		this.surfaceY = surfaceY;
		this.centerY = surfaceY - radius;
		this.openHeight = openHeight;
		this.innerBedrockRadius = innerBedrockRadius;
		this.coreDepth = radius - innerBedrockRadius;
		this.deepslateDepth = Math.clamp(deepslateDepth, 1, this.coreDepth - 1);
		this.spacing = (Math.floorDiv(this.radius + openHeight, 16) + 1) * 32;
		for (int i = 0; i < FACES.length; i++) {
			this.rotations[i] = rotation(FACES[i]);
		}
		this.rotations[SPACE] = rotation(Direction.UP);
		for (int from = 0; from < this.motions.length; from++) {
			for (int to = 0; to < this.motions.length; to++) {
				this.motions[from][to] = this.computeMotion(from, to);
			}
		}
		this.fold = new SeamFold(this);
		this.gravity = new CubeGravity(this);
	}

	/**
	 * 立方体世界的下界：一个下界岩核心，其各面承载原版下界洞穴，从存储 Y 0 处的地面到 128 处的顶板。传送门将面上
	 * 的位置映射到其与面中心距离的一半处，因此核心的尺寸使下界面在熔岩海处的宽度为主世界面的一半。
	 */
	public static SeamLayout nether(SeamLayout overworld) {
		int radius = Math.max(MIN_NETHER_RADIUS, overworld.radius / NETHER_SCALE - NETHER_LAVA_LEVEL);
		SeamLayout nether = new SeamLayout(radius, 0, NETHER_CAVE_HEIGHT, Math.max(1, radius - NETHER_DEPTH_SPAN), NETHER_DEPTH_SPAN / 2, CubePlanetMath.MIN_EDGE_ROUNDING, true);
		nether.overworldRadius = overworld.radius;
		Shape cube = overworld.shape;
		nether.shape = new Shape(cube.diameterChunks(), cube.edgeRounding(), cube.deepslateDepth(), cube.coreDepth(), true);
		return nether;
	}

	/**
	 * 某个原版 Y 对应的存储 Y。矿石、雕刻器、结构和深板岩规则以原版 Y 选取其高度，地壳层带将它们拉伸到此立方体的
	 * 各层。在地表之上，两者相同。
	 */
	public int storageY(int vanillaY) {
		int depth = this.surfaceY - vanillaY;
		return depth <= 0 ? vanillaY : this.surfaceY - Math.round(CubePlanetMath.crustDepth(depth, this.deepslateDepth, this.coreDepth));
	}

	/** 此立方体所属的主世界立方体的半径。 */
	public int overworldRadius() {
		return this.overworldRadius;
	}

	/** 传送门出口与其面的棱保持的方块距离，使新传送门及其平台能放在该面上。 */
	private static final int PORTAL_EDGE_MARGIN = 8;

	/**
	 * 在此世界中，主世界或下界的传送门为位于 {@code from} 存储坐标处的实体通往何处：同一个面，面上的位置以面中心
	 * 为原点按 {@link #NETHER_SCALE} 缩放。下界面在熔岩海之上宽于主世界面的一半，因此其外侧部分会映射到主世界面
	 * 的棱之外。此时出口会被移回到棱上，就像原版将出口移回世界边界以内一样。
	 */
	public BlockPos portalExit(SeamLayout from, double x, double y, double z) {
		return BlockPos.containing(this.portalPosition(from, x - 0.5, y, z - 0.5).add(0.5, 0.0, 0.5));
	}

	/** 对于 {@code from} 中非方块的位置，{@link #portalExit} 所映射到的精确位置。 */
	public Vec3 portalPosition(SeamLayout from, double x, double y, double z) {
		int face = from.faceIndexAt(Mth.floor(x + 0.5));
		double scale = this.nether ? 1.0 / NETHER_SCALE : NETHER_SCALE;
		// 熔岩海处的面宽度，这也是下界中大多数传送门所在的位置。
		double limit = (this.nether ? this.radius + NETHER_LAVA_LEVEL : this.radius) - PORTAL_EDGE_MARGIN;
		double u = Math.clamp((x - from.offsetX(face)) * scale, -limit, limit);
		double v = Math.clamp(z * scale, -limit, limit);
		return new Vec3(this.offsetX(face) + u, y, v);
	}

	/**
	 * {@link #withActive} 为此线程设置的布局，或 null。为生成器运行但拿不到生成器的代码，例如结构放置的区块选择，
	 * 在这里读取其立方体。
	 */
	public static @Nullable SeamLayout active() {
		Scope scope = SCOPE.get();
		return scope != null ? scope.layout() : null;
	}

	/**
	 * 仅在此线程中以 {@code layout} 作为活动布局运行 {@code action}，见 {@link #active}。
	 * 自定义界面在没有世界存在时用它为其显示的设置生成结构。
	 */
	public static <T> T withActive(@Nullable SeamLayout layout, Supplier<T> action) {
		Scope before = SCOPE.get();
		SCOPE.set(new Scope(layout));
		try {
			return action.get();
		} finally {
			SCOPE.set(before);
		}
	}

	/**
	 * 生成器的立方体。尚未创建随机状态的接缝生成器（例如自定义界面的那个）使用 {@link #withActive} 的布局。
	 */
	public static @Nullable SeamLayout of(ChunkGenerator generator) {
		if (!(generator instanceof NoiseBasedChunkGenerator noise) || !isSeam(noise)) {
			return null;
		}
		SeamLayout own = ((CubeSettings.Holder) (Object) noise).cubism$layout();
		return own != null ? own : active();
	}

	/** 对于其设置将立方体存储在接缝区域中的生成器为 true。 */
	public static boolean isSeam(NoiseBasedChunkGenerator generator) {
		return generator.generatorSettings().is(CubismMod.SEAM_SETTINGS) || isNether(generator);
	}

	public static boolean isNether(NoiseBasedChunkGenerator generator) {
		return generator.generatorSettings().is(CubismMod.NETHER_SEAM_SETTINGS);
	}

	/** 其生成器将立方体存储在接缝区域中的世界的布局；其他任何世界为 null。 */
	public static @Nullable SeamLayout of(ServerLevel level) {
		return of(level.getChunkSource().getGenerator());
	}

	/** 按键获取正在运行的服务端中某个世界的布局，供没有世界的代码（例如地图数据）使用。 */
	public static @Nullable SeamLayout ofServerLevel(ResourceKey<Level> dimension) {
		return SERVER_LEVELS.get(dimension);
	}

	public static void registerServerLevel(ServerLevel level) {
		SeamLayout layout = of(level);
		if (layout != null) {
			SERVER_LEVELS.put(level.dimension(), layout);
		}
	}

	public static void clearServerLevels() {
		SERVER_LEVELS.clear();
		recorded = Map.of();
	}

	/**
	 * 用于跨接缝追踪区块和实体的布局：世界的布局，或已录制的布局。回放会发送每个面的已录制区块，而其世界没有立方体
	 * 生成器。服务端的其余代码还会读取生成器，因此仍使用 {@link #of(ServerLevel)}。
	 */
	public static @Nullable SeamLayout forTracking(Level level) {
		SeamLayout layout = of(level);
		if (layout != null || !(level instanceof ServerLevel serverLevel)) {
			return layout;
		}
		Map<ServerLevel, SeamLayout> recorded = SeamLayout.recorded;
		return recorded.isEmpty() ? null : recorded.get(serverLevel);
	}

	/** 设置容纳已录制立方体的世界的布局，或以 null 移除它。见 {@link #forTracking}。 */
	public static synchronized void setRecorded(ServerLevel level, @Nullable SeamLayout layout) {
		Map<ServerLevel, SeamLayout> next = new java.util.HashMap<>(recorded);
		if (layout == null) {
			next.remove(level);
		} else {
			next.put(level, layout);
		}
		recorded = Map.copyOf(next);
	}

	/** 服务端发送给此客户端的立方体世界，或 null。客户端在加入时设置，在离开时清除。 */
	public static void setClient(@Nullable Map<ResourceKey<Level>, SeamLayout> levels) {
		clientLevels = levels == null ? null : Map.copyOf(levels);
	}

	/** 一旦此客户端知道服务端的每个立方体世界即为 true，因此没有布局的客户端世界就没有立方体。 */
	public static boolean clientLevelsKnown() {
		return clientLevels != null;
	}

	/** 服务端或客户端世界的布局；世界没有接缝时为 null。 */
	public static @Nullable SeamLayout of(Level level) {
		if (level instanceof ServerLevel serverLevel) {
			return of(serverLevel);
		}
		if (!level.isClientSide()) {
			return null;
		}
		Map<ResourceKey<Level>, SeamLayout> levels = clientLevels;
		return levels == null ? null : levels.get(level.dimension());
	}

	/** 将 UP 面转到 {@code face} 的旋转的行主序 3x3 矩阵。 */
	private static int[] rotation(Direction face) {
		return switch (face) {
			case UP -> new int[] {1, 0, 0, 0, 1, 0, 0, 0, 1};
			case DOWN -> new int[] {-1, 0, 0, 0, -1, 0, 0, 0, 1};
			case SOUTH -> new int[] {1, 0, 0, 0, 0, -1, 0, 1, 0};
			case NORTH -> new int[] {1, 0, 0, 0, 0, 1, 0, -1, 0};
			case EAST -> new int[] {0, 1, 0, -1, 0, 0, 0, 0, 1};
			case WEST -> new int[] {0, -1, 0, 1, 0, 0, 0, 0, 1};
		};
	}

	public int[] rotation(int faceIndex) {
		return this.rotations[faceIndex];
	}

	public int offsetX(int faceIndex) {
		return faceIndex == SPACE ? SPACE_X : faceIndex * this.spacing;
	}

	/** 当此立方体有太空区域时为 true：即主世界。下界有顶板。 */
	public boolean hasSpace() {
		return !this.nether;
	}

	public boolean inSpace(int storageX, int storageZ) {
		return this.hasSpace() && Math.abs(storageX - SPACE_X) < SPACE_HALF && Math.abs(storageZ) < SPACE_HALF;
	}

	/** 某个存储 X 所在的区域：{@link #SPACE}，否则为面条带，并像 {@link #faceIndexAt} 一样限制到有效面。 */
	public int regionOfX(int storageX) {
		return this.hasSpace() && Math.abs(storageX - SPACE_X) < SPACE_HALF ? SPACE : this.faceIndexAt(storageX);
	}

	/** 某个存储列所在的区域：面索引、{@link #SPACE}，或表示无区域的 -1。 */
	public int regionAt(int storageX, int storageZ) {
		return this.inRegion(storageX, storageZ) ? this.faceIndexAt(storageX) : this.inSpace(storageX, storageZ) ? SPACE : -1;
	}

	/** 包含该存储 X 的面区域。结果被限制到有效面。 */
	public int faceIndexAt(int storageX) {
		int index = Math.floorDiv(storageX + this.spacing / 2, this.spacing);
		return Math.clamp(index, 0, FACES.length - 1);
	}

	/** 将存储列带过其面某条棱的折叠；对于位于面上或越过角的列为 null。 */
	public SeamFold.@Nullable Fold foldOfColumn(int storageX, int storageZ) {
		if (!this.inRegion(storageX, storageZ)) {
			return null;
		}
		int face = this.faceIndexAt(storageX);
		int x = storageX - this.offsetX(face);
		boolean beyondX = Math.abs(x) > this.radius;
		boolean beyondZ = Math.abs(storageZ) > this.radius;
		if (beyondX == beyondZ) {
			return null;
		}
		int edge = beyondX ? (x > 0 ? 0 : 1) : (storageZ > 0 ? 2 : 3);
		return this.fold.get(face, edge);
	}

	/**
	 * 对于保持为空的区块为 true：位于太空中，或不接触任何面区域。没有区域的区块只会容纳楔形清除所擦除的内容，
	 * 而超出区域的视距会加载许多这样的区块（issue #28）。
	 */
	public boolean emptyChunk(ChunkPos pos) {
		if (this.inSpace(pos.getMiddleBlockX(), pos.getMiddleBlockZ())) {
			return true;
		}
		return !this.inRegion(pos.getMinBlockX(), pos.getMinBlockZ()) && !this.inRegion(pos.getMaxBlockX(), pos.getMinBlockZ())
			&& !this.inRegion(pos.getMinBlockX(), pos.getMaxBlockZ()) && !this.inRegion(pos.getMaxBlockX(), pos.getMaxBlockZ());
	}

	/** 区块在楔形底面之下仍会生成的方块数，用于楔形壁旁边的洞穴和含水层。 */
	private static final int WEDGE_FLOOR_MARGIN = 16;

	/**
	 * 区块开始生成其地形和生物群系的存储 Y（一个区段边界）：略低于其中最低的楔形底面。底面之下的一切都会被清除，
	 * 而在面区域的侧边附近底面很高。对于生成整列的区块为 {@link Integer#MIN_VALUE}。
	 */
	public int generationFloor(ChunkPos pos) {
		if (this.nether || !this.inRegion(pos.getMiddleBlockX(), pos.getMiddleBlockZ())) {
			return Integer.MIN_VALUE;
		}
		int offset = this.offsetX(this.faceIndexAt(pos.getMiddleBlockX()));
		int across = Math.max(
			distanceFromZero(pos.getMinBlockX() - offset, pos.getMaxBlockX() - offset), distanceFromZero(pos.getMinBlockZ(), pos.getMaxBlockZ())
		);
		return Math.floorDiv(this.centerY + across - WEDGE_FLOOR_MARGIN, 16) * 16;
	}

	private static int distanceFromZero(int min, int max) {
		return min > 0 ? min : max < 0 ? -max : 0;
	}

	public boolean inRegion(int storageX, int storageZ) {
		int index = Math.floorDiv(storageX + this.spacing / 2, this.spacing);
		return index >= 0 && index < FACES.length && Math.abs(storageZ) < this.spacing / 2;
	}

	/**
	 * 将存储列上方圆角立方体表面上的点写入 {@code out}，以立方体为中心。原版在列的 x 和 z 处读取的噪声改为在这里
	 * 读取，使其能跨越棱延续。
	 */
	public void surfacePoint(int storageX, int storageZ, double[] out) {
		int[] cube = new int[3];
		this.toCube(this.faceIndexAt(storageX), storageX, this.surfaceY, storageZ, cube);
		CubePlanetMath.roundedCubeSurfacePoint(cube[0], cube[1] - this.centerY, cube[2], this.radius, this.edgeRounding(), out);
	}

	/** 将给定面上某个存储坐标的立方体坐标写入 {@code out}。 */
	public void toCube(int faceIndex, int sx, int sy, int sz, int[] out) {
		int[] m = this.rotations[faceIndex];
		int x = sx - this.offsetX(faceIndex);
		int y = sy - this.centerY;
		out[0] = m[0] * x + m[1] * y + m[2] * sz;
		out[1] = m[3] * x + m[4] * y + m[5] * sz + this.centerY;
		out[2] = m[6] * x + m[7] * y + m[8] * sz;
	}

	/** 将某个立方体坐标在给定面区域中的存储坐标写入 {@code out}。 */
	public void toStorage(int faceIndex, int cx, int cy, int cz, int[] out) {
		int[] m = this.rotations[faceIndex];
		int y = cy - this.centerY;
		out[0] = m[0] * cx + m[3] * y + m[6] * cz + this.offsetX(faceIndex);
		out[1] = m[1] * cx + m[4] * y + m[7] * cz + this.centerY;
		out[2] = m[2] * cx + m[5] * y + m[8] * cz;
	}

	/**
	 * 给定面区域中某个连续存储坐标的立方体坐标，采用 F3 界面的约定：以立方体为中心，每个面使用相同的轴。
	 * 立方体的中心是一个方块的中心。
	 */
	public Vec3 storageToCube(int faceIndex, double x, double y, double z) {
		int[] m = this.rotations[faceIndex];
		double lx = x - this.offsetX(faceIndex) - 0.5;
		double ly = y - this.centerY - 0.5;
		double lz = z - 0.5;
		return new Vec3(
			m[0] * lx + m[1] * ly + m[2] * lz + 0.5,
			m[3] * lx + m[4] * ly + m[5] * lz + 0.5,
			m[6] * lx + m[7] * ly + m[8] * lz + 0.5
		);
	}

	/** 某个连续存储坐标的立方体坐标；不位于任何区域时为 null。 */
	public @Nullable Vec3 storageToCube(Vec3 storage) {
		int region = this.regionAt(Mth.floor(storage.x), Mth.floor(storage.z));
		return region < 0 ? null : this.storageToCube(region, storage.x, storage.y, storage.z);
	}

	/**
	 * 以 {@link #storageToCube} 的约定表示的某个立方体坐标的存储坐标：位于拥有它的面的区域中，或者当处于该处的实体
	 * 会移入太空时位于太空中（见 {@link #spaceHandoff}）。
	 */
	public Vec3 cubeToStorage(double cx, double cy, double cz) {
		double x = cx - 0.5;
		double y = cy - 0.5;
		double z = cz - 0.5;
		int face = dominantFace(x, y, z);
		if (this.hasSpace() && (Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) > this.stratosphereTop() + SPACE_LEAVE_HEIGHT
			|| !this.storable(face, new Vec3(x, y, z), STRIP_LEAVE_MARGIN))) {
			face = SPACE;
		}
		int[] m = this.rotations[face];
		return new Vec3(
			m[0] * x + m[3] * y + m[6] * z + this.offsetX(face) + 0.5,
			m[1] * x + m[4] * y + m[7] * z + this.centerY + 0.5,
			m[2] * x + m[5] * y + m[8] * z + 0.5
		);
	}

	/**
	 * 用于读取生物群系和天空的存储坐标：太空中的位置会移入拥有它的面的区域，最高不超过平流层顶部。太空区块是虚空
	 * 生物群系，天空是暗的，但穿过太空坠落的实体仍拥有其下方面的天空和生物群系。其他位置保持不变。
	 */
	public Vec3 ownerStorage(Vec3 storage) {
		if (this.regionAt(Mth.floor(storage.x), Mth.floor(storage.z)) != SPACE) {
			return storage;
		}
		Vec3 p = this.cubeOffset(SPACE, storage.x, storage.y, storage.z);
		// 无论建筑高度是多少，面区域都只有这么宽：超出它的横向坐标会落入下一个区域。
		double top = Math.min(this.stratosphereTop(), this.spacing / 2.0 - 1.0);
		// 只缩放核心之外的部分。本地时间跟随该部分的方向（见 CubeTime.surfaceNormal），
		// 因此所有者位置具有该位置的本地时间，并且两者之间不隔着面的棱。
		double inner = this.radius - CubeTime.EDGE_BLEND;
		double cx = Mth.clamp(p.x, -inner, inner);
		double cy = Mth.clamp(p.y, -inner, inner);
		double cz = Mth.clamp(p.z, -inner, inner);
		double ex = p.x - cx;
		double ey = p.y - cy;
		double ez = p.z - cz;
		double excess = Math.max(Math.abs(ex), Math.max(Math.abs(ey), Math.abs(ez)));
		double scale = excess > top - inner ? (top - inner) / excess : 1.0;
		double x = cx + ex * scale;
		double y = cy + ey * scale;
		double z = cz + ez * scale;
		int face = dominantFace(x, y, z);
		int[] m = this.rotations[face];
		return new Vec3(
			m[0] * x + m[3] * y + m[6] * z + this.offsetX(face) + 0.5,
			m[1] * x + m[4] * y + m[7] * z + this.centerY + 0.5,
			m[2] * x + m[5] * y + m[8] * z + 0.5
		);
	}

	/**
	 * 拥有某个立方体坐标的面。位于面之间对角线上的位置按 Y、X、Z 的顺序归属于第一个面，
	 * 这样每个位置都恰好有一个所有者。
	 */
	public int ownerFace(int cx, int cy, int cz) {
		int x = cx;
		int y = cy - this.centerY;
		int z = cz;
		return dominantFace(x, y, z);
	}

	/** 绝对值最大的轴对应的面索引，相等时按 Y、X、Z 的顺序决定。 */
	private static int dominantFace(double x, double y, double z) {
		double ax = Math.abs(x);
		double ay = Math.abs(y);
		double az = Math.abs(z);
		Direction face;
		if (ay >= ax && ay >= az) {
			face = y >= 0 ? Direction.UP : Direction.DOWN;
		} else if (ax >= az) {
			face = x > 0 ? Direction.EAST : Direction.WEST;
		} else {
			face = z > 0 ? Direction.SOUTH : Direction.NORTH;
		}
		return indexOf(face);
	}

	/**
	 * 用于连续位置的、从一个面的存储坐标系到另一个面的存储坐标系的刚体变换 {@code s_to = R s_from + t}。返回
	 * {@code {R (row-major, 9 values), t (3 values)}}。{@link #toCube} 和 {@link #toStorage} 的方块映射将方块 s
	 * 映射到方块 {@code R s + t0}。一个方块占据 {@code [s, s + 1)}，因此在 R 取反的每个轴上，连续位置比 t0 多需要
	 * 一个方块。该数组由所有调用方共享，不得修改。
	 */
	public int[] motion(int fromFace, int toFace) {
		return this.motions[fromFace][toFace];
	}

	/** 两个面之间面变换的方块旋转，用于绕方块中心旋转的形状。 */
	public OctahedralGroup blockRotation(int fromFace, int toFace) {
		OctahedralGroup cached = this.blockRotations[fromFace][toFace];
		if (cached != null) {
			return cached;
		}
		int[] m = this.motion(fromFace, toFace);
		for (OctahedralGroup group : OctahedralGroup.values()) {
			Vector3i x = group.rotate(new Vector3i(1, 0, 0));
			Vector3i y = group.rotate(new Vector3i(0, 1, 0));
			Vector3i z = group.rotate(new Vector3i(0, 0, 1));
			if (x.x == m[0] && x.y == m[3] && x.z == m[6] && y.x == m[1] && y.y == m[4] && y.z == m[7] && z.x == m[2] && z.y == m[5] && z.z == m[8]) {
				this.blockRotations[fromFace][toFace] = group;
				return group;
			}
		}
		throw new IllegalStateException("The face motion is not a block rotation");
	}

	/** 从存储 X {@code fromX} 所在面区域到 {@code toX} 所在面区域的变换。 */
	public int[] motionBetween(int fromX, int toX) {
		return this.motions[this.faceIndexAt(fromX)][this.faceIndexAt(toX)];
	}

	/** 当两个面在一条棱处相接时为 true：它们不同且不相对。 */
	public boolean sharesSeam(int face, int other) {
		return other != face && this.motions[face][other][4] != -1;
	}

	/**
	 * 某个连续存储坐标沿面方向超出给定面楔形的距离，从对角线开始测量：在楔形内为负。与楔形测试一样，
	 * 立方体的中心是一个方块的中心。
	 */
	public double pastWedge(int face, double x, double y, double z) {
		return Math.max(Math.abs(x - this.offsetX(face) - 0.5), Math.abs(z - 0.5)) - (y - this.centerY - 0.5);
	}

	private int[] computeMotion(int fromFace, int toFace) {
		int[] a = this.rotations[toFace];
		int[] b = this.rotations[fromFace];
		int[] m = new int[12];
		for (int i = 0; i < 3; i++) {
			for (int j = 0; j < 3; j++) {
				int sum = 0;
				for (int k = 0; k < 3; k++) {
					sum += a[k * 3 + i] * b[k * 3 + j];
				}
				m[i * 3 + j] = sum;
			}
		}
		int[] from = {this.offsetX(fromFace), this.centerY, 0};
		int[] to = {this.offsetX(toFace), this.centerY, 0};
		for (int i = 0; i < 3; i++) {
			int t = to[i];
			int rowSum = 0;
			for (int j = 0; j < 3; j++) {
				t -= m[i * 3 + j] * from[j];
				rowSum += m[i * 3 + j];
			}
			m[9 + i] = rowSum < 0 ? t + 1 : t;
		}
		return m;
	}

	/**
	 * 某个连续存储坐标跨入的面；当该位置仍在其自身楔形内或超出不足 {@code margin} 个方块时为 -1。该余量防止位于
	 * 对角线上的实体来回跨越：跨越之后，它位于新楔形内部这么远的地方。
	 */
	public int crossingFace(double x, double y, double z, double margin) {
		int bx = Mth.floor(x);
		int bz = Mth.floor(z);
		if (!this.inRegion(bx, bz)) {
			return -1;
		}
		int face = this.faceIndexAt(bx);
		// 相对于立方体中心，在整数楔形测试中它是一个方块的中心。
		if (this.pastWedge(face, x, y, z) <= margin) {
			return -1;
		}
		double cx = x - this.offsetX(face) - 0.5;
		double cy = y - this.centerY - 0.5;
		double cz = z - 0.5;
		int[] m = this.rotations[face];
		int owner = dominantFace(
			m[0] * cx + m[1] * cy + m[2] * cz,
			m[3] * cx + m[4] * cy + m[5] * cz,
			m[6] * cx + m[7] * cy + m[8] * cz
		);
		return owner == face ? -1 : owner;
	}

	/**
	 * 某区域中连续存储坐标相对于立方体中心的位置，使用立方体坐标系。与 {@link #crossingFace} 中一样，
	 * 立方体的中心是一个方块的中心。
	 */
	public Vec3 cubeOffset(int region, double x, double y, double z) {
		int[] m = this.rotations[region];
		double lx = x - this.offsetX(region) - 0.5;
		double ly = y - this.centerY - 0.5;
		double lz = z - 0.5;
		return new Vec3(m[0] * lx + m[1] * ly + m[2] * lz, m[3] * lx + m[4] * ly + m[5] * lz, m[6] * lx + m[7] * ly + m[8] * lz);
	}

	/** 存储顶部相对于立方体中心的盒子层级：即平流层顶部。 */
	public double stratosphereTop() {
		return CubePlanetMath.BUILD_TOP_Y - this.centerY - 0.5;
	}

	/** 地平线测试所用的形体比地面小的方块数，使地平线上方的山丘和树木保持可见。 */
	private static final double HORIZON_SLACK = 64.0;

	/**
	 * 当行星对位于 {@code c}（相对于立方体中心，使用立方体坐标系）的相机遮挡了整个面时为 false。地面是圆角立方体，
	 * 是凸的：当地面上某点的法线 {@code n} 满足 {@code n.c} 大于形体的支撑函数 {@code h(n)} 时，该点可见。一个面
	 * 的地面法线是那些朝面轴倾斜程度不小于朝任何其他轴的法线，因此它测试该法线锥的角点和棱中点，以及锥内的相机
	 * 方向。
	 */
	public boolean faceCanBeSeen(int face, Vec3 c) {
		double reach = Math.max(Math.abs(c.x), Math.max(Math.abs(c.y), Math.abs(c.z)));
		if (reach <= this.radius) {
			return true;
		}
		Vec3 down = this.faceDown(face);
		double[] axis = {-down.x, -down.y, -down.z};
		double[] camera = {c.x, c.y, c.z};
		int a = Math.abs(axis[0]) > 0.5 ? 0 : Math.abs(axis[1]) > 0.5 ? 1 : 2;
		int b = (a + 1) % 3;
		int d = (a + 2) % 3;
		double sign = axis[a] > 0.0 ? 1.0 : -1.0;
		double core = this.radius - CubeTime.EDGE_BLEND - HORIZON_SLACK;
		double edge = CubeTime.EDGE_BLEND;
		for (int i = 0; i < 10; i++) {
			double[] n = new double[3];
			n[a] = sign;
			if (i < 9) {
				n[b] = i % 3 - 1;
				n[d] = i / 3 - 1;
			} else {
				// 相机的方向，放入锥内。
				double along = Math.max(sign * camera[a], 1.0E-9);
				n[b] = Math.clamp(camera[b] / along, -1.0, 1.0);
				n[d] = Math.clamp(camera[d] / along, -1.0, 1.0);
			}
			double length = Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
			double support = core * (Math.abs(n[0]) + Math.abs(n[1]) + Math.abs(n[2])) / length + edge;
			if ((n[0] * camera[0] + n[1] * camera[1] + n[2] * camera[2]) / length > support) {
				return true;
			}
		}
		return false;
	}

	/** 某个面的引力（在其坐标系中竖直向下），以立方体坐标系表示：即 Steadfast 锁定在太空中的引力方向。 */
	public Vec3 faceDown(int face) {
		int[] m = this.rotations[face];
		return new Vec3(-m[1], -m[4], -m[7]);
	}

	/**
	 * 中心位于某区域存储坐标处的实体为进入太空而移动到的位置；若保持不动则为 -1。在存储顶部之上，或在其条带边缘
	 * 附近，面上的实体会移入太空。在太空中，当它足够低且面能将其存储在条带内足够深处时，它会返回：返回到拥有其位置
	 * 的面，或者在 Steadfast 锁定时返回到 {@code lockedFace}。两个界限之间的间隔防止它来回移动。
	 * {@code slack} 放宽离开的界限，供服务端使用，因为服务端只跟随其客户端已移动的玩家。
	 */
	public int spaceHandoff(int region, double x, double y, double z, int lockedFace, double slack) {
		if (region < 0 || !this.hasSpace()) {
			return -1;
		}
		Vec3 p = this.cubeOffset(region, x, y, z);
		double level = Math.max(Math.abs(p.x), Math.max(Math.abs(p.y), Math.abs(p.z)));
		if (region != SPACE) {
			return level > this.stratosphereTop() + SPACE_LEAVE_HEIGHT + slack || !this.storable(region, p, STRIP_LEAVE_MARGIN - slack) ? SPACE : -1;
		}
		if (level >= this.stratosphereTop() + SPACE_RETURN_HEIGHT) {
			return -1;
		}
		int face = lockedFace >= 0 ? lockedFace : dominantFace(p.x, p.y, p.z);
		return this.storable(face, p, STRIP_RETURN_MARGIN) ? face : -1;
	}

	/** 跨越到 {@code face} 时将某存储坐标处的实体移入的区域：该面，或者在该面无法存储它时为太空。 */
	public int crossingTarget(int region, int face, double x, double y, double z) {
		return this.hasSpace() && !this.storable(face, this.cubeOffset(region, x, y, z), STRIP_LEAVE_MARGIN) ? SPACE : face;
	}

	/**
	 * 实体无论高度如何都会移入太空时，沿某轴到立方体中心的第二大距离：即其所在面的 {@link #storable} 的侧向界限。
	 * 在棱附近，它远低于平流层。
	 */
	public double sideSpaceLevel() {
		return this.spacing / 2.0 - STRIP_LEAVE_MARGIN;
	}

	/** 当某个面能将相对于立方体中心的位置存储在其条带内超过 {@code margin} 个方块处时为 true。 */
	private boolean storable(int face, Vec3 p, double margin) {
		int[] m = this.rotations[face];
		double u = m[0] * p.x + m[3] * p.y + m[6] * p.z;
		double w = m[2] * p.x + m[5] * p.y + m[8] * p.z;
		return Math.max(Math.abs(u), Math.abs(w)) < this.spacing / 2.0 - margin;
	}

	public static int indexOf(Direction face) {
		for (int i = 0; i < FACES.length; i++) {
			if (FACES[i] == face) {
				return i;
			}
		}
		throw new IllegalArgumentException(face.toString());
	}

	/** 中部位于面顶部之下比这更深处的结构会绕其所在深度的铰链折叠。 */
	private static final int UNDERGROUND = 32;

	/** 在距棱这么多方块处，棱远侧之后的面开始为观察者加载。 */
	private static final int CROSSING_LEAD = 96;

	/**
	 * 中部位于 {@code y} 的结构的铰链深度；对于地表上的结构为 0（见 {@link SeamFold.Fold#atDepth}）。在下界中，
	 * 每个结构都位于洞穴内，因此它绕其所在高度的对角线折叠，这是一个负深度。绕地面的棱折叠会打开一个与高度一样宽
	 * 的缺口。
	 */
	public int hingeDepth(int y) {
		int depth = this.surfaceY - y;
		if (this.nether) {
			return depth;
		}
		return depth > UNDERGROUND ? depth : 0;
	}

	/**
	 * 结构的某个部件（铺在面的平坦平面上）是否无法不经切割地折叠：它位于越过两条棱的角落中，那里在任何面上都没有
	 * 地面；或者它是 {@code tall} 的且横跨某条棱行的两侧。折叠会在棱上方打开一个缺口，因此那里的高部件会显示切口。
	 * 地下部件绕其深度处的对角线折叠，这会沿对角线切割任意高度的部件，因此对它而言只有角落才算，且角落从铰链处
	 * 开始。
	 */
	public boolean splitsAtEdge(BoundingBox box, boolean tall) {
		int offset = this.offsetX(this.faceIndexAt((box.minX() + box.maxX()) / 2));
		int depth = this.hingeDepth((box.minY() + box.maxY()) / 2);
		int r = this.radius - depth;
		int minX = box.minX() - offset;
		int maxX = box.maxX() - offset;
		boolean pastX = maxX > r || minX < -r;
		boolean pastZ = box.maxZ() > r || box.minZ() < -r;
		if (pastX && pastZ) {
			return true;
		}
		if (depth != 0) {
			return false;
		}
		boolean straddlesX = maxX > r && minX <= r || minX < -r && maxX >= -r;
		boolean straddlesZ = box.maxZ() > r && box.minZ() <= r || box.minZ() < -r && box.maxZ() >= -r;
		return (straddlesX || straddlesZ) && tall;
	}

	/**
	 * 在存储中容纳需要绘制的真实方块的地方为 true：位于面的楔形中，或位于太空中，太空的区块只容纳没有任何面能容纳
	 * 的方块。与 {@link #insideWedge} 不同，它在太空中为 true，而读取面方块的代码不能去那里查找。
	 */
	public boolean drawsBlock(int sx, int sy, int sz) {
		return this.insideWedge(sx, sy, sz) || this.inSpace(sx, sz);
	}

	/** 当存储坐标属于包含它的面区域的楔形时为 true。 */
	public boolean insideWedge(int sx, int sy, int sz) {
		if (!this.inRegion(sx, sz)) {
			return false;
		}
		int face = this.faceIndexAt(sx);
		int[] cube = new int[3];
		this.toCube(face, sx, sy, sz, cube);
		return this.ownerFace(cube[0], cube[1], cube[2]) == face;
	}

	/**
	 * 将某个存储坐标所代表的方块的存储位置写入 {@code out}：即其立方体坐标在拥有它的面区域中的位置。在楔形之外，
	 * 区域不容纳真实方块，因此接缝附近的读取方改为在那里查找。当该位置不在任何区域中时返回 false。
	 */
	public boolean ownerStorage(int sx, int sy, int sz, int[] out) {
		if (!this.inRegion(sx, sz)) {
			return false;
		}
		this.toCube(this.faceIndexAt(sx), sx, sy, sz, out);
		this.toStorage(this.ownerFace(out[0], out[1], out[2]), out[0], out[1], out[2], out);
		return true;
	}

	/**
	 * 将太空区域中某位置所代表的方块在面中的存储位置写入 {@code out}：即拥有其立方体坐标的面区域。在棱附近，实体在
	 * 远低于存储顶部的地方就会移入太空，而该面仍存储着它周围的地形。在太空之外，以及所有者面没有空间容纳该位置
	 * （超出其条带）时，返回 false。
	 */
	public boolean spaceOwnerStorage(int sx, int sy, int sz, int[] out) {
		if (!this.inSpace(sx, sz)) {
			return false;
		}
		this.toCube(SPACE, sx, sy, sz, out);
		int owner = this.ownerFace(out[0], out[1], out[2]);
		this.toStorage(owner, out[0], out[1], out[2], out);
		return this.inRegion(out[0], out[2]) && this.faceIndexAt(out[0]) == owner;
	}

	public dev.cubism.worldgen.@Nullable FlatLayers flat() {
		return this.flat;
	}

	/** 某存储坐标处位于地表之下的方块数：最顶层方块为 1，地面之上为 0 或更小。 */
	public double depthAt(int sx, int sy, int sz) {
		int[] cube = new int[3];
		this.toCube(this.faceIndexAt(sx), sx, sy, sz, cube);
		return -CubePlanetMath.roundedCubeDistance(cube[0], cube[1] - this.centerY, cube[2], this.radius, this.edgeRounding());
	}

	public int land() {
		return this.land;
	}

	/**
	 * 此立方体圆化棱和角的半径，重力和相机也遵循它。下界在所有设置下都使用最小的圆化：其洞穴噪声在每个面上是平的，
	 * 而圆化的地面会下沉到存储 Y 0 之下。圆化的下界需要在其地面之下有存储空间，就像主世界在其地表之下那样。
	 */
	public int edgeRounding() {
		return this.edgeRounding;
	}

	/** 当存储坐标映射到圆角立方体表面之下的立方体坐标时为 true。 */
	public boolean belowCubeSurface(int sx, int sy, int sz) {
		int[] cube = new int[3];
		this.toCube(this.faceIndexAt(sx), sx, sy, sz, cube);
		return CubePlanetMath.roundedCubeDistance(cube[0], cube[1] - this.centerY, cube[2], this.radius, this.edgeRounding()) < 0.0;
	}

	/**
	 * 对于某个原版海平面，存储列在其之下为海的存储 Y。海面是圆角立方体在海平面高度处的等高线，因此它随地形弯过
	 * 每条棱，两个面在对角线处以相同的高度相接。在海的曲面之外，该列获得表示无流体的原版高度。
	 */
	public int seaLevelAt(int sx, int sz, int seaLevel) {
		int rounding = this.edgeRounding();
		double core = this.radius - rounding;
		double ex = Math.max(Math.abs(sx - this.offsetX(this.faceIndexAt(sx))) - core, 0.0);
		double ez = Math.max(Math.abs(sz) - core, 0.0);
		double contour = rounding + seaLevel - this.surfaceY;
		double rise = contour * contour - ex * ex - ez * ez;
		return rise < 0.0 ? DimensionType.MIN_Y * 2 : (int) Math.ceil(this.centerY + core + Math.sqrt(rise));
	}

	/** 当存储列位于棱的圆化部分之上时为 true，在那里 {@link #seaLevelAt} 随列下降。 */
	public boolean inRoundedEdgeBand(int sx, int sz) {
		return this.nearEdge(sx, sz, this.edgeRounding());
	}

	/**
	 * 当存储坐标位于其面对角线 {@code reach} 个方块以内时为 true，在其自身高度上沿面测量。在地表，这就是
	 * {@link #nearEdge} 的列带。那个列带每升高一个方块就加宽一个方块，在下界熔岩海处达到 34 个方块，而这个不会。
	 */
	public boolean nearDiagonal(int sx, int sy, int sz, int reach) {
		if (!this.inRegion(sx, sz)) {
			return false;
		}
		int[] cube = new int[3];
		this.toCube(this.faceIndexAt(sx), sx, sy, sz, cube);
		int a = Math.abs(cube[0]);
		int b = Math.abs(cube[1] - this.centerY);
		int c = Math.abs(cube[2]);
		int high = Math.max(a, Math.max(b, c));
		int middle = a + b + c - high - Math.min(a, Math.min(b, c));
		return high - middle <= reach;
	}

	/** 当存储列位于其面某条棱 {@code reach} 个方块以内时为 true，沿面测量。 */
	public boolean nearEdge(int sx, int sz, int reach) {
		double core = this.radius - reach;
		return Math.abs(sx - this.offsetX(this.faceIndexAt(sx))) > core || Math.abs(sz) > core;
	}

	/**
	 * 添加位于该存储坐标的观察者能跨接缝看到的相邻面区块。当一个区块的楔形部分在立方体空间中距观察者
	 * {@code viewDistance} 个区块以内时计入。该测试在相邻面的坐标系中进行，在那里观察者站在楔形之外、共享棱旁边。
	 */
	public void collectNeighborChunks(int sx, int sy, int sz, int viewDistance, LongSet out) {
		int region = this.regionAt(sx, sz);
		int face = region < 0 ? this.faceIndexAt(sx) : region;
		int[] cube = new int[3];
		this.toCube(face, sx, sy, sz, cube);
		this.collectAround(face, cube, viewDistance, out);
		if (face == SPACE) {
			return;
		}
		if (this.hasSpace()) {
			this.collectSpace(face, cube, Math.min(viewDistance, SPACE_VIEW_CHUNKS), out);
		}
		// 一个面只有在观察者跨过一条棱之前才是观察者所在面的对面。观察者即将跨入的相邻面之后的
		// 那些面会提前加入，这样一次跨越不会一下子发送整个面。
		for (int g = 0; g < FACES.length; g++) {
			if (g != face && FACES[g] != FACES[face].getOpposite() && this.edgeDistance(g, cube) < CROSSING_LEAD) {
				this.collectAround(g, cube, viewDistance, out);
			}
		}
	}

	/** 从某个立方体坐标到其面与给定相邻面共享的棱的方块数。 */
	private int edgeDistance(int neighbor, int[] cube) {
		Direction side = FACES[neighbor];
		return this.radius - (side.getStepX() * cube[0] + side.getStepY() * (cube[1] - this.centerY) + side.getStepZ() * cube[2]);
	}

	/**
	 * 面上的观察者在这么多区块以内能看到的太空区块。太空只在其下缘附近显示，面上的观察者也只在那里加载其区块，因为
	 * 每个区块的发送开销与地面区块相同。它们让观察者能看到太空中的实体，并在观察者移入太空时已经就绪。
	 */
	private static final int SPACE_VIEW_CHUNKS = 6;

	/** 当太空在距离以内时，添加面上观察者立方体坐标周围的太空区块。 */
	private void collectSpace(int face, int[] cube, int viewDistance, LongSet out) {
		int reach = viewDistance * 16;
		Vec3 p = new Vec3(cube[0], cube[1] - this.centerY, cube[2]);
		double level = Math.max(Math.abs(p.x), Math.max(Math.abs(p.y), Math.abs(p.z)));
		if (level + reach < this.stratosphereTop() && this.storable(face, p, reach + STRIP_LEAVE_MARGIN)) {
			return;
		}
		int x = cube[0] + SPACE_X;
		int z = cube[2];
		for (int chunkX = Math.floorDiv(x - reach, 16); chunkX <= Math.floorDiv(x + reach, 16); chunkX++) {
			for (int chunkZ = Math.floorDiv(z - reach, 16); chunkZ <= Math.floorDiv(z + reach, 16); chunkZ++) {
				long dx = Math.max(0, Math.abs(x - (chunkX * 16 + 8)) - 8);
				long dz = Math.max(0, Math.abs(z - (chunkZ * 16 + 8)) - 8);
				if (dx * dx + dz * dz <= (long) reach * reach) {
					out.add(ChunkPos.pack(chunkX, chunkZ));
				}
			}
		}
	}

	/** 观察者的相邻区块，就像观察者以该立方体坐标站在给定面上一样。在太空中，每个面都计入。 */
	private void collectAround(int face, int[] cube, int viewDistance, LongSet out) {
		int[] viewer = new int[3];
		int reach = viewDistance * 16;
		int top = this.surfaceY + this.openHeight;
		int half = this.spacing / 2;
		for (int g = 0; g < FACES.length; g++) {
			// 对面也计入：它的楔形只在中心与本楔形相接，因此下面的距离测试会在大立方体的地表
			// 将其排除，而在核心附近将其纳入。
			if (face != SPACE && g == face) {
				continue;
			}
			this.toStorage(g, cube[0], cube[1], cube[2], viewer);
			int offset = this.offsetX(g);
			int minChunkX = Math.floorDiv(Math.max(viewer[0] - reach, offset - half), 16);
			int maxChunkX = Math.floorDiv(Math.min(viewer[0] + reach, offset + half - 1), 16);
			int minChunkZ = Math.floorDiv(Math.max(viewer[2] - reach, -half), 16);
			int maxChunkZ = Math.floorDiv(Math.min(viewer[2] + reach, half - 1), 16);
			for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
				for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
					int midX = chunkX * 16 + 8;
					int midZ = chunkZ * 16 + 8;
					long dx = Math.max(0, Math.abs(viewer[0] - midX) - 8);
					long dz = Math.max(0, Math.abs(viewer[2] - midZ) - 8);
					// 区块下方的楔形底面，降低了区块半宽的距离。
					int floor = this.centerY + Math.max(Math.abs(midX - offset), Math.abs(midZ)) - 8;
					long dy = viewer[1] - Math.clamp(viewer[1], floor, top);
					if (dx * dx + dy * dy + dz * dz <= (long) reach * reach) {
						out.add(ChunkPos.pack(chunkX, chunkZ));
					}
				}
			}
		}
	}
}
