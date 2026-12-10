package dev.cubism.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 平坦立方体的方块，按表面以下的深度排列：一层 {@code surface}，然后是 {@code top} 直到各层的深板岩深度，
 * 再然后是 {@code lower} 直到基岩核心。某一带为空气时该带是空心的。
 */
public record FlatLayers(Block surface, Block top, Block lower) {
	public static final FlatLayers DEFAULT = new FlatLayers(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.STONE);

	public static final Codec<FlatLayers> CODEC = RecordCodecBuilder.create(i -> i.group(
		BuiltInRegistries.BLOCK.byNameCodec().fieldOf("surface").forGetter(FlatLayers::surface),
		BuiltInRegistries.BLOCK.byNameCodec().fieldOf("top").forGetter(FlatLayers::top),
		BuiltInRegistries.BLOCK.byNameCodec().fieldOf("lower").forGetter(FlatLayers::lower)
	).apply(i, FlatLayers::new));

	/** 某一带的方块：0 为表面，1 为上层带，2 为下层带。 */
	public Block band(int band) {
		return band == 0 ? this.surface : band == 1 ? this.top : this.lower;
	}

	public FlatLayers withBand(int band, Block block) {
		return new FlatLayers(band == 0 ? block : this.surface, band == 1 ? block : this.top, band == 2 ? block : this.lower);
	}

	/** 表面以下某深度的方块，深度 1 的方块为顶层方块。 */
	public BlockState at(double depth, int topDepth, int coreDepth) {
		Block block;
		if (depth <= 0.0) {
			block = Blocks.AIR;
		} else if (depth <= 1.0) {
			block = this.surface;
		} else if (depth <= topDepth) {
			block = this.top;
		} else if (depth <= coreDepth) {
			block = this.lower;
		} else {
			block = Blocks.BEDROCK;
		}
		return block.defaultBlockState();
	}
}
