package dev.cubism.worldgen.structure;

import dev.cubism.cube.SeamLayout;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

import java.util.function.BooleanSupplier;

/**
 * 要么完整放置一个地物，要么完全不放置。在面的对角线附近，楔形规则会拒绝落入下一个面空间的写入。在那里被截断的地物（例如失去
 * 底座的冰刺或失去一面墙的地牢）会留下碎片，因此它的所有写入都会被撤销。被截断的地物是指有一个被拒绝的方块紧邻它保留的方块。
 * 地物读取为另一个面的石头、因而未写入就跳过的方块，也算作被拒绝：海底的冰山就是这样被截断的。只失去零散方块的地物（例如
 * 花丛边缘的一朵花）会保留。
 */
public final class FeatureTransaction {
	/**
	 * 只有起点离其楔形边这么近的地物才可能越过它。楔形边随深度向内倾斜，因此向下延伸很远的地物（例如海底的冰山）会在比其宽度
	 * 更远的距离就被截断。
	 */
	private static final int REACH = 64;
	private static final ThreadLocal<@Nullable FeatureTransaction> OPEN = new ThreadLocal<>();

	private final Long2ObjectLinkedOpenHashMap<BlockState> previous = new Long2ObjectLinkedOpenHashMap<>();
	private final LongArrayList refused = new LongArrayList();

	private FeatureTransaction() {
	}

	public static boolean place(SeamLayout layout, BlockPos origin, BooleanSupplier feature, WorldGenLevel level) {
		if (OPEN.get() != null || !nearSide(layout, origin)) {
			return feature.getAsBoolean();
		}
		FeatureTransaction transaction = new FeatureTransaction();
		OPEN.set(transaction);
		boolean placed;
		try {
			placed = feature.getAsBoolean();
		} finally {
			OPEN.remove();
		}
		if (!transaction.isCut()) {
			return placed;
		}
		var entries = transaction.previous.long2ObjectEntrySet().fastIterator();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		while (entries.hasNext()) {
			var entry = entries.next();
			level.setBlock(pos.set(entry.getLongKey()), entry.getValue(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
		}
		return false;
	}

	/** 由区域在写入前调用。返回打开的事务，以便区域能报告这次写入。 */
	public static @Nullable FeatureTransaction open() {
		return OPEN.get();
	}

	public void accepted(BlockPos pos, BlockState before) {
		this.previous.putIfAbsent(pos.asLong(), before);
	}

	public void refused(BlockPos pos) {
		this.refused.add(pos.asLong());
	}

	private boolean isCut() {
		for (int i = 0; i < this.refused.size(); i++) {
			long pos = this.refused.getLong(i);
			for (Direction direction : Direction.values()) {
				if (this.previous.containsKey(BlockPos.offset(pos, direction))) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean nearSide(SeamLayout layout, BlockPos pos) {
		if (!layout.inRegion(pos.getX(), pos.getZ())) {
			return false;
		}
		int x = pos.getX() - layout.offsetX(layout.faceIndexAt(pos.getX()));
		return pos.getY() - layout.centerY - Math.max(Math.abs(x), Math.abs(pos.getZ())) < REACH;
	}
}
