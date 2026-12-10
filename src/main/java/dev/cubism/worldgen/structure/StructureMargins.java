package dev.cubism.worldgen.structure;

import net.minecraft.core.Holder;
import dev.cubism.core.CoreCavern;
import dev.cubism.cube.CubePlanetMath;
import dev.cubism.cube.SeamLayout;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 结构必须在距面的棱多远处开始，才能位于一个面上。作为一个整体跨棱的结构无法在不切割的情况下折叠：跨过棱行的部件位于棱行两侧。
 * 这样的结构不会在棱附近生成。其放置方式的起始区块被向其面的中心压缩，使每个起点距棱至少为边距，且不丢失任何起点。如果起点
 * 仍然放不下（因为结构深入地表以下、楔形更窄的地方），则会更往内再试一次（见 {@link #inward}）。
 *
 * <p>沿地表生长的拼图结构（村庄）、废弃矿井、下界要塞和要塞没有边距：由折叠或它们自己的放置方式处理棱。远古城市也没有边距。
 * 它位于地下 90 到 150 格（见 JigsawStructureMixin），那里面的楔形比地表窄得多，因此把每个单元格都向内移动会在那片狭窄空间里
 * 放下数倍于单元格容量的城市。它的通道跨对角线折叠，房间保持完整（见 {@link WholeRooms}）。中心部件不能完整位于其楔形中的城市
 * 不会生成（见 {@link #fits}）。
 */
public final class StructureMargins {
	public static final int NONE = -1;
	private static final int DEFAULT = 40;
	private static final int MONUMENT = 45;
	private static final int MANSION = 86;

	private static final Map<StructurePlacement, Integer> MARGINS = Collections.synchronizedMap(new WeakHashMap<>());
	/** 立方体生成器的每个结构状态所对应的立方体。同一世界的各个维度共享放置方式，但不共享立方体。 */
	private static final Map<ChunkGeneratorStructureState, SeamLayout> CUBE_STATES = Collections.synchronizedMap(new WeakHashMap<>());

	private StructureMargins() {
	}

	/** 结构状态的立方体；对于没有立方体的生成器的状态为 null。 */
	public static @Nullable SeamLayout layout(ChunkGeneratorStructureState state) {
		return CUBE_STATES.get(state);
	}

	public static void register(ChunkGeneratorStructureState state, SeamLayout layout) {
		CUBE_STATES.put(state, layout);
		for (Holder<StructureSet> set : state.possibleStructureSets()) {
			int margin = NONE;
			for (StructureSet.StructureSelectionEntry entry : set.value().structures()) {
				margin = Math.max(margin, of(entry.structure()));
			}
			MARGINS.put(set.value().placement(), margin);
		}
	}

	/** 放置方式的边距（以格为单位），或 {@link #NONE}。 */
	public static int of(StructurePlacement placement) {
		return MARGINS.getOrDefault(placement, NONE);
	}

	public static int of(Holder<Structure> structure) {
		StructureType<?> type = structure.value().type();
		if (type == StructureType.JIGSAW || type == StructureType.MINESHAFT || type == StructureType.FORTRESS || type == StructureType.STRONGHOLD
			|| type == StructureType.BURIED_TREASURE) {
			return NONE;
		}
		if (structure.is(BuiltinStructures.OCEAN_MONUMENT)) {
			return MONUMENT;
		}
		if (structure.is(BuiltinStructures.WOODLAND_MANSION)) {
			return MANSION;
		}
		return DEFAULT;
	}

	/**
	 * 面上结构所在之处的半宽。在下界，面从地面到顶板逐渐变宽，而结构立在洞穴中，因此这是洞穴半高处的宽度。
	 */
	public static int faceReach(SeamLayout layout) {
		return layout.nether ? layout.radius + layout.openHeight / 2 : layout.radius;
	}

	/**
	 * 向其面中心移动后的区块，使面的整个区域映射到在 {@link #faceReach} 处位于棱内 {@code margin} 格的正方形上。均匀压缩能让
	 * 区域中的起点保持分散：只移动棱附近的起点会把它们全部放到边距处的那条线上。
	 */
	public static ChunkPos squeeze(SeamLayout layout, int margin, ChunkPos chunk) {
		int centerX = chunk.getMiddleBlockX();
		int centerZ = chunk.getMiddleBlockZ();
		int reach = faceReach(layout);
		if (!layout.inRegion(centerX, centerZ) || margin >= reach) {
			return chunk;
		}
		int faceX = layout.offsetX(layout.faceIndexAt(centerX));
		double scale = (double) (reach - margin) / (layout.spacing / 2);
		int x = Math.floorDiv(faceX + (int) Math.round((centerX - faceX) * scale), 16);
		int z = Math.floorDiv((int) Math.round(centerZ * scale), 16);
		return x == chunk.x() && z == chunk.z() ? chunk : new ChunkPos(x, z);
	}

	/** {@link #squeeze} 最多能将起始区块移动多远（以格为单位）。 */
	public static int maxSqueeze(SeamLayout layout, int margin) {
		return Math.max(0, layout.spacing / 2 - (faceReach(layout) - margin));
	}

	/** 放不下的起点最多可以向内移动多少个区块再试。 */
	public static final int MAX_INWARD = 4;

	/**
	 * 在起点 {@code box} 离开其楔形或其面的正方形的每个轴上，向其面中心移动 {@code steps} 个区块后的区块。
	 */
	public static ChunkPos inward(SeamLayout layout, BoundingBox box, ChunkPos chunk, int steps) {
		int faceX = layout.offsetX(layout.faceIndexAt(chunk.getMiddleBlockX()));
		// 下界楔形在包围盒底部最窄，主世界楔形在面的棱处也最窄。
		int width = layout.nether ? box.minY() - layout.centerY : Math.min(layout.radius, box.minY() - layout.centerY);
		int dx = box.maxX() - faceX > width ? -1 : box.minX() - faceX < -width ? 1 : 0;
		int dz = box.maxZ() > width ? -1 : box.minZ() < -width ? 1 : 0;
		return new ChunkPos(chunk.x() + dx * steps, chunk.z() + dz * steps);
	}

	/** 原版所保持的废弃矿井顶部：海平面以下 10 格。 */
	private static final int MINESHAFT_TOP = CubePlanetMath.TOP_SURFACE_Y - 11;

	/**
	 * 让已生成的起点适配到布局能显示它的位置，返回适配后的起点，若无法适配则返回 null。废弃矿井会被抬升，直到其第一个房间位于楔形中：
	 * 原版把它放在地下 10 到 190 格之间的任意位置，而面的楔形在那里很窄，因此几乎每个矿井都会在楔形外开始。要塞会被抬升，直到全部
	 * 位于楔形中。当没有任何抬升能容下全部（例如立方体比要塞还小）时，会移动它直到其传送门房间能放下，放不完整的部件则被舍弃：
	 * 到达末地只需要传送门房间。下界要塞必须有烈焰人刷怪笼房间，会被横向移动直到放得下。原版从列的底部计算它们的深度，而在大立方体上
	 * 列底位于核心面之下，因此两者一开始都被抬升到其上方。其他情况下即为 {@link #fits}。
	 */
	public static @Nullable StructureStart settle(SeamLayout layout, Holder<Structure> structure, StructureStart start) {
		StructureType<?> type = structure.value().type();
		if (type == StructureType.FORTRESS && layout.nether) {
			List<StructurePiece> pieces = start.getPieces();
			StructurePiece throne = pieces.stream().filter(piece -> piece.getType() == StructurePieceType.NETHER_FORTRESS_MONSTER_THRONE).findFirst().orElse(null);
			return throne != null && placeRoom(layout, pieces, throne.getBoundingBox(), start.getChunkPos(), 0, 0) ? start : null;
		}
		if (type != StructureType.MINESHAFT && type != StructureType.STRONGHOLD) {
			return fits(layout, structure, start) ? start : null;
		}
		List<StructurePiece> pieces = start.getPieces();
		BoundingBox whole = StructurePiece.createBoundingBox(pieces.stream());
		int coreFace = layout.centerY + layout.innerBedrockRadius + CoreCavern.BEDROCK_TOP;
		if (type == StructureType.MINESHAFT) {
			return lift(layout, pieces, pieces.getFirst().getBoundingBox(), whole, coreFace) ? start : null;
		}
		if (lift(layout, pieces, whole, whole, coreFace)) {
			return start;
		}
		StructurePiece portal = pieces.stream().filter(piece -> piece.getType() == StructurePieceType.STRONGHOLD_PORTAL_ROOM).findFirst().orElse(null);
		BoundingBox room = portal == null ? null : portal.getBoundingBox();
		if (room == null || !placeRoom(layout, pieces, room, start.getChunkPos(), Math.max(0, coreFace + 1 - room.minY()), MINESHAFT_TOP - room.maxY())) {
			return null;
		}
		List<StructurePiece> kept = pieces.stream().filter(piece -> {
			BoundingBox box = piece.getBoundingBox();
			return piece == portal || box.minY() > coreFace && box.maxY() <= MINESHAFT_TOP && WholeRooms.inWedge(layout, box);
		}).toList();
		return new StructureStart(structure.value(), start.getChunkPos(), start.getReferences(), new PiecesContainer(kept));
	}

	/**
	 * 移动所有 {@code pieces}，使 {@code room} 位于起点所在面的楔形中：抬升量取 {@code firstLift} 到 {@code lastLift} 中能放下的
	 * 最小值，横向移动取能使其进入的最小量。要塞以此保留其传送门房间，下界要塞保留其烈焰人刷怪笼房间。在小立方体上两者都会超出
	 * 其面。当房间无处可放时为 false。
	 */
	private static boolean placeRoom(SeamLayout layout, List<StructurePiece> pieces, BoundingBox room, ChunkPos start, int firstLift, int lastLift) {
		int faceX = layout.offsetX(layout.faceIndexAt(start.getMiddleBlockX()));
		for (int lift = firstLift; lift <= Math.max(firstLift, lastLift); lift++) {
			// 下界楔形比其面的地面更宽。边界上的方块属于下一个面。
			int depth = room.minY() + lift - layout.centerY;
			int half = (layout.nether ? depth : Math.min(layout.radius, depth)) - 1;
			int dx = shift(room.minX() - faceX, room.maxX() - faceX, half);
			int dz = shift(room.minZ(), room.maxZ(), half);
			if (dx == Integer.MIN_VALUE || dz == Integer.MIN_VALUE) {
				continue;
			}
			BoundingBox moved = room.moved(dx, lift, dz);
			if (WholeRooms.inWedge(layout, moved)) {
				for (StructurePiece piece : pieces) {
					piece.move(dx, lift, dz);
				}
				return true;
			}
		}
		return false;
	}

	/** 将 {@code min..max} 放入 {@code -half..half} 的最小偏移；当其更宽时为 {@link Integer#MIN_VALUE}。 */
	private static int shift(int min, int max, int half) {
		if (max - min > 2 * half) {
			return Integer.MIN_VALUE;
		}
		return min < -half ? -half - min : max > half ? half - max : 0;
	}

	/**
	 * 将所有 {@code pieces} 抬升能使 {@code room} 进入楔形的最小量，同时 {@code bounds} 的底部位于核心之上，顶部不高于原版放置
	 * 废弃矿井的高度。没有可行的抬升时为 false。
	 */
	private static boolean lift(SeamLayout layout, List<StructurePiece> pieces, BoundingBox room, BoundingBox bounds, int coreFace) {
		int first = layout.nether ? 0 : Math.max(0, coreFace + 1 - bounds.minY());
		for (int lift = first; lift <= Math.max(first, MINESHAFT_TOP - bounds.maxY()); lift++) {
			if (WholeRooms.inWedge(layout, new BoundingBox(room.minX(), room.minY() + lift, room.minZ(), room.maxX(), room.minY() + lift, room.maxZ()))) {
				if (lift > 0) {
					for (StructurePiece piece : pieces) {
						piece.move(0, lift, 0);
					}
				}
				return true;
			}
		}
		return false;
	}

	/**
	 * 已生成的起点是否位于布局能完整显示它的位置。有边距的结构必须位于其面的正方形内及其楔形中，直到其最低的方块：楔形比面窄，
	 * 差值为深度，因此棱附近海底神殿的底座或雪屋的地下室会被切掉。下界楔形比其地面的正方形更宽，因此在那里只由楔形决定。远古城市
	 * 必须让带有传送门的中心部件位于其面的楔形中。
	 */
	public static boolean fits(SeamLayout layout, Holder<Structure> structure, StructureStart start) {
		if (structure.is(BuiltinStructures.ANCIENT_CITY)) {
			List<StructurePiece> pieces = start.getPieces();
			return pieces.isEmpty() || WholeRooms.inWedge(layout, pieces.getFirst().getBoundingBox());
		}
		if (of(structure) == NONE) {
			return true;
		}
		int offset = layout.offsetX(layout.faceIndexAt(start.getChunkPos().getMiddleBlockX()));
		BoundingBox box = start.getBoundingBox();
		boolean inSquare = layout.nether || box.minX() >= offset - layout.radius && box.maxX() <= offset + layout.radius
			&& box.minZ() >= -layout.radius && box.maxZ() <= layout.radius;
		return inSquare && WholeRooms.inWedge(layout, box);
	}
}
