package dev.cubism.seam;

import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * 实体在其区域楔形之外所站立的方块。区域在那里只有被清空的空气，而碰撞
 * 读取拥有该位置的面上的方块（BlockCollisionsMixin）。没有这些读取，实体的声音、
 * 粒子和方块效果就会读到空气：客户端上没有脚步声，也没有黏液块弹跳，而在
 * 服务器上只有能完整旋转的方块才起作用。
 *
 * <p>两个相邻面相互旋转了 90 度，因此站在接缝另一侧方块上的实体总是站在该方块的某个
 * 侧面上。{@link #ANY_FACE} 中的方块在每个面上表现相同，其侧面即为地面。其他任何方块只提供
 * 声音和外观而不产生效果：原版只通过顶面起作用，因此床的侧面不会弹跳，
 * 耕地也不会从侧面被踩坏。所属方块按原样读取而不旋转，这样客户端和服务器
 * 结果一致，且无法旋转的方块仍有其声音。
 */
public final class SeamContact {
	public static final TagKey<Block> ANY_FACE = TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(CubismMod.MOD_ID, "acts_on_any_face"));

	private SeamContact() {}

	/** 实体在某位置接触的方块，用于其声音和外观。 */
	public static BlockState touched(Level level, BlockPos pos, BlockState read) {
		BlockState real = across(level, pos);
		return real == null ? read : real;
	}

	/** 在某位置作用于实体的方块。在接缝另一侧，{@link #ANY_FACE} 之外的方块按石头处理。 */
	public static BlockState acting(Level level, BlockPos pos, BlockState read) {
		BlockState real = across(level, pos);
		return real == null ? read : real.is(ANY_FACE) ? real : Blocks.STONE.defaultBlockState();
	}

	/**
	 * 跨接缝读取其相邻方块的红石粉：那里的红石粉是拥有该位置的面上的红石粉，其他
	 * 方块保持读取所得。红石粉无法旋转 90 度，因此其旋转后的状态是空气，两个
	 * 面上的红石线无法连接。只有红石粉按原始状态读取：中继器的朝向处于其自身面的坐标系中。
	 */
	public static BlockState wire(BlockGetter getter, BlockPos pos, BlockState read) {
		BlockState real = getter instanceof Level level ? across(level, pos) : null;
		return real != null && real.is(Blocks.REDSTONE_WIRE) ? real : read;
	}

	/** 方块逻辑针对某位置起作用的地方：在接缝另一侧为所属位置，否则为该位置本身。 */
	public static BlockPos real(Level level, BlockPos pos) {
		BlockPos owner = loadedOwner(level, pos);
		return owner == null ? pos : owner;
	}

	private static @Nullable BlockState across(Level level, BlockPos pos) {
		BlockPos owner = loadedOwner(level, pos);
		return owner == null ? null : level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(owner.getX()), SectionPos.blockToSectionCoord(owner.getZ())).getBlockState(owner);
	}

	/** 楔形之外某位置上的一个方向，转换到其所属位置的坐标系中。 */
	public static Direction turned(Level level, BlockPos pos, BlockPos owner, Direction direction) {
		return SeamInteraction.rotate(SeamLayout.of(level).motionBetween(pos.getX(), owner.getX()), direction);
	}

	/** 楔形之外某位置的所属位置；在楔形内或所属区块未加载时为 null。 */
	public static @Nullable BlockPos loadedOwner(Level level, BlockPos pos) {
		SeamLayout layout = SeamLayout.of(level);
		BlockPos owner = layout == null ? null : SeamInteraction.loadedOwner(level, layout, pos);
		return owner == pos ? null : owner;
	}
}
