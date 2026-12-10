package dev.cubism.time;

import dev.cubism.CubismMod;
import dev.cubism.mixin.time.AttributeTrackSamplerAccessor;
import dev.cubism.cube.SeamLayout;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.core.Holder;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.attribute.WeatherAttributes;
import net.minecraft.world.clock.ClockManager;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.timeline.Timeline;
import org.joml.Matrix3f;

import java.util.function.Supplier;

/**
 * 整个立方体共用一个太阳。立方体在固定的太阳下每天绕其对角线 (1, 1, 1) 旋转一周，所以每个面都有同样的一天，
 * 只是时间错开：UP 的正午比 WEST 的正午晚 4000 刻，而此时 DOWN 是午夜。每个面按其自身的本地时间采样原版
 * 时间线，因此天空、光照、生物和床都跟随本地太阳。面上的太阳在原版时间升起和落下，但正午时高度为 54.7 度，
 * 而不在头顶正上方。
 */
public final class CubeTime {
	public static final int DAY_TICKS = 24000;
	private static final int NOON = 6000;
	/**
	 * 在棱之前的这么多个方块内，本地时间向相邻面的时间混合。在对角线（摄像机穿越处）恰好过半，
	 * 因此天空在那里没有跳变。
	 */
	public static final int EDGE_BLEND = 32;
	/** 相差小于此值的本地时间每刻共用一个天空变暗值。 */
	private static final int DARKEN_STEP = 20;

	// 太阳在垂直于轴的平面内从 U 向 V 移动。U 是 UP 正午时太阳所在的位置。
	private static final double[] AXIS = {1.0 / Math.sqrt(3.0), 1.0 / Math.sqrt(3.0), 1.0 / Math.sqrt(3.0)};
	private static final double[] U = {-1.0 / Math.sqrt(6.0), 2.0 / Math.sqrt(6.0), -1.0 / Math.sqrt(6.0)};
	private static final double[] V = {-1.0 / Math.sqrt(2.0), 0.0, 1.0 / Math.sqrt(2.0)};

	private CubeTime() {}

	/**
	 * 存储坐标处本地时间需加到时钟上的刻数。时间跟随该位置下方圆角立方体表面的方向，除棱附近外即为面法线。
	 */
	public static int offsetTicks(SeamLayout layout, double x, double y, double z) {
		int face = layout.regionOfX(Mth.floor(x));
		double[] e = surfaceNormal(layout, x, y, z);
		double ex = e[0], ey = e[1], ez = e[2];
		int[] m = layout.rotation(face);
		double nx = m[0] * ex + m[1] * ey + m[2] * ez;
		double ny = m[3] * ex + m[4] * ey + m[5] * ez;
		double nz = m[6] * ex + m[7] * ey + m[8] * ez;
		double phase = Math.atan2(nx * V[0] + ny * V[1] + nz * V[2], nx * U[0] + ny * U[1] + nz * U[2]);
		return (int) Math.round(-phase / (2.0 * Math.PI) * DAY_TICKS);
	}

	/**
	 * 某位置下方圆角立方体表面的方向，处于该位置所在面的存储坐标系中。它未经归一化。当且仅当太阳位于与其
	 * 垂直的平面的这一侧时，太阳在该位置的地平线之上。
	 */
	public static double[] surfaceNormal(SeamLayout layout, double x, double y, double z) {
		int face = layout.regionOfX(Mth.floor(x));
		double inner = layout.radius - EDGE_BLEND;
		// 立方体的中心是一个方块的中心，与 SeamLayout.crossingFace 中一样。若从方块角算起，一条棱的两个
		// 面会使其相差半个方块，在每次穿越时产生约 25 刻的跳变。
		double ex = beyond(x - layout.offsetX(face) - 0.5, inner);
		double ey = beyond(y - layout.centerY - 0.5, inner);
		double ez = beyond(z - 0.5, inner);
		if (ex == 0.0 && ey == 0.0 && ez == 0.0) {
			ey = 1.0;
		}
		return new double[] {ex, ey, ez};
	}

	private static double beyond(double value, double limit) {
		return value - Mth.clamp(value, -limit, limit);
	}

	/**
	 * 从原版天空坐标系（太阳位于 +Y）到某个面的存储坐标系的旋转。星星保持其相对太阳的位置，月亮与太阳相对。
	 */
	public static Matrix3f celestial(SeamLayout layout, int face, double ticks) {
		double[] sun = sunDirection(ticks);
		double[] side = new double[3];
		side[0] = sun[1] * AXIS[2] - sun[2] * AXIS[1];
		side[1] = sun[2] * AXIS[0] - sun[0] * AXIS[2];
		side[2] = sun[0] * AXIS[1] - sun[1] * AXIS[0];
		// 立方体方向通过面旋转的转置进入面坐标系。
		int[] m = layout.rotation(face);
		Matrix3f result = new Matrix3f();
		for (int row = 0; row < 3; row++) {
			result.setRowColumn(row, 0, (float) (m[row] * side[0] + m[3 + row] * side[1] + m[6 + row] * side[2]));
			result.setRowColumn(row, 1, (float) (m[row] * sun[0] + m[3 + row] * sun[1] + m[6 + row] * sun[2]));
			result.setRowColumn(row, 2, (float) (m[row] * AXIS[0] + m[3 + row] * AXIS[1] + m[6 + row] * AXIS[2]));
		}
		return result;
	}

	/** 某时钟时间下从立方体指向太阳的方向，以立方体坐标表示。 */
	public static double[] sunDirection(double ticks) {
		double angle = (ticks - NOON) / DAY_TICKS * 2.0 * Math.PI;
		double[] sun = new double[3];
		for (int i = 0; i < 3; i++) {
			sun[i] = Math.cos(angle) * U[i] + Math.sin(angle) * V[i];
		}
		return sun;
	}

	/** 距某位置下一个本地早晨（睡觉者醒来时）的刻数。 */
	public static int ticksToMorning(SeamLayout layout, long clockTicks, Vec3 pos) {
		return Math.floorMod(-(clockTicks + offsetTicks(layout, pos.x, pos.y, pos.z)), DAY_TICKS);
	}

	/**
	 * 将立方体 level 中的原版时间线层替换为采样本地时间的层。对任何其他 level 返回 false，并保留原版层。
	 */
	public static boolean addDynamicLayers(EnvironmentAttributeSystem.Builder builder, Level level) {
		if (!CubismMod.isCubeOverworld(level.dimensionTypeRegistration())) {
			return false;
		}
		State state = new State(level);
		((CubeTimeLevel) level).cubism$setCubeTime(state);
		ClockManager clocks = level.clockManager();
		level.dimensionType().timelines().forEach(timeline -> {
			Timeline value = ((Holder<Timeline>) timeline).value();
			for (EnvironmentAttribute<?> attribute : value.attributes()) {
				addTrack(builder, state, attribute, value, clocks);
			}
		});
		if (level.canHaveWeather()) {
			WeatherAttributes.addBuiltinLayers(builder, WeatherAttributes.WeatherAccess.from(level));
		}
		return true;
	}

	@SuppressWarnings("unchecked")
	private static <V, A> void addTrack(
		EnvironmentAttributeSystem.Builder builder, State state, EnvironmentAttribute<V> attribute, Timeline timeline, ClockManager clocks
	) {
		AttributeTrackSamplerAccessor<V, A> track = (AttributeTrackSamplerAccessor<V, A>) (Object) timeline.createTrackSampler(attribute, clocks);
		if (attribute == EnvironmentAttributes.MOON_PHASE) {
			// 月亮是整个立方体上的同一个天体。若用本地时间，它的月相会在本地天数变化的地方（即面的交界处）
			// 改变，所以它采用世界的时钟。
			builder.addTimeBasedLayer(attribute, (base, cacheTickId) ->
				track.cubism$modifier().apply(base, track.cubism$argumentSampler().sample(clocks.getInstance(track.cubism$clock()).totalTicks())));
		} else if (attribute.isPositional()) {
			builder.addPositionalLayer(attribute, (base, pos, interpolator) ->
				track.cubism$modifier().apply(base, track.cubism$argumentSampler().sample(state.ticks(clocks.getInstance(track.cubism$clock()).totalTicks(), state.offsetAt(pos)))));
		} else {
			// 没有位置：使用正在执行刻的实体或区块的时间，由 State.darken 设置。
			builder.addTimeBasedLayer(attribute, (base, cacheTickId) ->
				track.cubism$modifier().apply(base, track.cubism$argumentSampler().sample(state.ticks(clocks.getInstance(track.cubism$clock()).totalTicks(), state.sampleOffset))));
		}
	}

	/** 以某位置本地时间下 level 的天空变暗值运行一个操作。 */
	public static void at(Level level, double x, double y, double z, Runnable action) {
		at(level, x, y, z, () -> {
			action.run();
			return null;
		});
	}

	/**
	 * 以某位置本地时间下 level 的天空变暗值运行一个操作。原版在许多没有位置的地方为整个 level 读取同一个变暗值，
	 * 例如生物目标中的 {@code isBrightOutside}，所以在实体、区块或方块实体执行刻期间，level 持有本地值。
	 */
	public static <T> T at(Level level, double x, double y, double z, Supplier<T> action) {
		CubeTimeLevel access = (CubeTimeLevel) level;
		State state = access.cubism$cubeTime();
		SeamLayout layout = state == null ? null : SeamLayout.of(level);
		if (layout == null) {
			return action.get();
		}
		int previous = access.cubism$skyDarken();
		access.cubism$setSkyDarken(state.darken(offsetTicks(layout, x, y, z)));
		try {
			return action.get();
		} finally {
			access.cubism$setSkyDarken(previous);
		}
	}

	/** 某位置本地时间下的天空变暗值，与原版中 {@link Level#getSkyDarken} 给出的一致。 */
	public static int darkenAt(Level level, double x, double y, double z) {
		State state = ((CubeTimeLevel) level).cubism$cubeTime();
		SeamLayout layout = state == null ? null : SeamLayout.of(level);
		return layout == null ? level.getSkyDarken() : state.darken(offsetTicks(layout, x, y, z));
	}

	public static final class State {
		private final Level level;
		/** 由没有位置的属性层加到时钟上的值。在 {@link #darken} 之外为零。 */
		private int sampleOffset;
		private final Int2IntOpenHashMap darkenByOffset = new Int2IntOpenHashMap();
		private long darkenTick = Long.MIN_VALUE;
		/** 设置后，每个层对任何位置都采样此本地时间。只在 {@link #sampleAt} 内设置。 */
		private long forcedTicks;
		private boolean forced;

		State(Level level) {
			this.level = level;
		}

		private int offsetAt(Vec3 pos) {
			SeamLayout layout = SeamLayout.of(this.level);
			return layout == null ? 0 : offsetTicks(layout, pos.x, pos.y, pos.z);
		}

		private long ticks(long clockTicks, int offset) {
			return this.forced ? this.forcedTicks : clockTicks + offset;
		}

		/** 读取属性值在一天中某个本地时间时的取值，无论在何处采样。 */
		public <T> T sampleAt(long ticks, Supplier<T> action) {
			EnvironmentAttributeSystem attributes = this.level.environmentAttributes();
			this.forcedTicks = ticks;
			this.forced = true;
			attributes.invalidateTickCache();
			try {
				return action.get();
			} finally {
				this.forced = false;
				attributes.invalidateTickCache();
			}
		}

		private int darken(int offset) {
			if (this.level.getGameTime() != this.darkenTick) {
				this.darkenTick = this.level.getGameTime();
				this.darkenByOffset.clear();
			}
			int key = Math.floorMod(Math.round(offset / (float) DARKEN_STEP) * DARKEN_STEP, DAY_TICKS);
			return this.darkenByOffset.computeIfAbsent(key, k -> {
				// level 会为当前刻缓存属性值，所以在采样前后清除缓存。
				EnvironmentAttributeSystem attributes = this.level.environmentAttributes();
				this.sampleOffset = k;
				attributes.invalidateTickCache();
				float light = attributes.getDimensionValue(EnvironmentAttributes.SKY_LIGHT_LEVEL);
				this.sampleOffset = 0;
				attributes.invalidateTickCache();
				return (int) (15.0F - light);
			});
		}
	}
}
