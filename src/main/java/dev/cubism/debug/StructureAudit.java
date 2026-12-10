package dev.cubism.debug;

import dev.cubism.worldgen.structure.SeamFold;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.loader.api.FabricLoader;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 调试命令 {@code /cubeaudit}：本次会话的结构与立方体的契合程度。对每个结构，统计生成的起点数和被契合检查丢弃的起点数；
 * 对每个结构件，统计楔形保留和拒绝的方块写入。下一个面上的折叠副本计入其源结构件，因此被切掉的方块是没有任何面绘制的方块。
 * 结构件按结构、名称和包围盒识别，因此同一位置有相同结构件的两个起点只计为一个。
 * 仅在开发环境中收集。
 */
public final class StructureAudit {
	public static final boolean ENABLED = FabricLoader.getInstance().isDevelopmentEnvironment();

	/** 按结构、名称和包围盒索引的结构件。结构件的折叠副本累加到其源结构件的条目中。 */
	private static final Map<String, Piece> PIECES = new ConcurrentHashMap<>();
	private static final Map<StructurePiece, Copy> COPIES = Collections.synchronizedMap(new WeakHashMap<>());
	private static final Map<String, AtomicInteger> STARTS = new ConcurrentHashMap<>();
	private static final Map<String, AtomicInteger> DROPPED = new ConcurrentHashMap<>();
	private static final ThreadLocal<@Nullable Drawing> CURRENT = new ThreadLocal<>();
	/** 每个起点绘制每个结构件的区块，按结构、名称、包围盒和裁剪索引。 */
	private static final Map<String, Visits> VISITS = new ConcurrentHashMap<>();
	private static final ThreadLocal<@Nullable BoundingBox> CLIP = new ThreadLocal<>();

	private StructureAudit() {
	}

	private record Visits(String structure, String name, BoundingBox box, BoundingBox clip, LongOpenHashSet chunks) {
	}

	/** 在本线程上绘制的起点的裁剪，在其 placeInChunk 前后设置。 */
	public static void clip(@Nullable BoundingBox clip) {
		if (clip == null) {
			CLIP.remove();
		} else {
			CLIP.set(clip);
		}
	}

	/** 起点在区块中绘制一个结构件，或将其作为房间跳过。原版只会询问与该区块相交的结构件。 */
	public static void visit(String structure, StructurePiece piece, ChunkPos chunk) {
		BoundingBox clip = CLIP.get();
		if (clip == null) {
			return;
		}
		// 有些结构件在第一次绘制时才设定高度，因此只有水平包围盒能标识结构件。
		BoundingBox box = piece.getBoundingBox();
		String key = structure + "|" + name(piece) + "|" + box.minX() + "," + box.minZ() + "," + box.maxX() + "," + box.maxZ() + "|" + clip;
		Visits visits = VISITS.computeIfAbsent(key, k -> new Visits(structure, name(piece), piece.getBoundingBox(), clip, new LongOpenHashSet()));
		synchronized (visits) {
			visits.chunks().add(chunk.pack());
		}
	}

	private record Copy(StructurePiece source, SeamFold.Fold fold) {
	}

	private record Drawing(Piece piece, SeamFold.@Nullable Fold fold) {
	}

	/**
	 * 一个结构件的写入，按其源坐标系中的位置索引。一个面拒绝而下一个面上的副本绘制的方块同时在两个集合中，
	 * 只有仅在 {@code refused} 中的方块才算丢失。
	 */
	private static final class Piece {
		final String structure;
		final String name;
		final BoundingBox box;
		boolean skipped;
		final LongOpenHashSet accepted = new LongOpenHashSet();
		final LongOpenHashSet refused = new LongOpenHashSet();

		Piece(String structure, String name, BoundingBox box) {
			this.structure = structure;
			this.name = name;
			this.box = box;
		}
	}

	public static void copied(StructurePiece copy, StructurePiece source, SeamFold.Fold fold) {
		COPIES.put(copy, new Copy(source, fold));
	}

	public static void begin(String structure, StructurePiece piece) {
		Copy copy = COPIES.get(piece);
		StructurePiece source = copy == null ? piece : copy.source();
		String key = structure + "|" + name(source) + "|" + source.getBoundingBox();
		CURRENT.set(new Drawing(PIECES.computeIfAbsent(key, k -> new Piece(structure, name(source), source.getBoundingBox())), copy == null ? null : copy.fold()));
	}

	/** 某个面不绘制的房间，因为它不完全位于该楔形内。 */
	public static void skipped(String structure, StructurePiece piece) {
		begin(structure, piece);
		Drawing drawing = CURRENT.get();
		synchronized (drawing.piece()) {
			drawing.piece().skipped = true;
		}
		end();
	}

	public static void end() {
		CURRENT.remove();
	}

	/** 本线程上正在绘制的结构件的一次方块写入（如果有）。 */
	public static void write(BlockPos pos, boolean accepted) {
		Drawing drawing = CURRENT.get();
		if (drawing != null) {
			long at = (drawing.fold() == null ? pos : drawing.fold().inverse(pos)).asLong();
			Piece piece = drawing.piece();
			synchronized (piece) {
				(accepted ? piece.accepted : piece.refused).add(at);
			}
		}
	}

	public static void start(String structure, boolean dropped) {
		(dropped ? DROPPED : STARTS).computeIfAbsent(structure, key -> new AtomicInteger()).incrementAndGet();
	}

	public static void reset() {
		PIECES.clear();
		COPIES.clear();
		VISITS.clear();
		STARTS.clear();
		DROPPED.clear();
	}

	private static String name(StructurePiece piece) {
		if (piece instanceof PoolElementStructurePiece pool && pool.getElement() instanceof SinglePoolElement single) {
			return single.getTemplateLocation().toString();
		}
		return String.valueOf(BuiltInRegistries.STRUCTURE_PIECE.getKey(piece.getType()));
	}

	/**
	 * 每个结构一段：起点数、被丢弃的起点数、绘制的结构件、被切割的结构件（部分方块保留、部分被拒绝）、
	 * 丢失的结构件（全部被拒绝）、被拒绝的方块，以及最常被切割的结构件。然后是每个完整绘制的结构件的数量。
	 */
	public static List<String> report(@Nullable SeamLayout layout) {
		List<String> lost = new ArrayList<>();
		Map<String, Integer> whole = new TreeMap<>();
		Map<String, int[]> totals = new TreeMap<>();
		Map<String, Map<String, Integer>> cutNames = new TreeMap<>();
		for (Piece piece : new ArrayList<>(PIECES.values())) {
			int[] total = totals.computeIfAbsent(piece.structure, key -> new int[5]);
			int accepted;
			int refused = 0;
			synchronized (piece) {
				accepted = piece.accepted.size();
				for (long at : piece.refused) {
					if (!piece.accepted.contains(at)) {
						refused++;
					}
				}
			}
			total[0]++;
			if (accepted > 0 && refused == 0) {
				whole.merge(piece.structure + " " + piece.name, 1, Integer::sum);
			}
			if (accepted == 0 && refused == 0 && piece.skipped) {
				total[4]++;
				lost.add("  " + piece.structure + " " + piece.name + ": room drawn by no face, box " + piece.box);
			}
			if (refused > 0) {
				total[accepted > 0 ? 1 : 2]++;
				total[3] += refused;
				if (layout != null && lost.size() < 400) {
					BoundingBox box = piece.box;
					int face = layout.faceIndexAt(box.getCenter().getX());
					int x = box.getCenter().getX() - layout.offsetX(face);
					lost.add(String.format(Locale.ROOT, "  %s %s: face %d, center x %d z %d, depth %d..%d, R %d, refused %d of %d",
						piece.structure, piece.name, face, x, box.getCenter().getZ(), layout.surfaceY - box.maxY(), layout.surfaceY - box.minY(),
						layout.radius, refused, refused + accepted));
				}
				cutNames.computeIfAbsent(piece.structure, key -> new TreeMap<>()).merge(piece.name, 1, Integer::sum);
			}
		}
		STARTS.keySet().forEach(key -> totals.computeIfAbsent(key, k -> new int[5]));
		DROPPED.keySet().forEach(key -> totals.computeIfAbsent(key, k -> new int[5]));
		List<String> lines = new ArrayList<>();
		for (Map.Entry<String, int[]> entry : totals.entrySet()) {
			String structure = entry.getKey();
			int[] total = entry.getValue();
			lines.add(String.format(Locale.ROOT, "%s: starts %d, dropped %d, pieces %d, cut %d, lost %d, rooms drawn by no face %d, refused blocks %d",
				structure, count(STARTS, structure), count(DROPPED, structure), total[0], total[1], total[2], total[4], total[3]));
			Map<String, Integer> names = cutNames.get(structure);
			if (names != null) {
				names.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())).limit(5)
					.forEach(name -> lines.add("    " + name.getValue() + "x " + name.getKey()));
			}
		}
		Map<String, Integer> missed = new TreeMap<>();
		List<String> missedLines = new ArrayList<>();
		for (Visits visits : new ArrayList<>(VISITS.values())) {
			if (layout == null) {
				break;
			}
			int minX = Math.max(visits.box().minX(), visits.clip().minX());
			int maxX = Math.min(visits.box().maxX(), visits.clip().maxX());
			int minZ = Math.max(visits.box().minZ(), visits.clip().minZ());
			int maxZ = Math.min(visits.box().maxZ(), visits.clip().maxZ());
			List<String> chunks = new ArrayList<>();
			synchronized (visits) {
				for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
					for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
						if (!visits.chunks().contains(ChunkPos.pack(cx, cz)) && layout.inRegion(cx * 16 + 8, cz * 16 + 8)) {
							chunks.add(cx + "," + cz);
						}
					}
				}
			}
			if (!chunks.isEmpty()) {
				missed.merge(visits.structure(), 1, Integer::sum);
				if (missedLines.size() < 200) {
					missedLines.add("  " + visits.structure() + " " + visits.name() + " box " + visits.box() + " clip " + visits.clip()
						+ " drawn in " + visits.chunks().size() + " chunks, not in " + chunks);
				}
			}
		}
		lines.add("");
		lines.add("Pieces that a chunk inside the clip did not draw: " + missed);
		lines.addAll(missedLines);
		lines.add("");
		lines.add("Pieces drawn whole:");
		whole.forEach((name, count) -> lines.add("  " + count + "x " + name));
		lines.add("");
		lines.add("Cut pieces, first 400:");
		lines.addAll(lost);
		return lines;
	}

	/** 将报告写入 {@code debug/structure-audit.txt}，并将其中的结构行发送给命令源。 */
	public static int print(CommandSourceStack source) {
		List<String> lines = report(SeamLayout.of(source.getServer().overworld()));
		Path file = FabricLoader.getInstance().getGameDir().resolve("debug").resolve("structure-audit.txt");
		try {
			Files.createDirectories(file.getParent());
			Files.write(file, lines, StandardCharsets.UTF_8);
		} catch (IOException e) {
			source.sendFailure(Component.literal("Could not write " + file + ": " + e.getMessage()));
		}
		lines.stream().filter(line -> line.contains(": starts ") || line.startsWith("Pieces that")).forEach(line -> source.sendSystemMessage(Component.literal(line)));
		return lines.size();
	}

	private static int count(Map<String, AtomicInteger> counts, String key) {
		AtomicInteger count = counts.get(key);
		return count == null ? 0 : count.get();
	}
}
