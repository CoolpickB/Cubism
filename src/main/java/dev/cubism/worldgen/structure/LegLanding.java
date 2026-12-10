package dev.cubism.worldgen.structure;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamStates;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * 结构的支撑腿（例如下界要塞桥下的柱子），它立在其面地面边缘之外、与下一个面的海相接之处。垂直向下时，它会先遇到对角线，而不是
 * 自己面上的任何地面。它会笔直进入下一个面，保持与它在边缘外时相同的离地高度，直到越过该地面边缘几格。在那里它像任何支撑腿一样
 * 沿该面向下延伸。
 * <p>
 * 一个区块只能写入自己的面，因此下一个面上的部分保存在这里，直到它跨过的每个区块都已加载。然后按顺序绘制，并在遇到第一个固体方块
 * （可能是地形或另一条腿）时停止。
 */
public final class LegLanding extends SavedData {
	private record Write(long pos, BlockState state) {
		static final Codec<Write> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			Codec.LONG.fieldOf("pos").forGetter(Write::pos),
			BlockState.CODEC.fieldOf("state").forGetter(Write::state)
		).apply(instance, Write::new));
	}

	private static final Codec<LegLanding> CODEC = Write.CODEC.listOf().listOf().xmap(LegLanding::new, data -> data.legs);
	private static final SavedDataType<LegLanding> TYPE = new SavedDataType<>(
		Identifier.fromNamespaceAndPath(CubismMod.MOD_ID, "leg_landing"), LegLanding::new, CODEC, null
	);

	/** 支撑腿越过下一个面地面边缘多远后才转为向下。 */
	private static final int BEAM = 3;

	/** 支撑腿在下一个面上的部分，每条都按从边缘开始的顺序排列。只在服务端线程上读取和修改。 */
	private final List<List<Write>> legs = new ArrayList<>();
	/** 跨过每个区块的支撑腿。 */
	private final Map<Long, List<List<Write>>> byChunk = new HashMap<>();

	private LegLanding() {
	}

	private LegLanding(List<List<Write>> legs) {
		legs.forEach(this::add);
	}

	private void add(List<Write> leg) {
		this.legs.add(leg);
		chunks(leg).forEach(chunk -> this.byChunk.computeIfAbsent(chunk, key -> new ArrayList<>()).add(leg));
	}

	private static Set<Long> chunks(List<Write> leg) {
		Set<Long> chunks = new HashSet<>();
		for (Write write : leg) {
			chunks.add(ChunkPos.pack(BlockPos.getX(write.pos()) >> 4, BlockPos.getZ(write.pos()) >> 4));
		}
		return chunks;
	}

	/**
	 * 当支撑腿立在地面边缘之外时，绘制 {@code StructurePiece.fillColumnDown} 会从 {@code top} 绘制的那条腿。对于其他任何支撑腿
	 * 返回 false，由原版绘制。{@code piece} 是该部件的包围盒。
	 */
	public static boolean place(WorldGenLevel level, BlockState state, BlockPos top, BoundingBox box, BoundingBox piece) {
		ServerLevel server = level.getLevel();
		SeamLayout layout = SeamLayout.of(server);
		if (layout == null || !box.isInside(top) || !layout.insideWedge(top.getX(), top.getY(), top.getZ())) {
			return false;
		}
		int offset = layout.offsetX(layout.faceIndexAt(top.getX()));
		int lx = top.getX() - offset;
		int z = top.getZ();
		// 地面边缘是两个面的海相接之处。离面更近的支撑腿会在海面下遇到对角线。
		int ground = server.getChunkSource().getGenerator().getSeaLevel() - layout.centerY;
		int past = Math.max(Math.abs(lx), Math.abs(z));
		// 越过两条棱之后，没有唯一的下一个面可供落脚。
		if (past <= ground || Math.min(Math.abs(lx), Math.abs(z)) > ground) {
			return false;
		}
		BlockPos.MutableBlockPos pos = top.mutable();
		while (layout.insideWedge(pos.getX(), pos.getY(), pos.getZ())) {
			if (!replaceable(level.getBlockState(pos))) {
				return true;
			}
			level.setBlock(pos, state, Block.UPDATE_CLIENTS);
			pos.setY(pos.getY() - 1);
		}

		// 其余部分位于此面的存储坐标系中、其楔形之外。它所代表的方块位于下一个面上。
		List<Write> leg = new ArrayList<>();
		boolean alongX = Math.abs(lx) >= Math.abs(z);
		int near = alongX
			? (lx > 0 ? piece.minX() - offset : offset - piece.maxX())
			: (z > 0 ? piece.minZ() : -piece.maxZ());
		// 同一根柱子的各列以嵌套的拐角转向，每列比其内侧的列远一格，因此柱子在下一个面上保持其宽度。
		// 越过边缘的最内侧一列决定了所有列延伸多远。
		int inner = Math.max(ground + 1, near);
		int turn = pos.getY() - (inner - ground) - BEAM - 2 * (past - inner);
		int face = -1;
		for (; pos.getY() >= turn; pos.setY(pos.getY() - 1)) {
			face = add(server, layout, leg, pos, state, face);
			if (face < 0) {
				// 支撑腿在能够转向之前遇到了第三个面，因此在此结束。
				break;
			}
		}
		pos.setY(turn);
		int stepX = alongX ? -Integer.signum(lx) : 0;
		int stepZ = alongX ? 0 : -Integer.signum(z);
		// 靠近面侧棱的支撑腿可能一路都保持在楔形之外，因此下落需要单独的边界。
		// 在角附近，它在下落途中会到达第三个面，在那里沿下一个面向下会顺着该面的侧边延伸直到遇到墙，因此在那里结束。
		for (int i = 0; i < past && face >= 0; i++) {
			pos.move(stepX, 0, stepZ);
			if (layout.insideWedge(pos.getX(), pos.getY(), pos.getZ()) || add(server, layout, leg, pos, state, face) < 0) {
				break;
			}
		}
		if (!leg.isEmpty()) {
			server.getServer().execute(() -> {
				LegLanding data = server.getDataStorage().computeIfAbsent(TYPE);
				data.add(leg);
				data.setDirty();
				data.tryDraw(server, leg);
			});
		}
		return true;
	}

	/**
	 * 添加 {@code pos} 在另一个面上所代表的方块，并将方块状态转向该面，然后返回该面。当该面不是 {@code face} 时返回 -1 且不添加
	 * 任何内容，除非 {@code face} 为 -1。
	 */
	private static int add(ServerLevel server, SeamLayout layout, List<Write> leg, BlockPos pos, BlockState state, int face) {
		int[] owner = new int[3];
		if (!layout.ownerStorage(pos.getX(), pos.getY(), pos.getZ(), owner) || owner[1] < server.getMinY() || owner[1] >= server.getMaxY()) {
			return -1;
		}
		int ownerFace = layout.faceIndexAt(owner[0]);
		if (face >= 0 && ownerFace != face) {
			return -1;
		}
		BlockState turned = SeamStates.turn(layout, state, layout.faceIndexAt(pos.getX()), ownerFace);
		leg.add(new Write(BlockPos.asLong(owner[0], owner[1], owner[2]), turned));
		return ownerFace;
	}

	private static boolean replaceable(BlockState state) {
		return state.isAir() || state.liquid();
	}

	/** 当区块加载时，绘制等待该区块的支撑腿。 */
	public static void onChunkLoad(ServerLevel level, ChunkPos chunk) {
		LegLanding data = level.getDataStorage().get(TYPE);
		if (data != null && data.byChunk.containsKey(chunk.pack())) {
			// 该事件在 getChunkNow 能看到区块之前到来，而 execute 会立即在此线程上运行。
			level.getServer().schedule(level.getServer().wrapRunnable(() -> {
				List<List<Write>> waiting = data.byChunk.get(chunk.pack());
				if (waiting != null) {
					List.copyOf(waiting).forEach(leg -> data.tryDraw(level, leg));
				}
			}));
		}
	}

	/** 在支撑腿的所有区块都加载后，将其绘制到第一个固体方块为止，然后将其遗忘。 */
	private void tryDraw(ServerLevel level, List<Write> leg) {
		Set<Long> chunks = chunks(leg);
		for (long chunk : chunks) {
			if (level.getChunkSource().getChunkNow(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)) == null) {
				return;
			}
		}
		for (Write write : leg) {
			BlockPos pos = BlockPos.of(write.pos());
			if (!replaceable(level.getBlockState(pos))) {
				break;
			}
			level.setBlock(pos, write.state(), Block.UPDATE_CLIENTS);
		}
		this.legs.remove(leg);
		for (long chunk : chunks) {
			List<List<Write>> waiting = this.byChunk.get(chunk);
			waiting.remove(leg);
			if (waiting.isEmpty()) {
				this.byChunk.remove(chunk);
			}
		}
		this.setDirty();
	}
}
