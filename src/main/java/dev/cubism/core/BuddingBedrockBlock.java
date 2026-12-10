package dev.cubism.core;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BuddingAmethystBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HeavyCoreBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

/**
 * 一种基岩，会在其旁边的空气、静止水、石头或下界岩中长出沉重核心，就像紫水晶母岩长出芽一样。小立方体的核心位于
 * 充满水的洞穴中，若只在空气中生长，那里就不会有沉重核心。
 */
public class BuddingBedrockBlock extends Block {
	/** 随机刻以此概率尝试在六个方向之一上生长。 */
	public static final int GROWTH_CHANCE = 40;

	public BuddingBedrockBlock(Properties properties) {
		super(properties);
	}

	@Override
	protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
		if (random.nextInt(GROWTH_CHANCE) != 0) {
			return;
		}
		BlockPos target = pos.relative(Direction.values()[random.nextInt(6)]);
		BlockState there = level.getBlockState(target);
		if (canGrowInto(there)) {
			level.setBlockAndUpdate(target, grown(there));
		}
	}

	/**
	 * 也包括石头，这样封在小核心周围岩石中的萌发方块无需等待玩家将其打开。在下界中，
	 * 那种岩石是下界岩，而靠近地面的开阔空间大多是熔岩。
	 */
	public static boolean canGrowInto(BlockState state) {
		return BuddingAmethystBlock.canClusterGrowAtState(state) || state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(BlockTags.BASE_STONE_NETHER);
	}

	/** 替代空气、静止水或石头的沉重核心，在水中时含水。 */
	public static BlockState grown(BlockState replaced) {
		return Blocks.HEAVY_CORE.defaultBlockState().setValue(HeavyCoreBlock.WATERLOGGED, replaced.getFluidState().is(Fluids.WATER));
	}
}
