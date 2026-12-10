package dev.cubism.worldgen.structure;

import dev.cubism.cube.SeamLayout;

import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;

import java.util.List;

/**
 * 让地下拼图结构（远古城市、试炼密室）的房间在对角线处保持完整。绕铰链的折叠（见 {@link SeamFold.Fold#atDepth}）让每个面绘制
 * 对角线上属于自己的一侧。对于通道，这会形成干净的拐角，因为其横截面沿长度方向不变。对于房间，这会显出碎片：房间靠近对角线的部分
 * 会同时出现在两个面上。因此房间必须完全位于一个面上，并只由该面绘制。通道和小部件仍可跨越。
 */
public final class WholeRooms {
	/** 这么矮的部件（例如箱子或刷怪笼）不比拐角处的碎片更高。 */
	private static final int SMALL_HEIGHT = 4;
	private static final String[] PASSAGES = {
		"trial_chambers/corridor/", "trial_chambers/hallway/", "ancient_city/walls/", "ancient_city/city_center/walls/", "ancient_city/city/entrance/"
	};

	/** 折叠可以弯折而不出现可见切口的最高部件（以格为单位）。 */
	private static final int FLAT_HEIGHT = 3;
	/** 拼图结构为使其起始部件离开棱行所移动的最远距离（以格为单位）。 */
	private static final int MAX_NUDGE = 4;

	private WholeRooms() {
	}

	/**
	 * 拼图放置器是否必须拒绝一个子部件。折叠会在棱上方打开一道缝隙，因此跨在棱两侧的房屋会显出切口。平坦的部件（例如道路或农田）
	 * 可以无切口地弯过棱，予以保留。地下房间必须完全位于一个面上。{@code template} 是模板的包围盒，以其高度为准：对于自带连接器的部件，
	 * {@code placed} 会更高（扩展技巧为其留出空间），这样道路就会被当作高部件。{@code first} 是结构第一个部件的包围盒，它决定铰链。
	 */
	public static boolean refusesChild(SeamLayout layout, StructurePoolElement element, BoundingBox placed, BoundingBox template, BoundingBox first) {
		if (layout.splitsAtEdge(placed, template.getYSpan() > FLAT_HEIGHT)) {
			return true;
		}
		// 在下界，每个部件在其自身高度处折叠（见 FoldedStarts#copy）。
		int hinge = layout.hingeDepth((layout.nether ? placed : first).getCenter().getY());
		return hinge != 0 && isRoom(element, placed) && !onOneFace(layout, placed, hinge);
	}

	/**
	 * 移动起始部件越过棱行几格的拼图结构，使起始部件完全位于一侧。放置器只检查子部件，因此单部件结构（例如塔）可能立在棱行上，
	 * 其余部分越过棱。棱行会折叠到两个面上，因此每个面都绘制了该列的一份副本。结构会移到容纳起始部件较多的那一侧。当移动距离过远，
	 * 或会使另一个高部件跨棱时，原样返回起点。
	 */
	public static StructureStart offEdge(SeamLayout layout, StructureStart start) {
		List<StructurePiece> pieces = start.getPieces();
		if (pieces.isEmpty()) {
			return start;
		}
		BoundingBox first = pieces.getFirst().getBoundingBox();
		if (!layout.splitsAtEdge(first, first.getYSpan() > FLAT_HEIGHT)) {
			return start;
		}
		int offset = layout.offsetX(layout.faceIndexAt((first.minX() + first.maxX()) / 2));
		int dx = nudge(first.minX() - offset, first.maxX() - offset, layout.radius);
		int dz = nudge(first.minZ(), first.maxZ(), layout.radius);
		if (dx == 0 && dz == 0) {
			return start;
		}
		for (StructurePiece piece : pieces) {
			BoundingBox moved = piece.getBoundingBox().moved(dx, 0, dz);
			if (layout.splitsAtEdge(moved, moved.getYSpan() > FLAT_HEIGHT)) {
				return start;
			}
		}
		pieces.forEach(piece -> piece.move(dx, 0, dz));
		return new StructureStart(start.getStructure(), start.getChunkPos(), start.getReferences(), new PiecesContainer(pieces));
	}

	/**
	 * 沿一个轴的移动量，使 {@code min} 到 {@code max} 离开位于 {@code r} 或 {@code -r} 的棱行，移向容纳其较多部分的一侧；
	 * 当它不在棱行上或移动距离超过 {@link #MAX_NUDGE} 时为 0。
	 */
	private static int nudge(int min, int max, int r) {
		int move;
		if (min <= r && max > r) {
			int inside = r - min + 1;
			int past = max - r;
			move = past >= inside ? inside : -past;
		} else if (max >= -r && min < -r) {
			int inside = max + r + 1;
			int past = -r - min;
			move = past >= inside ? -inside : past;
		} else {
			return 0;
		}
		return Math.abs(move) <= MAX_NUDGE ? move : 0;
	}

	/** 每个比小部件更高的部件都是房间，除非它是来自通道池的单个模板。 */
	public static boolean isRoom(StructurePoolElement element, BoundingBox box) {
		if (box.getYSpan() <= SMALL_HEIGHT) {
			return false;
		}
		if (!(element instanceof SinglePoolElement single)) {
			return true;
		}
		String path = single.getTemplateLocation().getPath();
		if (path.contains("/atrium/")) {
			return true;
		}
		for (String passage : PASSAGES) {
			if (path.startsWith(passage)) {
				return false;
			}
		}
		return true;
	}

	public static boolean isRoom(StructurePiece piece) {
		return piece instanceof PoolElementStructurePiece pool && isRoom(pool.getElement(), piece.getBoundingBox());
	}

	/**
	 * 铰链位于 {@code hingeDepth} 的结构中的房间是否完全位于一个面上：在其自身面的楔形中，或沿最近的棱折叠后在下一个面的楔形中，
	 * 但不能两者皆是。
	 */
	public static boolean onOneFace(SeamLayout layout, BoundingBox box, int hingeDepth) {
		int face = layout.faceIndexAt((box.minX() + box.maxX()) / 2);
		int dx = (box.minX() + box.maxX()) / 2 - layout.offsetX(face);
		int dz = (box.minZ() + box.maxZ()) / 2;
		int edge = Math.abs(dx) >= Math.abs(dz) ? (dx > 0 ? 0 : 1) : (dz > 0 ? 2 : 3);
		BoundingBox folded = layout.fold.get(face, edge).atDepth(hingeDepth).apply(box);
		return inWedge(layout, box) != inWedge(layout, folded);
	}

	/** 包围盒是否完全位于其所在区域对应面的楔形中。 */
	public static boolean inWedge(SeamLayout layout, BoundingBox box) {
		for (int y : new int[] {box.minY(), box.maxY()}) {
			for (int x : new int[] {box.minX(), box.maxX()}) {
				for (int z : new int[] {box.minZ(), box.maxZ()}) {
					if (!layout.insideWedge(x, y, z)) {
						return false;
					}
				}
			}
		}
		return true;
	}
}
