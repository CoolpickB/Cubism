package dev.cubism.border;

import dev.cubism.cube.SeamLayout;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The distance that the world border measures on a cube. Vanilla's border is a square around its center. Here the
 * square lies on the flat plane of the face of the center, and the other faces are unfolded into that plane over their
 * edges. A face can be unfolded in several ways: over the edge it shares with the face of the center, down a side face
 * and around the corner, or over two edges to the opposite face. The distance is the shortest one, measured like the
 * square (the larger of the two axes). So with the center in the middle of a face, the border is a square on that face,
 * then one level line around the sides, then a square around the middle of the opposite face. Off the middle, the line
 * on the far sides runs across and then turns down beside the near sides, so it never breaks.
 */
public final class SurfaceBorder {
	/** {@link #axis} of each face, made once: the unfolding and the slopes read them in loops. */
	private static final double[][][] AXES = axes();
	/**
	 * For each face of a center and each other face, the ways that the other face lies in the plane of the first:
	 * {@code {a, b, c, d, tx, tz}}, which put a point {@code (u, v)} of the face at {@code (a u + b v + tx r, c u + d v + tz r)}.
	 */
	private static final double[][][][] PLACES = places();
	/** How far around the box of an entity the wall is built, more than any entity moves in a tick near a border. */
	private static final double WALL_REACH = 16.0;
	/** How far around the box of an entity the wall is built along the slopes between faces, see {@link #slopeBoxes}. */
	private static final double SLOPE_REACH = 0.5;
	/** The steps per block of the slope boxes next to a corner of the cube, fine enough for the smallest entities. */
	private static final int CORNER_STEPS = 8;

	private SurfaceBorder() {
	}

	/**
	 * Implemented on the world border by a mixin. A border keeps only its center and size, so its level sets the cube
	 * each time it hands the border out. Null for a level that is no cube, such as the End.
	 */
	public interface Holder {
		@Nullable SeamLayout cubism$layout();

		void cubism$setLayout(@Nullable SeamLayout layout);
	}

	/** The cube that a border wraps around, or null for a vanilla border. */
	public static @Nullable SeamLayout layout(WorldBorder border) {
		return border instanceof Holder holder ? holder.cubism$layout() : null;
	}

	/**
	 * No column of the surface lies farther than 4 r from a center: the middle of the opposite face, 2 r along the surface
	 * on two axes. A border that reaches that far has nothing outside it, see {@link #beyond}. At exactly 4 r it would
	 * shrink to a point there, which warns but stops nothing.
	 */
	public static boolean wraps(SeamLayout layout, double half) {
		return half < 4.0 * layout.radius;
	}

	/**
	 * Whether a border on a cube is wider than the whole surface: it has no wall, and nothing is near it. Vanilla's square
	 * in storage would cut across the regions of the other faces, as the default border of a world does not.
	 */
	public static boolean beyond(WorldBorder border) {
		SeamLayout layout = layout(border);
		return layout != null && !wraps(layout, border.getSize() / 2.0);
	}

	/** A border that wraps around its cube: the cube, the spot of its center and half its size. */
	public record Wrap(SeamLayout layout, Spot center, double half) {
	}

	/** See {@link Wrap}. Null for a border drawn and checked as vanilla, or one whose center lies in no region. */
	public static @Nullable Wrap wrap(WorldBorder border) {
		SeamLayout layout = layout(border);
		double half = border.getSize() / 2.0;
		if (layout == null || !wraps(layout, half)) {
			return null;
		}
		Spot center = centerSpot(layout, border.getCenterX(), border.getCenterZ());
		return center == null ? null : new Wrap(layout, center, half);
	}

	/** The last center that {@link #centerSpot} found. Blocks and chunks check the border many times a tick. */
	private static volatile @Nullable CenterSpot lastCenter;

	private record CenterSpot(SeamLayout layout, double x, double z, @Nullable Spot spot) {
	}

	private static @Nullable Spot centerSpot(SeamLayout layout, double x, double z) {
		CenterSpot last = lastCenter;
		if (last == null || last.layout != layout || last.x != x || last.z != z) {
			last = new CenterSpot(layout, x, z, spot(layout, x, z));
			lastCenter = last;
		}
		return last.spot;
	}

	/** A column of the surface: a face index and the position on it, from -r to r on both axes. */
	public record Spot(int face, double u, double v) {
	}

	/**
	 * The spot of a storage column. Columns past the edge of a face strip belong to the face they show, and columns in
	 * space to the face below them. Null for a column in no region.
	 */
	private static @Nullable Spot spot(SeamLayout layout, double x, double z) {
		// At this height a column lies on the plane of its face (see storageToCube), so the face reaches to the radius on
		// both axes, as the rectangles of the walls do.
		Vec3 cube = layout.storageToCube(new Vec3(x, layout.centerY + layout.radius + 0.5, z));
		if (cube == null) {
			return null;
		}
		double r = layout.radius;
		double px = cube.x - 0.5;
		double py = cube.y - 0.5;
		double pz = cube.z - 0.5;
		int face = dominantFace(px, py, pz);
		int[] m = layout.rotation(face);
		return new Spot(face, clamp(m[0] * px + m[3] * py + m[6] * pz, r), clamp(m[2] * px + m[5] * py + m[8] * pz, r));
	}

	/** The storage position of a spot at the height {@code y}. */
	private static Vec3 storage(SeamLayout layout, Spot spot, double y) {
		return new Vec3(layout.offsetX(spot.face) + 0.5 + spot.u, y, 0.5 + spot.v);
	}

	/**
	 * The distance over the surface from the column of the center to the column of a storage position. NaN when the
	 * center lies in no region, as the border then has no cube to wrap around, and 0 for a position in no region.
	 */
	public static double distance(SeamLayout layout, double centerX, double centerZ, double x, double z) {
		Spot center = centerSpot(layout, centerX, centerZ);
		if (center == null) {
			return Double.NaN;
		}
		Spot spot = spot(layout, x, z);
		return spot == null ? 0.0 : distance(layout.radius, center.face, center.u, center.v, spot.face, spot.u, spot.v);
	}

	/**
	 * A storage position inside the border near the given one: the position itself when it is inside, else the point
	 * where the straight way to the center in the unfolding that measured it crosses the border, a block inside. Null
	 * when the center lies in no region.
	 */
	public static @Nullable Vec3 clamp(SeamLayout layout, double centerX, double centerZ, double half, double x, double y, double z) {
		Spot center = centerSpot(layout, centerX, centerZ);
		if (center == null) {
			return null;
		}
		Spot spot = spot(layout, x, z);
		double r = layout.radius;
		if (spot == null) {
			return new Vec3(x, y, z);
		}
		double bestX = 0.0;
		double bestZ = 0.0;
		double best = Double.MAX_VALUE;
		for (double[] p : PLACES[center.face][spot.face]) {
			double px = p[0] * spot.u + p[1] * spot.v + p[4] * r;
			double pz = p[2] * spot.u + p[3] * spot.v + p[5] * r;
			double d = Math.max(Math.abs(px - center.u), Math.abs(pz - center.v));
			if (d < best) {
				best = d;
				bestX = px;
				bestZ = pz;
			}
		}
		if (best < half) {
			return new Vec3(x, y, z);
		}
		// A square around the center clamps a point toward it on both axes, as vanilla does.
		double h = Math.max(half - 1.0, 0.0);
		double qx = center.u + Math.clamp(bestX - center.u, -h, h);
		double qz = center.v + Math.clamp(bestZ - center.v, -h, h);
		Spot found = find(r, center.face, spot.face, qx, qz);
		return storage(layout, found != null ? found : center, y);
	}

	/** The spot that lies at a point of the plane of a face, trying the face {@code first} before the others. */
	private static @Nullable Spot find(double r, int planeFace, int first, double x, double z) {
		Spot found = null;
		for (int i = 0; i < SeamLayout.FACES.length && found == null; i++) {
			int face = i == 0 ? first : i == first ? 0 : i;
			for (double[] p : PLACES[planeFace][face]) {
				// Every place is a rotation or a reflection, so its inverse has a determinant of 1 or -1.
				double det = p[0] * p[3] - p[1] * p[2];
				double dx = x - p[4] * r;
				double dz = z - p[5] * r;
				double u = (p[3] * dx - p[1] * dz) / det;
				double v = (p[0] * dz - p[2] * dx) / det;
				if (Math.abs(u) <= r && Math.abs(v) <= r) {
					found = new Spot(face, u, v);
					break;
				}
			}
		}
		return found;
	}

	/**
	 * The distance over the surface between two points of faces, in the local axes of each face (centered on the face,
	 * from -r to r).
	 */
	private static double distance(double r, int centerFace, double cu, double cv, int face, double u, double v) {
		double best = Double.MAX_VALUE;
		for (double[] p : PLACES[centerFace][face]) {
			double x = p[0] * u + p[1] * v + p[4] * r;
			double z = p[2] * u + p[3] * v + p[5] * r;
			best = Math.min(best, Math.max(Math.abs(x - cu), Math.abs(z - cv)));
		}
		return best;
	}

	private static double clamp(double value, double r) {
		return Math.clamp(value, -r, r);
	}

	/** The face of the largest axis, with ties broken in the order Y, X, Z as SeamLayout does. */
	private static int dominantFace(double x, double y, double z) {
		double ax = Math.abs(x);
		double ay = Math.abs(y);
		double az = Math.abs(z);
		if (ay >= ax && ay >= az) {
			return SeamLayout.indexOf(y >= 0 ? Direction.UP : Direction.DOWN);
		}
		if (ax >= az) {
			return SeamLayout.indexOf(x > 0 ? Direction.EAST : Direction.WEST);
		}
		return SeamLayout.indexOf(z > 0 ? Direction.SOUTH : Direction.NORTH);
	}

	/**
	 * The wall of a border on a cube near a box, for the collisions of an entity: every column outside the border. Null
	 * when the border is not on a cube, and empty for a box in space or in no face region, or a border beyond the cube.
	 */
	public static @Nullable VoxelShape wall(WorldBorder border, AABB box) {
		if (beyond(border)) {
			return Shapes.empty();
		}
		Wrap wrap = wrap(border);
		if (wrap == null) {
			return null;
		}
		SeamLayout layout = wrap.layout();
		Vec3 middle = box.getCenter();
		int face = layout.regionAt(Mth.floor(middle.x), Mth.floor(middle.z));
		if (face < 0 || face >= SeamLayout.FACES.length) {
			return Shapes.empty();
		}
		double offsetX = layout.offsetX(face) + 0.5;
		AABB near = box.inflate(WALL_REACH);
		VoxelShape open = Shapes.empty();
		for (double[] rect : inside(layout.radius, wrap.center(), wrap.half(), face)) {
			double minX = rect[0] + offsetX;
			double maxX = rect[2] + offsetX;
			double minZ = rect[1] + 0.5;
			double maxZ = rect[3] + 0.5;
			if (maxX > near.minX && minX < near.maxX && maxZ > near.minZ && minZ < near.maxZ) {
				open = Shapes.or(open, Shapes.box(minX, Double.NEGATIVE_INFINITY, minZ, maxX, Double.POSITIVE_INFINITY, maxZ));
			}
		}
		return Shapes.join(Shapes.INFINITY, open, BooleanOp.ONLY_FIRST);
	}

	/**
	 * The boxes of the wall where it bends down the slopes between faces (see {@link #slopePieces}) that reach into a
	 * box, for the collisions of an entity. They are many and small, so they go to the collisions one by one: joined
	 * into one shape they would take far too long. Empty when the border does not wrap around a cube.
	 */
	public static List<AABB> slopeWall(WorldBorder border, AABB box) {
		List<AABB> found = new ArrayList<>();
		Wrap wrap = wrap(border);
		if (wrap == null) {
			return found;
		}
		Vec3 middle = box.getCenter();
		int face = wrap.layout().regionAt(Mth.floor(middle.x), Mth.floor(middle.z));
		if (face < 0 || face >= SeamLayout.FACES.length) {
			return found;
		}
		List<AABB> all = new ArrayList<>();
		for (int neighbor = 0; neighbor < SeamLayout.FACES.length; neighbor++) {
			slopeBoxes(wrap.layout(), wrap.center(), wrap.half(), face, neighbor, box.inflate(SLOPE_REACH), all);
		}
		for (AABB b : all) {
			if (b.intersects(box)) {
				found.add(b);
			}
		}
		return found;
	}

	/**
	 * How a box touches the wall down one slope (see {@link #slopeWall}): {@code down} is the way down the slope along
	 * the ground of its face, a unit step on X or Z, and {@code resting} whether the wall is right under the box.
	 */
	public record SlopeContact(Vec3 down, boolean resting) {
	}

	/** See {@link SlopeContact}: the slopes whose wall reaches within {@code reach} of a box. */
	public static List<SlopeContact> slopeContacts(WorldBorder border, AABB box, double reach) {
		Wrap wrap = wrap(border);
		return wrap == null ? List.of() : slopeContacts(wrap.layout(), wrap.center(), wrap.half(), box, reach);
	}

	private static List<SlopeContact> slopeContacts(SeamLayout layout, Spot center, double half, AABB box, double reach) {
		List<SlopeContact> contacts = new ArrayList<>();
		Vec3 middle = box.getCenter();
		int face = layout.regionAt(Mth.floor(middle.x), Mth.floor(middle.z));
		if (face < 0 || face >= SeamLayout.FACES.length) {
			return contacts;
		}
		AABB near = box.inflate(reach);
		AABB under = new AABB(box.minX, box.minY - 0.05, box.minZ, box.maxX, box.minY, box.maxZ);
		for (int neighbor = 0; neighbor < SeamLayout.FACES.length; neighbor++) {
			int[] e = edge(face, neighbor);
			if (e == null) {
				continue;
			}
			List<AABB> found = new ArrayList<>();
			slopeBoxes(layout, center, half, face, neighbor, near, found);
			boolean touches = false;
			boolean resting = false;
			for (AABB b : found) {
				touches |= b.intersects(near);
				resting |= b.intersects(under);
			}
			if (touches) {
				contacts.add(new SlopeContact(new Vec3(-e[0], 0.0, -e[1]), resting));
			}
		}
		return contacts;
	}

	/**
	 * Whether a box lies near the slope between its face and another, where the wall of the border can bend (see
	 * {@link #slopePieces}). Vanilla only builds the wall near the line of the border on the surface.
	 */
	public static boolean nearSlope(SeamLayout layout, AABB box, double reach) {
		Vec3 middle = box.getCenter();
		int face = layout.regionAt(Mth.floor(middle.x), Mth.floor(middle.z));
		return face >= 0 && face < SeamLayout.FACES.length && layout.pastWedge(face, middle.x, box.minY, middle.z) > -reach;
	}

	/**
	 * How the local axes of a face meet a neighbor: {@code {eu, ev, wu, wv}}, the unit step {@code e} toward the
	 * neighbor and the step {@code w} along their edge, in local u and v. Null when the faces share no edge.
	 */
	private static int @Nullable [] edge(int face, int neighbor) {
		double[] n = axis(neighbor, 1);
		int eu = (int) Math.round(dot(axis(face, 0), n));
		int ev = (int) Math.round(dot(axis(face, 2), n));
		if (eu == 0 && ev == 0) {
			return null;
		}
		return new int[] {eu, ev, ev != 0 ? 1 : 0, eu != 0 ? 1 : 0};
	}

	/**
	 * The column of the neighbor under a local point {@code a e + t up + s w} of a face, for any {@code a}: the
	 * coefficients {@code {u from t, u from s, v from t, v from s}}. The step {@code e} is the up of the neighbor, so
	 * its column only depends on t and s.
	 */
	private static double[] neighborColumn(int face, int neighbor, int[] edge) {
		double[] up = axis(face, 1);
		double[] w = new double[3];
		for (int i = 0; i < 3; i++) {
			w[i] = edge[2] * axis(face, 0)[i] + edge[3] * axis(face, 2)[i];
		}
		return new double[] {dot(up, axis(neighbor, 0)), dot(w, axis(neighbor, 0)), dot(up, axis(neighbor, 2)), dot(w, axis(neighbor, 2))};
	}

	private static boolean in(List<double[]> rects, double u, double v) {
		for (double[] rect : rects) {
			if (rect[0] < u && u < rect[2] && rect[1] < v && v < rect[3]) {
				return true;
			}
		}
		return false;
	}

	/** Adds the values of t and s where the rectangles start or end, for a column {@code c} that is linear in t and s. */
	private static void breaks(List<double[]> rects, double[] c, List<Double> ts, List<Double> ss) {
		for (double[] rect : rects) {
			for (int k = 0; k < 2; k++) {
				for (double bound : new double[] {rect[k], rect[k + 2]}) {
					if (c[2 * k] != 0) {
						ts.add(bound / c[2 * k]);
					} else if (c[2 * k + 1] != 0) {
						ss.add(bound / c[2 * k + 1]);
					}
				}
			}
		}
	}

	private static double[] sorted(List<Double> values, double min, double max) {
		return values.stream().mapToDouble(Double::doubleValue).map(x -> Math.clamp(x, min, max)).sorted().distinct().toArray();
	}

	/**
	 * A part of the slope between a face and a neighbor, the plane that goes from their edge down to the center of the
	 * cube at 45 degrees. Below the surface each block belongs to the face it lies under, so where the column of one
	 * side is inside the border and the column of the other is not, the border runs down along the slope. The corners
	 * are {@code {u, h, v, s, t}}: local u, height above the center and v on the face, then the position along the edge
	 * and the depth on the slope. {@code out} is 1 when the outside lies toward the larger local coordinate across.
	 */
	public record SlopePiece(double[][] corners, boolean alongV, int out) {
	}

	/** The parts of the slope between a face and a neighbor where the border runs down it, see {@link SlopePiece}. */
	public static List<SlopePiece> slopePieces(double r, Spot center, double half, int face, int neighbor) {
		List<SlopePiece> pieces = new ArrayList<>();
		int[] e = edge(face, neighbor);
		if (e == null) {
			return pieces;
		}
		List<double[]> mine = inside(r, center, half, face);
		List<double[]> theirs = inside(r, center, half, neighbor);
		// On the slope a = t, so the column of the face is (t e + s w).
		double[] own = {e[0], e[2], e[1], e[3]};
		double[] other = neighborColumn(face, neighbor, e);
		List<Double> ts = new ArrayList<>(List.of(0.0, r));
		List<Double> ss = new ArrayList<>(List.of(-r, r));
		breaks(mine, own, ts, ss);
		breaks(theirs, other, ts, ss);
		double[] tb = sorted(ts, 0.0, r);
		double[] sb = sorted(ss, -r, r);
		for (int i = 0; i + 1 < tb.length; i++) {
			int runState = 0;
			double runStart = 0.0;
			for (int j = 0; j + 1 <= sb.length; j++) {
				int state = 0;
				if (j + 1 < sb.length) {
					double t = (tb[i] + tb[i + 1]) / 2.0;
					double s = (sb[j] + sb[j + 1]) / 2.0;
					boolean a = in(mine, t * own[0] + s * own[1], t * own[2] + s * own[3]);
					boolean b = in(theirs, t * other[0] + s * other[1], t * other[2] + s * other[3]);
					state = a == b ? 0 : a ? 1 : -1;
				}
				if (state != runState) {
					if (runState != 0) {
						addSlope(pieces, e, tb[i], tb[i + 1], runStart, sb[j], runState > 0);
					}
					runState = state;
					runStart = sb[j];
				}
			}
		}
		return pieces;
	}

	/** Cuts a cell of the slope to the part under the face, between the two diagonals at s = -t and s = t. */
	private static void addSlope(List<SlopePiece> pieces, int[] e, double t0, double t1, double s0, double s1, boolean faceInside) {
		List<double[]> poly = new ArrayList<>(List.of(new double[] {t0, s0}, new double[] {t1, s0}, new double[] {t1, s1}, new double[] {t0, s1}));
		poly = clip(poly, 1.0);
		poly = clip(poly, -1.0);
		if (poly.size() < 3) {
			return;
		}
		double[][] corners = new double[poly.size()][];
		for (int k = 0; k < corners.length; k++) {
			double t = poly.get(k)[0];
			double s = poly.get(k)[1];
			corners[k] = new double[] {t * e[0] + s * e[2], t, t * e[1] + s * e[3], s, t};
		}
		boolean alongV = e[0] != 0;
		int toward = alongV ? e[0] : e[1];
		pieces.add(new SlopePiece(corners, alongV, faceInside ? toward : -toward));
	}

	/** The part of a polygon in (t, s) where {@code sign s <= t}. */
	private static List<double[]> clip(List<double[]> poly, double sign) {
		List<double[]> kept = new ArrayList<>();
		for (int k = 0; k < poly.size(); k++) {
			double[] p = poly.get(k);
			double[] q = poly.get((k + 1) % poly.size());
			double fp = p[0] - sign * p[1];
			double fq = q[0] - sign * q[1];
			if (fp >= 0) {
				kept.add(p);
			}
			if (fp > 0 && fq < 0 || fp < 0 && fq > 0) {
				double f = fp / (fp - fq);
				kept.add(new double[] {p[0] + f * (q[0] - p[0]), p[1] + f * (q[1] - p[1])});
			}
		}
		return kept;
	}

	/** One box of {@link #slopeBoxes}, from a to a1 toward the neighbor, t0 to t1 up and s0 to s1 along the edge. */
	private static void slopeBox(List<AABB> boxes, int[] e, double ox, double oy, double a0, double a1, double t0, double t1, double s0, double s1) {
		if (t1 <= t0 || s1 <= s0) {
			return;
		}
		double u0 = a0 * e[0] + s0 * e[2];
		double u1 = a1 * e[0] + s1 * e[2];
		double v0 = a0 * e[1] + s0 * e[3];
		double v1 = a1 * e[1] + s1 * e[3];
		boxes.add(new AABB(ox + Math.min(u0, u1), oy + t0, 0.5 + Math.min(v0, v1), ox + Math.max(u0, u1), oy + t1, 0.5 + Math.max(v0, v1)));
	}

	/**
	 * Boxes in the region of a face over the blocks of a neighbor that are outside the border, near {@code near}: the
	 * wall where it bends down the slope (see {@link #slopePieces}). The slope is cut in steps of a block on the axis
	 * toward the neighbor, each step behind the slope, so an entity stops before it would move to the neighbor.
	 */
	private static void slopeBoxes(SeamLayout layout, Spot center, double half, int face, int neighbor, AABB near, List<AABB> boxes) {
		int[] e = edge(face, neighbor);
		if (e == null) {
			return;
		}
		double r = layout.radius;
		double ox = layout.offsetX(face) + 0.5;
		double oy = layout.centerY + 0.5;
		double uMin = near.minX - ox;
		double uMax = near.maxX - ox;
		double vMin = near.minZ - 0.5;
		double vMax = near.maxZ - 0.5;
		// Below the center of the cube is the core, where no slope lies.
		double tMin = Math.max(near.minY - oy, 0.0);
		double tMax = near.maxY - oy;
		double aMin = e[0] != 0 ? Math.min(e[0] * uMin, e[0] * uMax) : Math.min(e[1] * vMin, e[1] * vMax);
		double aMax = e[0] != 0 ? Math.max(e[0] * uMin, e[0] * uMax) : Math.max(e[1] * vMin, e[1] * vMax);
		double sMin = e[2] != 0 ? uMin : vMin;
		double sMax = e[2] != 0 ? uMax : vMax;
		if (aMax < tMin || tMax <= tMin) {
			return;
		}
		List<double[]> theirs = inside(r, center, half, neighbor);
		double[] other = neighborColumn(face, neighbor, e);
		List<Double> ts = new ArrayList<>(List.of(tMin, tMax));
		List<Double> ss = new ArrayList<>(List.of(sMin, sMax));
		breaks(theirs, other, ts, ss);
		double[] tb = sorted(ts, tMin, tMax);
		double[] sb = sorted(ss, sMin, sMax);
		for (int i = 0; i + 1 < tb.length; i++) {
			for (int j = 0; j + 1 < sb.length; j++) {
				double t = (tb[i] + tb[i + 1]) / 2.0;
				double s = (sb[j] + sb[j + 1]) / 2.0;
				if (in(theirs, t * other[0] + s * other[1], t * other[2] + s * other[3])) {
					continue;
				}
				for (double a = Math.floor(aMin); a < aMax; a++) {
					slopeBox(boxes, e, ox, oy, a, a + 1.0, tb[i], Math.min(tb[i + 1], a), Math.max(sb[j], -a), Math.min(sb[j + 1], a));
					// Where three faces meet, the step stops at |s| = a on both sides of the corner line, which leaves a gap
					// along it. Finer steps there fill it up to the line without reaching over it.
					for (int k = 1; k < CORNER_STEPS; k++) {
						double ak = a + (double) k / CORNER_STEPS;
						double top = Math.min(tb[i + 1], ak);
						slopeBox(boxes, e, ox, oy, ak, ak + 1.0 / CORNER_STEPS, tb[i], top, Math.max(sb[j], a), Math.min(sb[j + 1], ak));
						slopeBox(boxes, e, ox, oy, ak, ak + 1.0 / CORNER_STEPS, tb[i], top, Math.max(sb[j], -ak), Math.min(sb[j + 1], -a));
					}
				}
			}
		}
	}

	/**
	 * The lines of the border on one face, as segments {@code {u0, v0, u1, v1, out}} in the local axes of the face: the
	 * sides of the rectangles of {@link #inside} that no other rectangle covers, cut to {@code limit} on both axes.
	 * {@code out} is 1 when the outside of the border lies toward the larger coordinate across the line, else -1. Two
	 * rectangles can share a side, so the parts of each line are joined before they are returned.
	 */
	public static List<double[]> faceLines(double r, Spot center, double half, int face, double limit) {
		List<double[]> rects = inside(r, center, half, face);
		Map<Side, List<double[]>> found = new LinkedHashMap<>();
		for (double[] rect : rects) {
			for (int axis = 0; axis < 2; axis++) {
				for (int side = -1; side <= 1; side += 2) {
					double at = side < 0 ? rect[axis] : rect[axis + 2];
					if (Math.abs(at) > limit) {
						continue;
					}
					List<double[]> open = new ArrayList<>();
					open.add(new double[] {Math.max(rect[1 - axis], -limit), Math.min(rect[3 - axis], limit)});
					for (double[] other : rects) {
						boolean covers = side < 0 ? other[axis] < at && at <= other[axis + 2] : other[axis] <= at && at < other[axis + 2];
						if (other != rect && covers) {
							open = cut(open, other[1 - axis], other[3 - axis]);
						}
					}
					// The same side reached by two ways can differ in the last bits, or be -0 and 0.
					Side key = new Side(axis, side, Math.rint(at * 1.0E6) / 1.0E6 + 0.0);
					for (double[] span : open) {
						if (span[0] < span[1]) {
							found.computeIfAbsent(key, k -> new ArrayList<>()).add(span);
						}
					}
				}
			}
		}
		List<double[]> lines = new ArrayList<>();
		for (Map.Entry<Side, List<double[]>> entry : found.entrySet()) {
			Side key = entry.getKey();
			List<double[]> spans = entry.getValue();
			spans.sort((a, b) -> Double.compare(a[0], b[0]));
			double[] run = null;
			for (double[] span : spans) {
				if (run != null && span[0] <= run[1]) {
					run[1] = Math.max(run[1], span[1]);
					continue;
				}
				if (run != null) {
					lines.add(key.line(run));
				}
				run = span.clone();
			}
			if (run != null) {
				lines.add(key.line(run));
			}
		}
		return lines;
	}

	/** A side of the rectangles of a face: across which axis, which way out, and where. */
	private record Side(int axis, int out, double at) {
		double[] line(double[] span) {
			return this.axis == 0 ? new double[] {this.at, span[0], this.at, span[1], this.out} : new double[] {span[0], this.at, span[1], this.at, this.out};
		}
	}

	/** The spans less the part from {@code min} to {@code max}. */
	private static List<double[]> cut(List<double[]> spans, double min, double max) {
		List<double[]> left = new ArrayList<>();
		for (double[] span : spans) {
			if (span[0] < min) {
				left.add(new double[] {span[0], Math.min(span[1], min)});
			}
			if (span[1] > max) {
				left.add(new double[] {Math.max(span[0], max), span[1]});
			}
		}
		return left;
	}

	/**
	 * The parts of the plane of a face that are inside the border, as rectangles {@code {minU, minV, maxU, maxV}} in the
	 * local axes of the face, from each way that the face unfolds toward the center. A column past an edge of the face
	 * is measured at the edge (see {@link #spot}), so a rectangle that goes past an edge goes on to the end of the strip.
	 */
	private static List<double[]> inside(double r, Spot center, double half, int face) {
		List<double[]> rects = new ArrayList<>();
		double far = 1.0E9;
		for (double[] p : PLACES[center.face][face]) {
			double[] back = back(p, r, center, half);
			double[] c = {Math.max(back[0], -r), Math.max(back[1], -r), Math.min(back[2], r), Math.min(back[3], r)};
			if (c[0] < c[2] && c[1] < c[3]) {
				// Only a rectangle that goes on past an edge reaches the columns there. One that ends right at the edge
				// has its line on the edge, and the columns past it are measured on that line, so they are outside.
				rects.add(new double[] {back[0] < -r ? -far : c[0], back[1] < -r ? -far : c[1], back[2] > r ? far : c[2], back[3] > r ? far : c[3]});
			}
		}
		return rects;
	}

	/** The rectangle of the local axes of a face that a place puts inside the square of the border. */
	private static double[] back(double[] p, double r, Spot center, double half) {
		double[] a = invert(p, r, center.u - half, center.v - half);
		double[] b = invert(p, r, center.u + half, center.v + half);
		return new double[] {Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[0], b[0]), Math.max(a[1], b[1])};
	}

	/** The local position that a place puts at a point of the plane. Every place turns or mirrors by quarter turns. */
	private static double[] invert(double[] p, double r, double x, double z) {
		double det = p[0] * p[3] - p[1] * p[2];
		double dx = x - p[4] * r;
		double dz = z - p[5] * r;
		return new double[] {(p[3] * dx - p[1] * dz) / det, (p[0] * dz - p[2] * dx) / det};
	}

	/** Unfolds the cube from each face along every path that does not visit a face twice, at a radius of 1. */
	private static double[][][][] places() {
		int faces = SeamLayout.FACES.length;
		double[][][][] places = new double[faces][faces][][];
		for (int from = 0; from < faces; from++) {
			List<List<double[]>> found = new ArrayList<>();
			for (int i = 0; i < faces; i++) {
				found.add(new ArrayList<>());
			}
			unfold(from, new double[] {1, 0, 0, 1, 0, 0}, 1 << from, found);
			for (int to = 0; to < faces; to++) {
				places[from][to] = found.get(to).toArray(new double[0][]);
			}
		}
		return places;
	}

	private static void unfold(int face, double[] place, int visited, List<List<double[]>> found) {
		List<double[]> known = found.get(face);
		if (known.stream().noneMatch(other -> Arrays.equals(other, place))) {
			known.add(place);
		}
		for (int next = 0; next < SeamLayout.FACES.length; next++) {
			if ((visited & 1 << next) != 0 || dot(axis(face, 1), axis(next, 1)) != 0) {
				continue;
			}
			unfold(next, compose(place, step(next, face)), visited | 1 << next, found);
		}
	}

	/** The map from the local axes of {@code next} to those of the neighbor {@code face}, with {@code next} folded flat over their edge. */
	private static double[] step(int next, int face) {
		double[] o = flat(next, face, 0, 0);
		double[] a = flat(next, face, 1, 0);
		double[] b = flat(next, face, 0, 1);
		return new double[] {a[0] - o[0], b[0] - o[0], a[1] - o[1], b[1] - o[1], o[0], o[1]};
	}

	/** A point {@code (u, v)} of {@code next}, unfolded into the plane of {@code face}, in the local axes of {@code face}. */
	private static double[] flat(int next, int face, double u, double v) {
		double[] n = axis(next, 1);
		double[] x = axis(next, 0);
		double[] z = axis(next, 2);
		double[] p = new double[3];
		for (int i = 0; i < 3; i++) {
			p[i] = n[i] + u * x[i] + v * z[i];
		}
		// As SeamPaths.unfold: the part along the edge stays, the part toward the face goes out past the edge.
		double[] f = axis(face, 1);
		double along = dot(p, f);
		double[] q = new double[3];
		for (int i = 0; i < 3; i++) {
			q[i] = p[i] - along * f[i] - n[i] + f[i] + (2.0 - along) * n[i];
		}
		return new double[] {dot(q, axis(face, 0)), dot(q, axis(face, 2))};
	}

	/** {@code outer} after {@code inner}: both map local axes to a plane, as in {@link #PLACES} at a radius of 1. */
	private static double[] compose(double[] outer, double[] inner) {
		return new double[] {
			outer[0] * inner[0] + outer[1] * inner[2],
			outer[0] * inner[1] + outer[1] * inner[3],
			outer[2] * inner[0] + outer[3] * inner[2],
			outer[2] * inner[1] + outer[3] * inner[3],
			outer[0] * inner[4] + outer[1] * inner[5] + outer[4],
			outer[2] * inner[4] + outer[3] * inner[5] + outer[5]
		};
	}

	/** Column {@code column} of the rotation of a face: 0 its local X, 1 its up, 2 its local Z, in cube axes. */
	private static double[] axis(int face, int column) {
		return AXES[face][column];
	}

	private static double[][][] axes() {
		double[][][] axes = new double[SeamLayout.FACES.length][3][];
		for (int face = 0; face < axes.length; face++) {
			int[] m = SeamLayout.rotation(SeamLayout.FACES[face]);
			for (int column = 0; column < 3; column++) {
				axes[face][column] = new double[] {m[column], m[3 + column], m[6 + column]};
			}
		}
		return axes;
	}

	private static double dot(double[] p, double[] q) {
		return p[0] * q[0] + p[1] * q[1] + p[2] * q[2];
	}
}
