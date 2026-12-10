package dev.cubism.seam;

import dev.cubism.mixin.entity.EntityAccessor;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 让玩家和生物能对他们在接缝对面看到的东西进行操作。对于方块，射线检测在玩家所在的区域中运行，
 * 并从拥有楔形外每个方块的面读取该方块。命中点随后移到所有者位置，使破坏、放置和打开都作用于
 * 真实的方块，服务端则在玩家所在的区域中检查触及距离。对于实体，位置在面区域之间以与接缝渲染
 * 相同的刚体运动移动。
 */
public final class SeamInteraction {
	private SeamInteraction() {}

	/**
	 * 当某线程移动营火烟雾时为 true：此时其碰撞跳过接缝测试。烟雾上升，而楔形向上变宽，所以烟雾
	 * 除了在对角线处的漂移外都留在自己的楔形中。一个村庄会让数百个烟雾粒子存活，而对它们接触的每个
	 * 方块做楔形测试曾占渲染线程的 14%（#19）。
	 */
	public static final ThreadLocal<Boolean> SMOKE_COLLISION = ThreadLocal.withInitial(() -> Boolean.FALSE);

	/**
	 * 在客户端预测物品使用的线程，否则为 null。在单人游戏中服务端运行于同一进程，所以一个普通标志
	 * 也会切换服务端线程的读取。
	 */
	private static volatile @Nullable Thread predicting;

	/** 客户端线程预测物品使用期间为 true，此时客户端的读写会跨越接缝。 */
	public static boolean predicting() {
		return predicting == Thread.currentThread();
	}

	public static <T> T predict(Supplier<T> use) {
		predicting = Thread.currentThread();
		try {
			return use.get();
		} finally {
			predicting = null;
		}
	}

	/**
	 * 原版射线检测，只是楔形外的方块在其所有者面的坐标系中测试：射线以面运动移到那里，命中点再移回来。
	 * 因此方块的形状具有接缝渲染所显示的朝向。
	 */
	public static BlockHitResult clip(Level level, SeamLayout layout, ClipContext context) {
		int[] owner = new int[3];
		return BlockGetter.traverseBlocks(context.getFrom(), context.getTo(), context, (c, pos) -> {
			if (layout.insideWedge(pos.getX(), pos.getY(), pos.getZ()) || !layout.ownerStorage(pos.getX(), pos.getY(), pos.getZ(), owner)) {
				return clipBlock(level, c, c.getFrom(), c.getTo(), pos);
			}
			int face = layout.faceIndexAt(pos.getX());
			int ownerFace = layout.faceIndexAt(owner[0]);
			int[] there = layout.motion(face, ownerFace);
			BlockHitResult hit = clipBlock(level, c, move(there, c.getFrom()), move(there, c.getTo()), new BlockPos(owner[0], owner[1], owner[2]));
			if (hit == null) {
				return null;
			}
			int[] back = layout.motion(ownerFace, face);
			Vec3 normal = rotate(back, Vec3.atLowerCornerOf(hit.getDirection().getUnitVec3i()));
			return new BlockHitResult(move(back, hit.getLocation()), Direction.getApproximateNearest(normal.x, normal.y, normal.z), pos.immutable(), hit.isInside());
		}, c -> {
			Vec3 delta = c.getFrom().subtract(c.getTo());
			return BlockHitResult.miss(c.getTo(), Direction.getApproximateNearest(delta.x, delta.y, delta.z), BlockPos.containing(c.getTo()));
		});
	}

	/** {@link BlockGetter#clip} 中原版射线检测的逐方块步骤，用于从 {@code from} 到 {@code to} 的射线。 */
	private static @Nullable BlockHitResult clipBlock(Level level, ClipContext context, Vec3 from, Vec3 to, BlockPos pos) {
		BlockState blockState = level.getBlockState(pos);
		FluidState fluidState = level.getFluidState(pos);
		BlockHitResult blockResult = level.clipWithInteractionOverride(from, to, pos, context.getBlockShape(blockState, level, pos), blockState);
		BlockHitResult liquidResult = context.getFluidShape(fluidState, level, pos).clip(from, to, pos);
		double blockDistanceSquared = blockResult == null ? Double.MAX_VALUE : from.distanceToSqr(blockResult.getLocation());
		double liquidDistanceSquared = liquidResult == null ? Double.MAX_VALUE : from.distanceToSqr(liquidResult.getLocation());
		return blockDistanceSquared <= liquidDistanceSquared ? blockResult : liquidResult;
	}

	public static Vec3 move(int[] m, Vec3 v) {
		return rotate(m, v).add(m[9], m[10], m[11]);
	}

	/** 将楔形外的方块命中移到所有者位置，使用与渲染相同的刚体运动。 */
	public static HitResult toOwner(SeamLayout layout, HitResult hit) {
		if (!(hit instanceof BlockHitResult block) || hit.getType() == HitResult.Type.MISS) {
			return hit;
		}
		BlockPos pos = block.getBlockPos();
		int[] owner = new int[3];
		if (layout.insideWedge(pos.getX(), pos.getY(), pos.getZ()) || !layout.ownerStorage(pos.getX(), pos.getY(), pos.getZ(), owner)) {
			return hit;
		}
		int[] m = layout.motionBetween(pos.getX(), owner[0]);
		Vec3 location = move(m, block.getLocation());
		Vec3 normal = rotate(m, Vec3.atLowerCornerOf(block.getDirection().getUnitVec3i()));
		Direction direction = Direction.getApproximateNearest(normal.x, normal.y, normal.z);
		return new BlockHitResult(location, direction, new BlockPos(owner[0], owner[1], owner[2]), block.isInside());
	}

	/**
	 * 另一个面区域的方块在 {@code storageX} 所在区域中显示的位置：在该区域的楔形之外、接缝渲染绘制它的
	 * 地方，或者在太空中它的立方体坐标处。两者在同一区域时返回 null。
	 */
	public static @Nullable BlockPos inRegionOf(SeamLayout layout, BlockPos pos, int storageX) {
		if (!layout.inRegion(pos.getX(), pos.getZ())) {
			return null;
		}
		int from = layout.faceIndexAt(pos.getX());
		// 从太空看，面的方块显示在太空区域中其立方体坐标处。
		int to = layout.regionOfX(storageX);
		if (from == to) {
			return null;
		}
		int[] p = new int[3];
		layout.toCube(from, pos.getX(), pos.getY(), pos.getZ(), p);
		layout.toStorage(to, p[0], p[1], p[2], p);
		return new BlockPos(p[0], p[1], p[2]);
	}

	/** 某存储坐标对应的真实方块的位置：在其楔形内时为自身，否则为所有者位置。 */
	public static BlockPos owner(SeamLayout layout, BlockPos pos) {
		int[] owner = new int[3];
		if (layout.insideWedge(pos.getX(), pos.getY(), pos.getZ()) || !layout.ownerStorage(pos.getX(), pos.getY(), pos.getZ(), owner)) {
			return pos;
		}
		return new BlockPos(owner[0], owner[1], owner[2]);
	}

	/** 所有者的区块已加载时，存储坐标的所有者位置，否则为 null。 */
	public static @Nullable BlockPos loadedOwner(Level level, SeamLayout layout, BlockPos pos) {
		BlockPos owner = owner(layout, pos);
		return owner == pos || level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(owner.getX()), SectionPos.blockToSectionCoord(owner.getZ())) != null
			? owner
			: null;
	}

	/**
	 * 当 {@code box} 中有方块位于楔形之外且其所有者的区块未加载时为 true。在该区块加载前，那个方块读作
	 * 被清空的空气，没有碰撞也没有支撑。原版从不在未加载区块旁边执行刻，而接缝对面的区块不在该规则内。
	 */
	public static boolean ownerMissing(Level level, SeamLayout layout, AABB box) {
		Vec3 center = box.getCenter();
		int face = regionFace(layout, center.x, center.z);
		double size = Math.max(box.getXsize(), Math.max(box.getYsize(), box.getZsize()));
		if (face < 0 || face == SeamLayout.SPACE || layout.pastWedge(face, center.x, center.y, center.z) < -size - 1.0) {
			return false;
		}
		for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
			if (loadedOwner(level, layout, pos) == null) {
				return true;
			}
		}
		return false;
	}

	/**
	 * 某存储坐标的真实方块，在楔形外时从所有者面读取。所有者区块未加载时，这里给出屏障，使任何东西都不会
	 * 落入或流入楔形旁被清空的空间。
	 */
	public static BlockState stateAcrossSeam(ServerLevel level, SeamLayout layout, BlockPos pos) {
		BlockPos owner = owner(layout, pos);
		if (level.isOutsideBuildHeight(owner)) {
			return level.getBlockState(owner);
		}
		// Level.getBlockState 会等待尚未完成的区块。在完成生成的区块中，流体会读取其周围的区块，
		// 而这一等待曾在它们生成时让服务端线程卡住 5 秒。
		LevelChunk chunk = level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(owner.getX()), SectionPos.blockToSectionCoord(owner.getZ()));
		return chunk == null ? Blocks.BARRIER.defaultBlockState() : chunk.getBlockState(owner);
	}

	public static int @Nullable [] regionMotion(SeamLayout layout, double fromX, double fromZ, double toX, double toZ) {
		int from = regionFace(layout, fromX, fromZ);
		int to = regionFace(layout, toX, toZ);
		return from < 0 || to < 0 || from == to ? null : layout.motion(from, to);
	}

	/** 一个面区域的位置跨过接缝后在 {@code (atX, atZ)} 所在区域中显示的位置。 */
	public static Vec3 intoRegionOf(SeamLayout layout, Vec3 pos, double atX, double atZ) {
		int[] m = regionMotion(layout, pos.x, pos.z, atX, atZ);
		return m == null ? pos : move(m, pos);
	}

	/** 一个面区域的盒子在 {@code (atX, atZ)} 所在区域中显示的位置。盒子的中心决定盒子所属的区域。 */
	public static AABB intoRegionOf(SeamLayout layout, AABB box, double atX, double atZ) {
		Vec3 center = box.getCenter();
		int[] m = regionMotion(layout, center.x, center.z, atX, atZ);
		return m == null ? box : new AABB(move(m, box.getMinPosition()), move(m, box.getMaxPosition()));
	}

	/** 将 {@code (fromX, fromZ)} 所在区域的方向转换到 {@code (toX, toZ)} 所在区域。 */
	public static Vec3 turnIntoRegionOf(SeamLayout layout, Vec3 direction, double fromX, double fromZ, double toX, double toZ) {
		int[] m = regionMotion(layout, fromX, fromZ, toX, toZ);
		return m == null ? direction : rotate(m, direction);
	}

	/** 从 {@code from} 的面区域到 {@code to} 的面区域的运动；两者共享区域或其一不在任何区域时为 null。 */
	public static int @Nullable [] blockMotion(SeamLayout layout, BlockPos from, BlockPos to) {
		return regionMotion(layout, from.getX() + 0.5, from.getZ() + 0.5, to.getX() + 0.5, to.getZ() + 0.5);
	}

	public static Direction rotate(int[] m, Direction direction) {
		Vec3 v = rotate(m, Vec3.atLowerCornerOf(direction.getUnitVec3i()));
		return Direction.getApproximateNearest(v.x, v.y, v.z);
	}

	/**
	 * 玩家面朝的水平方向，在另一面区域中某方块位置的坐标系下表示；玩家在同一区域时为 null。当朝向变为
	 * 竖直时（例如玩家越过棱看向相邻面），改用转换后的向下方向作为朝向。
	 */
	public static @Nullable Vec3 placerFacing(Level level, @Nullable Player player, BlockPos pos) {
		SeamLayout layout = SeamLayout.of(level);
		int[] m = layout == null || player == null ? null
			: regionMotion(layout, player.getX(), player.getZ(), pos.getX() + 0.5, pos.getZ() + 0.5);
		if (m == null) {
			return null;
		}
		Vec3 turned = rotate(m, player.getViewVector(1.0F));
		if (turned.x * turned.x + turned.z * turned.z < 1.0E-4) {
			turned = rotate(m, new Vec3(0.0, -1.0, 0.0));
		}
		return new Vec3(turned.x, 0.0, turned.z).normalize();
	}

	/**
	 * 在目标被移入生物所在区域（即接缝渲染显示它的位置）的情况下执行生物攻击。因此瞄准、火球方向和
	 * 提前量都使用显示的位置。之后目标以逆运动移回，这也保留了攻击造成的击退，并转换到真实坐标系中。
	 * 只有字段被移动：目标不会更换实体区段或区块。
	 */
	public static void withTargetShown(Entity mob, @Nullable Entity target, Runnable action) {
		SeamLayout layout = target == null ? null : SeamLayout.of(mob.level());
		int[] m = layout == null ? null : regionMotion(layout, target.getX(), target.getZ(), mob.getX(), mob.getZ());
		if (m == null) {
			action.run();
			return;
		}
		int[] back = layout.motion(regionFace(layout, mob.getX(), mob.getZ()), regionFace(layout, target.getX(), target.getZ()));
		Vec3 before = target.position();
		place(target, m);
		try {
			action.run();
		} finally {
			place(target, back);
			if (dev.cubism.debug.LoadTrace.active() && target.position().distanceToSqr(before) > 1.0E-6) {
				dev.cubism.debug.LoadTrace.event("target not back after a seam attack: " + target + " was " + before + " by " + mob);
			}
		}
	}

	private static void place(Entity entity, int[] m) {
		EntityAccessor access = (EntityAccessor) entity;
		AABB box = entity.getBoundingBox();
		access.cubism$setPositionField(move(m, entity.position()));
		access.cubism$setBoundingBoxField(new AABB(move(m, box.getMinPosition()), move(m, box.getMaxPosition())));
		access.cubism$setDeltaMovementField(rotate(m, entity.getDeltaMovement()));
	}

	/**
	 * 在 {@code (atX, atZ)} 所在区域的盒子中搜索实体，同时找出跨接缝显示在该盒子中的实体。盒子会移入
	 * 每个相邻面区域进行第二次搜索。找到的实体保持其存储位置。
	 */
	public static <T> List<T> acrossSeams(SeamLayout layout, double atX, double atZ, AABB box, Function<AABB, List<T>> search) {
		List<T> found = search.apply(box);
		int face = regionFace(layout, atX, atZ);
		if (face < 0) {
			return found;
		}
		List<T> all = new ArrayList<>(found);
		int regions = layout.hasSpace() ? SeamLayout.SPACE + 1 : SeamLayout.FACES.length;
		for (int other = 0; other < regions; other++) {
			int[] m = layout.motion(face, other);
			// 太空与每个面共享空气。
			if (layout.sharesSeam(face, other) || other != face && (face == SeamLayout.SPACE || other == SeamLayout.SPACE)) {
				all.addAll(search.apply(new AABB(move(m, box.getMinPosition()), move(m, box.getMaxPosition()))));
			}
		}
		return all;
	}

	/** 某位置所在的区域：面索引、{@link SeamLayout#SPACE}，或 -1 表示不属于任何区域。 */
	public static int regionFace(SeamLayout layout, double x, double z) {
		return layout.regionAt(Mth.floor(x), Mth.floor(z));
	}

	public static Vec3 rotate(int[] m, Vec3 v) {
		return new Vec3(
			m[0] * v.x + m[1] * v.y + m[2] * v.z,
			m[3] * v.x + m[4] * v.y + m[5] * v.z,
			m[6] * v.x + m[7] * v.y + m[8] * v.z
		);
	}
}
