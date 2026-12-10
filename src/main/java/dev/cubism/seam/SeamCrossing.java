package dev.cubism.seam;

import com.mojang.datafixers.util.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import dev.cubism.gravity.GravityEntityAccess;
import dev.cubism.gravity.GravityLock;
import dev.cubism.cube.SeamLayout;
import dev.cubism.debug.LoadTrace;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 将越过其楔形对角线的实体移入拥有其位置的那个面的区域。位置、
 * 速度和视角都经过与接缝渲染相同的刚体变换，因此视野不会
 * 跳变；只有重力方向会改变。
 */
public final class SeamCrossing {
	/**
	 * 实体中心必须越过对角线多远才会穿越，以方块为单位。在任一面的重力下，
	 * 圆角棱都向对角线倾斜下降，因此处于这道谷中的实体会频繁地来回穿越。
	 */
	public static final double MARGIN = 1.0;
	/**
	 * 超过此距离时，实体即使下方没有地面也会穿越。否则，深深越过对角线的坠落
	 * 可能让实体停留在新坐标系中没有地面的斜坡上，被错误面的重力所牵引。
	 */
	public static final double FORCED_MARGIN = 3.0;
	/** 旁观者会在角落附近飞行，那里三条对角线交汇，每次穿越都会旋转视角。 */
	private static final double SPECTATOR_MARGIN = 4.0;
	/**
	 * 玩家在自己的客户端上于 {@link #MARGIN} 处穿越，服务器随新区域中的第一次移动
	 * 跟随。只有当客户端没有穿越时，服务器才会自行让玩家穿越，这样它迟到的传送不会把
	 * 已经穿越的客户端拉回去。玩家操控的载具同理。
	 */
	private static final double PLAYER_BACKUP_MARGIN = 4.0;
	/** 客户端将其玩家移入和移出太空，服务器则只在晚这么多格之后才这样做。 */
	private static final double PLAYER_SPACE_SLACK = 4.0;
	/** 在新坐标系中，地面必须位于脚下多远以内，以方块为单位。 */
	private static final double GROUND_DEPTH = 0.5;

	/** 矿车到达时，距跨越棱的铁轨中点朝棱方向最多多远，以方块为单位。 */
	private static final double RAIL_EDGE_INSET = 0.45;
	/** 矿车所用的棱的水平顶部：在对角线两侧各这么多格，即横跨切角的铁轨以及其旁边的一条铁轨。 */
	private static final double LEVEL_TOP = 1.5;

	/**
	 * 正从棱前的铁轨前往棱对面铁轨途中的矿车，见 {@link #guideAcross}。
	 * {@code velocity} 是矿车每步每格的水平速度，它在对面的铁轨上会恢复该速度。
	 */
	private record Guide(TeleportTransition arrival, double speed, double velocity) {}

	private static final Map<AbstractMinecart, Guide> GUIDED = new WeakHashMap<>();
	/**
	 * 比此速度慢的矿车会在越过间隙时加速到该速度，以每刻方块数计，这样它不会停在棱上。若从
	 * 起点固定为 0.05，缓慢爬过棱顶的矿车会冲过间隙并停在铁轨上。
	 */
	private static final double MIN_GUIDE_SPEED = 0.03;
	/** 慢速矿车在越过间隙时每刻加速多少，以每刻方块数计。 */
	private static final double GUIDE_ACCELERATION = 0.002;

	private SeamCrossing() {}

	public static void tick(ServerLevel level) {
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null) {
			return;
		}
		List<Entity> crossing = new ArrayList<>();
		List<TeleportTransition> transitions = new ArrayList<>();
		// landsOn 可能会等待区块加载，期间运行的任务会向 level 添加实体。
		List<Entity> entities = new ArrayList<>();
		level.getAllEntities().forEach(entities::add);
		for (Entity entity : entities) {
			// 乘客随承载它的载具一起穿越。飞行中的玩家在自己的客户端上穿越，
			// 服务器在移动到达时跟随：从这里发起穿越会把快速滑翔的玩家拉回。
			// 受引导的矿车正越过对角线前往对面的铁轨，并留在该面。
			if (entity.isPassenger() || entity instanceof Player player && flies(player) || entity instanceof AbstractMinecart guided && GUIDED.containsKey(guided)) {
				continue;
			}
			Vec3 middle = entity.getBoundingBox().getCenter();
			int region = SeamInteraction.regionFace(layout, middle.x, middle.z);
			int toSpace = spaceTarget(layout, entity, region, entity instanceof ServerPlayer || ridden(entity) != null ? PLAYER_SPACE_SLACK : 0.0);
			if (toSpace >= 0) {
				crossing.add(entity);
				transitions.add(transition(level, layout, entity, toSpace));
				continue;
			}
			// 在太空中附近没有对角线，锁定会沿其面的下方牵引（见 GravityLock.lockFace）。
			if (region == SeamLayout.SPACE) {
				continue;
			}
			// 强制指定的面会立即把实体移到那里。玩家在自己的客户端上移动，与穿越时相同。
			int forced = GravityLock.forcedFace(entity);
			if (forced >= 0 && !(entity instanceof Player) && forced != SeamInteraction.regionFace(layout, entity.getX(), entity.getZ())) {
				crossing.add(entity);
				transitions.add(transition(level, layout, entity, forced));
				continue;
			}
			if (GravityLock.locked(entity)) {
				continue;
			}
			TeleportTransition onRail = railHandoff(level, layout, entity, region);
			if (onRail != null) {
				// 矿车像任何物体一样越过棱翻转，并从那里穿过间隙前往对面的铁轨。
				AbstractMinecart cart = (AbstractMinecart) entity;
				// 穿越间隙的速度等于矿车在铁轨上的速度：即它的最后一步。原版移动快速矿车的距离小于
				// 其速度，水平方向最多每刻 0.4 格，因此速度在斜坡上较慢、在平地上较快。
				double step = cart.position().distanceTo(new Vec3(cart.xo, cart.yo, cart.zo));
				double horizontal = cart.getDeltaMovement().horizontalDistance();
				GUIDED.put(cart, new Guide(onRail, step, step > 1.0E-4 ? horizontal / step : 1.0));
				if (LoadTrace.active()) {
					LoadTrace.event("cart " + cart.getId() + " guided to " + onRail.position() + " from step " + step + " velocity " + horizontal);
				}
				crossing.add(entity);
				// 沿铁轨的速度延续到对面铁轨的方向上。若随物体一起旋转，它会指向上方或下方，
				// 客户端会停止滚动声音直到下一次更新。
				Turned turned = turned(layout, entity, SeamInteraction.regionFace(layout, onRail.position().x, onRail.position().z));
				transitions.add(new TeleportTransition(level, turned.position(), onRail.deltaMovement().scale(cart.getDeltaMovement().horizontalDistance()),
					turned.yRot(), turned.xRot(), TeleportTransition.DO_NOTHING));
				continue;
			}
			Vec3 center = entity.getBoundingBox().getCenter();
			if (LoadTrace.active() && !(entity instanceof Player) && SeamInteraction.regionFace(layout, center.x, center.z) < 0) {
				LoadTrace.event("entity outside every face: " + entity);
			}
			boolean spectator = entity.isSpectator();
			int face = layout.crossingFace(center.x, center.y, center.z, spectator ? SPECTATOR_MARGIN : entity instanceof ServerPlayer || ridden(entity) != null ? PLAYER_BACKUP_MARGIN : MARGIN);
			if (face < 0) {
				continue;
			}
			face = layout.crossingTarget(region, face, center.x, center.y, center.z);
			TeleportTransition transition = transition(level, layout, entity, face);
			if (spectator || face == SeamLayout.SPACE || layout.crossingFace(center.x, center.y, center.z, FORCED_MARGIN) >= 0 || landsOn(level, entity, transition.position())) {
				crossing.add(entity);
				transitions.add(transition);
			}
		}
		for (int i = 0; i < crossing.size(); i++) {
			Entity entity = crossing.get(i);
			Vec3 to = transitions.get(i).position();
			int toFace = SeamInteraction.regionFace(layout, to.x, to.z);
			if (toFace == SeamLayout.SPACE) {
				((GravityEntityAccess) entity).cubism$setSpaceFace(SeamInteraction.regionFace(layout, entity.getX(), entity.getZ()));
			}
			// 原版按未旋转的偏移移动乘客，只旋转其偏航角。每个乘客在载具之后
			// 获得各自旋转后的过渡，这样骑乘者能保持其视角。
			List<Entity> passengers = new ArrayList<>();
			entity.getIndirectPassengers().forEach(passengers::add);
			List<TeleportTransition> passengerTransitions = new ArrayList<>();
			for (Entity passenger : passengers) {
				passengerTransitions.add(transition(level, layout, passenger, toFace).transitionAsPassenger());
				if (LoadTrace.active()) {
					LoadTrace.event(String.format(Locale.ROOT, "server: vehicle %d crosses %s -> %s, passenger %d %s -> %s",
						entity.getId(), entity.position(), to, passenger.getId(), passenger.position(), passengerTransitions.getLast().position()));
				}
			}
			if (entity instanceof AbstractMinecart cart && cart.getBehavior() instanceof NewMinecartBehavior behavior) {
				carrySteps(layout, cart, behavior, SeamInteraction.regionFace(layout, entity.getX(), entity.getZ()), toFace, transitions.get(i));
			}
			stopPath(entity.teleport(transitions.get(i)));
			// 原版会立即向骑乘者发送其载具的传送，夹在每隔几刻一次的位置更新之间。
			// 客户端将载具平滑过渡到该位置，然后静止直到下一次更新，造成骑乘时的一次颠簸。
			// 位置更新从这一刻起重新开始。实验性矿车物理的客户端会在三刻内平滑经过每次
			// 更新：在上一次之后一刻到达的更新会单独停留一步，矿车速度降为三分之一。
			if (!passengers.isEmpty() && !(entity instanceof AbstractMinecart cart && cart.getBehavior() instanceof NewMinecartBehavior)) {
				entity.syncPosition = true;
			}
			for (int j = 0; j < passengers.size(); j++) {
				TeleportTransition passengerTransition = passengerTransitions.get(j);
				// 骑乘者的客户端会在载具到达新区域时旋转其视角（CubeFlight.carriedAcross）。
				// 从这里发出的旋转数据包会先于载具到达，使视野提前一刻旋转。
				stopPath(passengers.get(j).teleport(passengerTransition));
			}
		}
	}

	/**
	 * 本刻中实验性矿车物理所走的各步（客户端会平滑经过它们）随矿车一起
	 * 移入新区域，并以对面铁轨上的位置作为结束。分处两个区域的步会使矿车平滑穿过
	 * 它们之间的虚空。
	 */
	private static void carrySteps(SeamLayout layout, AbstractMinecart cart, NewMinecartBehavior behavior, int from, int to, TeleportTransition end) {
		int[] m = layout.motion(from, to);
		boolean flipped = cart.isFlipped();
		behavior.lerpSteps.replaceAll(step -> turnedStep(m, step, cart));
		// 客户端从它绘制矿车的位置继续平滑过渡到这一终点，而不会前往传送的位置。
		Vec3 last = behavior.lerpSteps.isEmpty() ? end.position() : behavior.lerpSteps.getLast().position();
		if (behavior.lerpSteps.isEmpty() || last.distanceToSqr(end.position()) > 1.0E-10) {
			// 矿车沿着两条铁轨之间穿越间隙的路径朝向，就像在斜坡上一样。
			Vec3 across = end.position().subtract(last);
			float[] rotation = across.horizontalDistanceSqr() > 1.0E-10 ? stepRotation(across, flipped) : new float[] {end.yRot(), end.xRot()};
			behavior.lerpSteps.add(new NewMinecartBehavior.MinecartStep(end.position(), end.deltaMovement(), rotation[0], rotation[1], (float) Math.max(across.length(), 1.0E-3)));
		}
	}

	/**
	 * 实验性矿车物理的一步，移入另一个面区域，矿车朝向保持不变。
	 * 该步绕矿车中部旋转，与矿车本身一样（见 {@link #turned}）。若绕脚部旋转，各步会
	 * 偏离矿车 0.35 格，矿车会在它们之间来回移动。
	 * <p>
	 * 客户端不知道服务器的 {@code isFlipped}，但错误的值会先反转该步，再反转旋转后的
	 * 步，结果得到相同的步。
	 */
	public static NewMinecartBehavior.MinecartStep turnedStep(int[] m, NewMinecartBehavior.MinecartStep step, AbstractMinecart cart) {
		boolean flipped = cart.isFlipped();
		float yRot = flipped ? step.yRot() - 180.0F : step.yRot();
		float xRot = flipped ? -step.xRot() : step.xRot();
		double yaw = Math.toRadians(180.0F - yRot);
		double pitch = Math.toRadians(xRot);
		Vec3 facing = SeamInteraction.rotate(m, new Vec3(Math.cos(yaw) * Math.cos(pitch), Math.sin(pitch), Math.sin(yaw) * Math.cos(pitch)));
		Vec3 heading = facing.horizontal();
		// 在棱处行驶的矿车在新区域中会直指上方或下方，其余部分的偏航角只是噪声：
		// 矿车会在各步之间打转。向上方向延续为远离棱的方向，就像越过棱顶一样。
		if (heading.lengthSqr() < 1.0E-6) {
			heading = SeamInteraction.rotate(m, new Vec3(0.0, -1.0, 0.0)).horizontal().scale(Math.signum(facing.y));
		}
		// 俯仰角取旋转后朝向的俯仰角。铁轨的俯仰角最多 45 度，但旋转后的可达
		// 90 度：若限制在 45 度，矿车在棱附近会比其路径更平，然后在穿越时翻倒。
		float yRotTurned = stepYaw(heading);
		float xRotTurned = (float) Math.toDegrees(Math.asin(Math.clamp(facing.y, -1.0, 1.0)));
		return new NewMinecartBehavior.MinecartStep(turnedFeet(m, cart, step.position()), SeamInteraction.rotate(m, step.movement()),
			flipped ? yRotTurned + 180.0F : yRotTurned, flipped ? -xRotTurned : xRotTurned, step.weight());
	}

	/** {@code entity} 位于 {@code feet} 的脚部位置，经面变换 {@code m} 绕其中部移动后的结果，与 {@link #turned} 旋转物体的方式相同。 */
	public static Vec3 turnedFeet(int[] m, Entity entity, Vec3 feet) {
		double halfHeight = entity.getBbHeight() / 2.0;
		return SeamInteraction.move(m, feet.add(0.0, halfHeight, 0.0)).subtract(0.0, halfHeight, 0.0);
	}

	/** 实验性矿车物理中，沿 {@code direction} 移动的矿车的偏航角。 */
	private static float stepYaw(Vec3 direction) {
		return 180.0F - (float) Math.toDegrees(Math.atan2(direction.z, direction.x));
	}

	/** 实验性矿车物理中，沿 {@code direction} 移动的矿车的偏航角和俯仰角。 */
	private static float[] stepRotation(Vec3 direction, boolean flipped) {
		float yRot = stepYaw(direction);
		float xRot = Math.clamp((float) Math.toDegrees(Math.atan2(direction.y, direction.horizontalDistance())), -45.0F, 45.0F);
		return flipped ? new float[] {yRot + 180.0F, -xRot} : new float[] {yRot, xRot};
	}

	/**
	 * 将矿车从棱前的最后一段铁轨移到越过棱继续延伸的铁轨上，否则返回 null。从这个面
	 * 看，对面的铁轨读作空气，因为铁轨无法旋转 90 度，所以原版会让矿车驶出末端：
	 * 它会以朝下旋转的速度落到下一个面上并滚回来。交接从最后一段铁轨的外侧
	 * 半段开始（矿车在那里抵住下一个面而停下），并保持速度，旋转为指向远离
	 * 棱的方向。
	 */
	public static @Nullable TeleportTransition railHandoff(ServerLevel level, SeamLayout layout, Entity entity, int region) {
		if (!(entity instanceof AbstractMinecart cart)) {
			return null;
		}
		Vec3 velocity = cart.getDeltaMovement();
		if (velocity.horizontalDistanceSqr() < 1.0E-6) {
			return null;
		}
		BlockPos rail = cart.getCurrentBlockPosOrRailBelow();
		if (!BaseRailBlock.isRail(level.getBlockState(rail))) {
			// 实验性物理会先把矿车移到最后一段铁轨的末端，然后才发现其后没有铁轨。
			BlockPos behind = BlockPos.containing(cart.position().subtract(velocity.horizontal().normalize().scale(0.5)));
			rail = BaseRailBlock.isRail(level.getBlockState(behind)) ? behind : behind.below();
		}
		BlockState state = level.getBlockState(rail);
		if (!BaseRailBlock.isRail(state)) {
			return null;
		}
		Pair<Vec3i, Vec3i> exits = AbstractMinecart.exits(railShape(state));
		for (Vec3i exit : List.of(exits.getFirst(), exits.getSecond())) {
			double along = velocity.x * exit.getX() + velocity.z * exit.getZ();
			double past = (cart.getX() - rail.getX() - 0.5) * exit.getX() + (cart.getZ() - rail.getZ() - 0.5) * exit.getZ();
			if (along <= 0.0 || past < 0.0) {
				continue;
			}
			BlockPos next = rail.offset(exit.getX(), 0, exit.getZ());
			TeleportTransition handoff = null;
			// 下一段铁轨可能高一格或低一格，就像在斜坡上一样。那里若是这个面上的铁轨，就是普通轨道。
			for (BlockPos cell : List.of(next.above(), next, next.below())) {
				if (layout.insideWedge(cell.getX(), cell.getY(), cell.getZ())) {
					if (BaseRailBlock.isRail(level.getBlockState(cell))) {
						return null;
					}
				} else if (handoff == null) {
					handoff = railAcross(level, layout, cart, region, cell, exit);
				}
			}
			if (handoff != null) {
				return handoff;
			}
		}
		return null;
	}

	/**
	 * 在 {@code cell} 附近越过棱的对面铁轨上的位置，{@code cell} 是位于 {@code region} 楔形之外的位置：
	 * 即所属面上、距所属位置一格以内、且有朝向棱的出口的铁轨。距旋转后
	 * 矿车最近的那个胜出。
	 */
	private static @Nullable TeleportTransition railAcross(ServerLevel level, SeamLayout layout, AbstractMinecart cart, int region, BlockPos cell, Vec3i exit) {
		BlockPos owner = SeamInteraction.loadedOwner(level, layout, cell);
		if (owner == null || owner == cell) {
			return null;
		}
		int face = layout.faceIndexAt(owner.getX());
		Vec3 away = awayFromEdge(layout, region, face);
		Vec3 turned = turned(layout, cart, face).position();
		BlockPos best = null;
		double bestDistance = Double.MAX_VALUE;
		for (BlockPos pos : BlockPos.betweenClosed(owner.offset(-1, -1, -1), owner.offset(1, 1, 1))) {
			BlockState state = level.getBlockState(pos);
			if (!BaseRailBlock.isRail(state) || !layout.insideWedge(pos.getX(), pos.getY(), pos.getZ())) {
				continue;
			}
			Pair<Vec3i, Vec3i> exits = AbstractMinecart.exits(railShape(state));
			boolean towardEdge = false;
			for (Vec3i e : List.of(exits.getFirst(), exits.getSecond())) {
				towardEdge |= e.getX() * away.x + e.getZ() * away.z < -0.5;
			}
			double distance = turned.distanceToSqr(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
			if (towardEdge && distance < bestDistance) {
				best = pos.immutable();
				bestDistance = distance;
			}
		}
		if (best == null) {
			return null;
		}
		// 矿车保持其相对于移动方向的偏航角，因此其翻转状态保持正确。实验性
		// 物理的偏航角朝相反方向旋转。
		float turn = (float) Math.toDegrees(Math.atan2(away.z, away.x) - Math.atan2(exit.getZ(), exit.getX()));
		float yRot = cart.getYRot() + (cart.getBehavior() instanceof NewMinecartBehavior ? -turn : turn);
		// 矿车到达旋转后沿铁轨所处的位置，但不会比铁轨末端更靠近棱。
		RailShape shape = railShape(level.getBlockState(best));
		double along = (turned.x - best.getX() - 0.5) * away.x + (turned.z - best.getZ() - 0.5) * away.z;
		along = Math.clamp(along, -RAIL_EDGE_INSET, 0.5);
		double x = best.getX() + 0.5 + away.x * along;
		double z = best.getZ() + 0.5 + away.z * along;
		return new TeleportTransition(level, new Vec3(x, best.getY() + 0.0625 + railHeight(shape, x - best.getX(), z - best.getZ()), z),
			// 从铁轨末端继续前进的方向，引导会在矿车到达时赋予其该方向上的速度。
			new Vec3(away.x, 0.0, away.z), yRot, cart.getXRot(), TeleportTransition.DO_NOTHING);
	}

	/** 对于来自面 {@code from} 的物体，在面 {@code to} 上远离棱的方向：即旋转后的 {@code from} 的下方。 */
	public static Vec3 awayFromEdge(SeamLayout layout, int from, int to) {
		return SeamInteraction.rotate(layout.motion(from, to), new Vec3(0.0, -1.0, 0.0));
	}

	/**
	 * 位于 {@code rail} 的铁轨在其 {@code way} 一侧越过棱所连接的下一个面的铁轨，否则为 null。与
	 * 原版一样，相邻铁轨位于其旁边、高一格或低一格处。在楔形之外，这些格在其所属位置
	 * 读取。那里若是这个面上的铁轨，则属于原版相邻关系，结果为 null。
	 */
	public static @Nullable BlockPos railMeeting(ServerLevel level, SeamLayout layout, BlockPos rail, Direction way) {
		BlockPos next = rail.relative(way);
		for (BlockPos cell : List.of(next, next.above(), next.below())) {
			BlockPos owner = SeamInteraction.loadedOwner(level, layout, cell);
			if (owner != null && BaseRailBlock.isRail(level.getBlockState(owner))) {
				return owner == cell ? null : owner;
			}
		}
		return null;
	}

	/** 位于 {@code across} 的铁轨朝向其与 {@code from} 所在面共享的棱的那一侧。 */
	public static Direction towardEdge(SeamLayout layout, BlockPos from, BlockPos across) {
		Vec3 away = awayFromEdge(layout, layout.faceIndexAt(from.getX()), layout.faceIndexAt(across.getX()));
		return Direction.getApproximateNearest(-away.x, 0.0, -away.z);
	}

	/**
	 * 当位于 {@code pos} 的铁轨能在其 {@code side} 一侧接受连接时为 true：它在那里已有连接，或者有一个
	 * 空闲的端点，与原版相同。直铁轨（例如动力铁轨）只在与其保留的端点成一直线时接受连接。
	 */
	public static boolean railCanMeet(ServerLevel level, SeamLayout layout, BlockPos pos, Direction side) {
		return railShapeMeeting(level, layout, pos, side) != null;
	}

	/** 当处于 {@code state} 的铁轨在其 {@code side} 一侧有端点时为 true。 */
	public static boolean railShapeEnds(BlockState state, Direction side) {
		return railEnds(railShape(state)).contains(side);
	}

	/** 形状为 {@code shape} 的铁轨两端所在的两个侧面。 */
	private static List<Direction> railEnds(RailShape shape) {
		Pair<Vec3i, Vec3i> exits = AbstractMinecart.exits(shape);
		return List.of(Direction.getApproximateNearest(exits.getFirst().getX(), 0.0, exits.getFirst().getZ()),
			Direction.getApproximateNearest(exits.getSecond().getX(), 0.0, exits.getSecond().getZ()));
	}

	/** 在可行时（见 {@link #railCanMeet}），将位于 {@code pos} 的铁轨转向，使其在 {@code side} 一侧连接。 */
	public static void meetRail(ServerLevel level, SeamLayout layout, BlockPos pos, Direction side) {
		BlockState state = level.getBlockState(pos);
		RailShape shape = railShapeMeeting(level, layout, pos, side);
		if (shape != null && shape != railShape(state)) {
			level.setBlockAndUpdate(pos, state.setValue(((BaseRailBlock) state.getBlock()).getShapeProperty(), shape));
		}
	}

	private static @Nullable RailShape railShapeMeeting(ServerLevel level, SeamLayout layout, BlockPos pos, Direction side) {
		BlockState state = level.getBlockState(pos);
		if (!(state.getBlock() instanceof BaseRailBlock block)) {
			return null;
		}
		RailShape shape = railShape(state);
		List<Direction> ends = railEnds(shape);
		if (ends.contains(side)) {
			return shape;
		}
		List<Direction> joined = new ArrayList<>();
		for (Direction end : ends) {
			BlockPos next = pos.relative(end);
			for (BlockPos cell : List.of(next.above(), next, next.below())) {
				if (layout.insideWedge(cell.getX(), cell.getY(), cell.getZ()) && BaseRailBlock.isRail(level.getBlockState(cell))) {
					joined.add(end);
					break;
				}
			}
		}
		if (joined.size() >= 2) {
			return null;
		}
		Direction other = joined.isEmpty() ? side.getOpposite() : joined.get(0);
		if (other == side.getOpposite()) {
			return side.getAxis() == Direction.Axis.Z ? RailShape.NORTH_SOUTH : RailShape.EAST_WEST;
		}
		if (block.isStraight()) {
			return null;
		}
		boolean north = side == Direction.NORTH || other == Direction.NORTH;
		boolean east = side == Direction.EAST || other == Direction.EAST;
		return north ? (east ? RailShape.NORTH_EAST : RailShape.NORTH_WEST) : (east ? RailShape.SOUTH_EAST : RailShape.SOUTH_WEST);
	}

	/** 铁轨方块的形状。 */
	public static RailShape railShape(BlockState rail) {
		return rail.getValue(((BaseRailBlock) rail.getBlock()).getShapeProperty());
	}

	/**
	 * 沿形状为 {@code shape} 的铁轨从其第一个出口到第二个出口的方向：一个水平单位方向，在上坡
	 * 铁轨上再加上 1 的上升或下降，因为它在一格内上升一格，尽管其两个出口相距两格。
	 */
	public static Vec3 railWay(RailShape shape) {
		Pair<Vec3i, Vec3i> exits = AbstractMinecart.exits(shape);
		Vec3i span = exits.getFirst().subtract(exits.getSecond());
		return new Vec3(span.getX(), 0.0, span.getZ()).normalize().add(0.0, Math.signum(span.getY()), 0.0);
	}

	/** 矿车在形状为 {@code shape} 的铁轨上、在方块内某处时，高出铁轨底部多少。 */
	private static double railHeight(RailShape shape, double x, double z) {
		return switch (shape) {
			case ASCENDING_EAST -> x;
			case ASCENDING_WEST -> 1.0 - x;
			case ASCENDING_SOUTH -> z;
			case ASCENDING_NORTH -> 1.0 - z;
			default -> 0.0;
		};
	}

	/**
	 * 在圆角棱上旋转后的重力作用下，铁轨坡度给矿车增加的速度；在重力竖直向下、由原版
	 * 负责增加速度的地方为 null。原版按存储坐标的下方把矿车沿上坡铁轨向下拉。两个
	 * 面在存储中都朝对角线下落，因此越过棱的矿车会遇到上坡并滚回。这个
	 * 拉力是重力沿铁轨的分量：在竖直重力下与原版相同，因此对角线上 45 度的铁轨
	 * 是水平的，而横跨旋转区的平铁轨则是斜坡。
	 * <p>
	 * 重力只在对角线上才达到 45 度，因此横跨切角的 45 度铁轨在两侧都比水平更陡，
	 * 接缝曾是一个凹陷的底部。现在棱改为像小丘一样行驶，就像重力指向立方体中心时
	 * 立方体的棱：距对角线 {@link #LEVEL_TOP} 以内的铁轨是水平的，而更外侧朝棱牵引的
	 * 铁轨会像那里的平铁轨一样改为向远离棱的方向牵引。
	 */
	public static @Nullable Vec3 slopePull(AbstractMinecart cart, RailShape shape, double slideSpeed) {
		SeamLayout layout = SeamLayout.of(cart.level());
		if (layout == null) {
			return null;
		}
		Vec3 center = cart.getBoundingBox().getCenter();
		Vec3 gravity = layout.gravity.airGravity(center.x, center.y, center.z);
		if (gravity == null) {
			return null;
		}
		Vec3 way = railWay(shape);
		Vec3 flat = way.horizontal().normalize();
		Vec3 along = way.normalize();
		// 在竖直重力下的 45 度铁轨上，这就是原版的水平 slideSpeed。
		double pull = gravity.dot(along) * 2.0 * slideSpeed;
		// 重力的水平分量指向远离棱的方向。
		double level = flat.x * gravity.x + flat.z * gravity.z;
		double tilt = Math.toDegrees(Math.atan2(Math.abs(level), -gravity.y));
		// 在对角线上旋转最快，约为每格 56 / radius 度（CubeGravity.airGravity）。
		if (tilt >= 45.0 - LEVEL_TOP * 56.0 / layout.gravity.turnRadius()) {
			return Vec3.ZERO;
		}
		if (pull * level < 0.0) {
			pull = level * 2.0 * slideSpeed;
			return new Vec3(flat.x * pull, 0.0, flat.z * pull);
		}
		return new Vec3(along.x * pull, 0.0, along.z * pull);
	}

	/**
	 * 让越过棱的矿车沿其离开的铁轨与对面铁轨之间的间隙以其速度直线移动一刻，
	 * 以代替矿车物理。该间隙沿曲线有一两格长，两个面上都没有铁轨，
	 * 跳过它会让矿车瞬间加速，骑乘者能感觉到。当矿车未被引导时返回 -1，
	 * 否则返回本刻中矿车物理仍要移动矿车的部分：只有在到达铁轨的那一刻才大于 0。
	 * 否则快速矿车会损失该刻的大部分，造成一次卡顿。
	 */
	public static double guideAcross(AbstractMinecart cart) {
		Guide guide = GUIDED.get(cart);
		if (guide == null) {
			return -1.0;
		}
		TeleportTransition arrival = guide.arrival();
		double speed = guide.speed() < MIN_GUIDE_SPEED ? Math.min(guide.speed() + GUIDE_ACCELERATION, MIN_GUIDE_SPEED) : guide.speed();
		Vec3 way = arrival.position().subtract(cart.position());
		double left = way.length();
		if (left <= speed) {
			GUIDED.remove(cart);
			guidedStep(cart, way);
			cart.setPos(arrival.position());
			// 矿车以穿越间隙时的速度继续前进，远离棱。
			cart.setDeltaMovement(arrival.deltaMovement().scale(speed * guide.velocity()));
			cart.setYRot(arrival.yRot());
			return 1.0 - left / speed;
		}
		GUIDED.put(cart, new Guide(arrival, speed, guide.velocity()));
		Vec3 step = way.scale(speed / left);
		guidedStep(cart, step);
		cart.setPos(cart.position().add(step));
		cart.setDeltaMovement(step);
		if (cart.getBehavior() instanceof NewMinecartBehavior) {
			float[] rotation = stepRotation(step, cart.isFlipped());
			cart.setYRot(rotation[0]);
			cart.setXRot(rotation[1]);
		}
		return 0.0;
	}

	/**
	 * 将实验性物理中受引导矿车的移动加入客户端要平滑经过的各步中，并像物理对其各步
	 * 加权那样按长度加权。没有步的刻曾以权重为 1 的单步发给客户端，而
	 * 到达铁轨那一刻的步只按物理所占的部分加权。客户端按权重分配其
	 * 时间：矿车在间隙上缓慢爬行，然后向前跳了两步。
	 */
	private static void guidedStep(AbstractMinecart cart, Vec3 move) {
		if (cart.getBehavior() instanceof NewMinecartBehavior behavior && move.lengthSqr() > 1.0E-10) {
			float[] rotation = stepRotation(move, cart.isFlipped());
			behavior.lerpSteps.add(new NewMinecartBehavior.MinecartStep(cart.position().add(move), move, rotation[0], rotation[1], (float) move.length()));
		}
	}

	/**
	 * 位于 {@code region} 的实体进入太空时移往的区域，见 {@link SeamLayout#spaceHandoff}，否则为 -1。
	 * Steadfast 锁定只会把它带回锁定的那个面。
	 */
	public static int spaceTarget(SeamLayout layout, Entity entity, int region, double slack) {
		Vec3 center = entity.getBoundingBox().getCenter();
		return layout.spaceHandoff(region, center.x, center.y, center.z, GravityLock.lockFace(layout, entity), slack);
	}

	/**
	 * 太空中实体所受的拉力，处于太空区域的坐标系中；当实体不在太空中时为 null。
	 * Steadfast 锁定以全强度沿其面的下方无限牵引。否则拉力为
	 * {@code CubeGravity.spacePull}，在外逸层之外为零。
	 */
	public static @Nullable Vec3 spacePull(SeamLayout layout, Entity entity) {
		if (layout.regionAt(Mth.floor(entity.getX()), Mth.floor(entity.getZ())) != SeamLayout.SPACE) {
			return null;
		}
		int lock = GravityLock.lockFace(layout, entity);
		if (lock >= 0) {
			return layout.faceDown(lock);
		}
		Vec3 center = entity.getBoundingBox().getCenter();
		Vec3 p = layout.cubeOffset(SeamLayout.SPACE, center.x, center.y, center.z);
		Vec3 pull = layout.gravity.spacePull(p.x, p.y, p.z);
		return pull == null ? Vec3.ZERO : pull;
	}

	/** 在服务器上，当包围盒下方的区块未加载时为 false，此时读取方块会等待其加载。 */
	private static boolean loaded(Level level, AABB box) {
		if (level instanceof ServerLevel server) {
			for (int chunkX = SectionPos.blockToSectionCoord(box.minX); chunkX <= SectionPos.blockToSectionCoord(box.maxX); chunkX++) {
				for (int chunkZ = SectionPos.blockToSectionCoord(box.minZ); chunkZ <= SectionPos.blockToSectionCoord(box.maxZ); chunkZ++) {
					if (!server.getChunkSource().hasChunk(chunkX, chunkZ)) {
						return false;
					}
				}
			}
		}
		return true;
	}

	/** 路径保存的是旧区域的方块坐标。生物会在下一刻规划新路径。 */
	private static void stopPath(@Nullable Entity entity) {
		if (entity instanceof Mob mob) {
			mob.getNavigation().stop();
		}
	}

	/**
	 * 当位于新脚部位置的实体不与方块重叠，并且在新坐标系中其下方有地面或周围有流体时为 true。
	 * 没有地面时，越过对角线的跳跃会穿越过去，在新重力下坠落，然后再穿越回来。
	 * 游泳者没有地面，在计入流体之前，它只会在强制边距处穿越。
	 */
	public static boolean landsOn(Level level, Entity entity, Vec3 feet) {
		AABB box = entity.getBoundingBox().move(feet.subtract(entity.position()));
		// 在未加载的区块中读取方块会让服务器线程等待它，而必须先生成的区块
		// 曾使一刻卡住 8 秒。区块就绪后实体才会穿越。
		if (!loaded(level, box)) {
			return false;
		}
		return level.noBlockCollision(entity, box)
			&& (!level.noBlockCollision(entity, box.move(0.0, -GROUND_DEPTH, 0.0)) || level.containsAnyLiquid(box));
	}

	/** 操控载具的玩家，其客户端移动该载具并因此完成其穿越；否则为 null。 */
	public static @Nullable Player ridden(Entity vehicle) {
		return vehicle.getControllingPassenger() instanceof Player player ? player : null;
	}

	/** 当玩家使用鞘翅飞行，或处于创造模式或旁观模式飞行（使用空中坐标系）时为 true。 */
	public static boolean flies(Player player) {
		return !player.isPassenger() && (player.isFallFlying() || player.getAbilities().flying);
	}

	/**
	 * 客户端摄像机所显示的玩家眼睛位置：沿空中坐标系的上方，围绕身体中心。
	 * 准星从那里出发，因此服务器上必须命中同一方块的射线也从那里出发。
	 */
	public static Vec3 shownEye(Player player, Vec3 vanillaEye) {
		SeamLayout layout = SeamLayout.of(player.level());
		if (layout == null || GravityLock.locked(player)) {
			return vanillaEye;
		}
		Vec3 center = player.position().add(0.0, player.getBbHeight() / 2.0, 0.0);
		Vec3 gravity = layout.gravity.airGravity(center.x, center.y, center.z);
		return gravity == null ? vanillaEye : clearEye(player, vanillaEye, center.subtract(gravity.scale(player.getEyeHeight() - player.getBbHeight() / 2.0)));
	}

	/**
	 * 在眼睛与方块之间保留的空间，使视野近平面（前方 0.05）的角点也不会
	 * 伸入方块。在视野为 110（Quake Pro）并且在宽屏上叠加疾跑加宽时，它们距
	 * 眼睛约 0.21。原版眼睛与身体包围盒侧面保持 0.3 的距离。
	 */
	private static final double EYE_MARGIN = 0.22;

	/**
	 * 沿空中坐标系上方的眼睛位置，保持在方块之外。在棱上，该眼睛位置会离开身体的竖直
	 * 包围盒，在接缝处最多 0.2 格，贴着墙时会透过墙显示和选取方块。它沿着
	 * 通往原版眼睛位置（始终在包围盒内）的路径退回到最后一个无遮挡的点。第一步通过
	 * 逐步行进求得，因此路径上的薄方块仍会阻挡它。
	 */
	public static Vec3 clearEye(Entity entity, Vec3 vanillaEye, Vec3 wanted) {
		if (vanillaEye.distanceToSqr(wanted) < 1.0E-8) {
			return wanted;
		}
		Level level = entity.level();
		// 位于原版眼睛位置边距内的方块（例如跳跃最高点处的天花板），只在比原版眼睛位置
		// 更近的地方才阻挡眼睛。原版在那里显示得很好，若使用完整边距，眼睛位置会在每次跳跃时
		// 突然跳回原版眼睛位置。
		List<AABB> near = boxes(level, entity, vanillaEye);
		int steps = 8;
		for (int i = 1; i <= steps; i++) {
			if (!eyeClear(level, entity, vanillaEye, vanillaEye.lerp(wanted, (double) i / steps), near)) {
				double low = (i - 1.0) / steps;
				double high = (double) i / steps;
				for (int j = 0; j < 4; j++) {
					double mid = (low + high) * 0.5;
					if (eyeClear(level, entity, vanillaEye, vanillaEye.lerp(wanted, mid), near)) {
						low = mid;
					} else {
						high = mid;
					}
				}
				return vanillaEye.lerp(wanted, low);
			}
		}
		return wanted;
	}

	private static boolean eyeClear(Level level, Entity entity, Vec3 vanillaEye, Vec3 eye, List<AABB> near) {
		for (AABB box : boxes(level, entity, eye)) {
			double allowed = near.contains(box) ? gap(vanillaEye, box) : EYE_MARGIN;
			if (gap(eye, box) < allowed - 1.0E-6) {
				return false;
			}
		}
		return true;
	}

	/** 点到包围盒沿距离最大的轴的距离，与边距立方体的测量方式相同。 */
	private static double gap(Vec3 p, AABB box) {
		double x = Math.max(Math.max(box.minX - p.x, p.x - box.maxX), 0.0);
		double y = Math.max(Math.max(box.minY - p.y, p.y - box.maxY), 0.0);
		double z = Math.max(Math.max(box.minZ - p.z, p.z - box.maxZ), 0.0);
		return Math.max(x, Math.max(y, z));
	}

	private static List<AABB> boxes(Level level, Entity entity, Vec3 eye) {
		AABB margin = AABB.ofSize(eye, 2.0 * EYE_MARGIN, 2.0 * EYE_MARGIN, 2.0 * EYE_MARGIN);
		List<AABB> boxes = new ArrayList<>();
		for (VoxelShape shape : level.getBlockCollisions(entity, margin)) {
			for (AABB box : shape.toAabbs()) {
				if (box.intersects(margin)) {
					boxes.add(box);
				}
			}
		}
		return boxes;
	}

	/** 穿越到另一个面时实体被放置的位置：其在该面区域中的位置、速度和视角。 */
	public record Turned(Vec3 position, Vec3 velocity, float yRot, float xRot) {}

	private static TeleportTransition transition(ServerLevel level, SeamLayout layout, Entity entity, int toFace) {
		Turned turned = turned(layout, entity, toFace);
		return new TeleportTransition(level, turned.position(), turned.velocity(), turned.yRot(), turned.xRot(), TeleportTransition.DO_NOTHING);
	}

	public static Turned turned(SeamLayout layout, Entity entity, int toFace) {
		int[] m = layout.motion(SeamInteraction.regionFace(layout, entity.getX(), entity.getZ()), toFace);
		// 身体绕其中心旋转，因此实体在新坐标系中于同一位置直立。
		double halfHeight = entity.getBbHeight() / 2.0;
		Vec3 center = SeamInteraction.rotate(m, entity.position().add(0.0, halfHeight, 0.0)).add(m[9], m[10], m[11]);
		Vec3 look = SeamInteraction.rotate(m, Vec3.directionFromRotation(entity.getXRot(), entity.getYRot()));
		// 旋转后的向下方向指向远离棱的方向，即实体继续移动的方向。
		Vec3 away = SeamInteraction.rotate(m, new Vec3(0.0, -1.0, 0.0));
		float yRot;
		float xRot;
		if (entity instanceof Player) {
			// 摄像机保持精确的旋转后视角。沿棱法线方向的视角会旋转为竖直方向，此时无法给出
			// 偏航角，因此由远离方向给出。
			Vec3 heading = look.x * look.x + look.z * look.z < 1.0E-6 ? away : look;
			yRot = (float) Math.toDegrees(Math.atan2(-heading.x, heading.z));
			xRot = (float) Math.toDegrees(Math.asin(Mth.clamp(-look.y, -1.0, 1.0)));
		} else if (entity instanceof Projectile && entity.getDeltaMovement().lengthSqr() > 1.0E-7) {
			// 弹射物沿其飞行方向朝向，采用自己的符号约定，并每刻平滑转向该方向。
			// 此处的任何其他旋转都会在穿越后表现为一次摆动。
			Vec3 flight = SeamInteraction.rotate(m, entity.getDeltaMovement());
			yRot = (float) Math.toDegrees(Math.atan2(flight.x, flight.z));
			xRot = (float) Math.toDegrees(Math.atan2(flight.y, flight.horizontalDistance()));
		} else {
			// 物体越过棱翻转：其朝向中朝向棱的分量会转为向上，改为指向远离
			// 棱的方向。否则稍偏一侧驶向棱的船会沿棱方向朝向。
			Vec3 facing = SeamInteraction.rotate(m, Vec3.directionFromRotation(0.0F, entity.getYRot()));
			Vec3 heading = new Vec3(facing.x + facing.y * away.x, 0.0, facing.z + facing.y * away.z);
			yRot = (float) Math.toDegrees(Math.atan2(-heading.x, heading.z));
			xRot = entity.getXRot();
		}
		return new Turned(free(entity, center.subtract(0.0, halfHeight, 0.0)), SeamInteraction.rotate(m, entity.getDeltaMovement()), yRot, xRot);
	}

	/**
	 * 距旋转后脚部位置最近、身体包围盒不与方块重叠的位置，最远 {@link #FREE_SEARCH}。包围盒
	 * 在新坐标系中直立，而在穿越之前它沿旧坐标系放置，因此高的包围盒可能会插入
	 * 旁边的方块。在客户端上，服务器随后会拒绝该移动并将玩家拉回，摄像机会有一帧
	 * 看穿世界。仍然卡住的包围盒保留旋转后的脚部位置。
	 */
	private static Vec3 free(Entity entity, Vec3 feet) {
		Level level = entity.level();
		AABB box = entity.getBoundingBox().move(feet.subtract(entity.position()));
		if (!loaded(level, box.inflate(FREE_SEARCH)) || level.noBlockCollision(entity, box)) {
			return feet;
		}
		for (double d = FREE_STEP; d <= FREE_SEARCH + 1.0E-9; d += FREE_STEP) {
			for (Direction direction : FREE_ORDER) {
				Vec3 offset = new Vec3(direction.getStepX() * d, direction.getStepY() * d, direction.getStepZ() * d);
				if (level.noBlockCollision(entity, box.move(offset))) {
					return feet.add(offset);
				}
			}
		}
		return feet;
	}

	private static final double FREE_STEP = 0.05;
	private static final double FREE_SEARCH = 1.0;
	private static final Direction[] FREE_ORDER = {Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
}
