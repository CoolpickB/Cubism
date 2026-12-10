package dev.cubism.seam;

import com.mojang.math.OctahedralGroup;
import dev.cubism.cube.SeamLayout;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * 将方块状态从一个面的坐标系转换到相邻面的坐标系，使接缝旁的方块能看到对面的方块。两个相邻面绕其共享的棱
 * 相差 90 度，而原版状态只能绕竖直轴旋转。因此状态通过其方向、轴和侧面属性进行旋转，且只有当旋转后的状态
 * 具有旋转后的形状时，这次旋转才算数。
 *
 * <p>无法旋转的状态（例如会躺在墙上的地面火把）若是完整方块则保持原样，否则显示为空气。作为空气，该方块
 * 不会支撑或连接接缝对面的方块，对面的方块也不会误把它弹掉。
 */
public final class SeamStates {
	private static final int FACES = SeamLayout.FACES.length;
	@SuppressWarnings("unchecked")
	private static final Map<BlockState, BlockState>[] TURNED = new Map[FACES * FACES];

	static {
		for (int i = 0; i < TURNED.length; i++) {
			TURNED[i] = new ConcurrentHashMap<>();
		}
	}

	private SeamStates() {}

	public static BlockState turn(SeamLayout layout, BlockState state, int fromFace, int toFace) {
		if (fromFace == toFace) {
			return state;
		}
		return TURNED[fromFace * FACES + toFace].computeIfAbsent(state, s -> compute(layout, s, fromFace, toFace));
	}

	/**
	 * 同 {@link #turn}，供网格构建器使用。无法旋转的流体方块保持原样，使水仍能与接缝对面的水相接。
	 * 连接纹理（例如 Continuity 的）也读取旋转后的方块。
	 */
	public static BlockState turnForMesh(SeamLayout layout, BlockState state, int fromFace, int toFace) {
		BlockState turned = turn(layout, state, fromFace, toFace);
		return turned.isAir() && !state.getFluidState().isEmpty() ? state : turned;
	}

	/**
	 * 某个面的网格构建器在其楔形之外的 {@code x y z} 处读取到的状态，其真实方块为 {@code owner}。跨过接缝，
	 * 朝向棱的方向变为向下，所以此面上紧邻楔形的流体，其侧面位于所有者下方流体的表面上，而那由所有者面绘制。
	 * 流体上方的空气读作该流体，这样两个半透明表面就不会互相叠在一起。仅限 {@code x y z} 下方的位置也在楔形
	 * 之外的地方：在那里，此面上流体的顶面并不是这样的侧面，否则会留下一个洞。
	 */
	public static BlockState meshStateAcross(SeamLayout layout, BlockGetter level, BlockPos owner, int x, int y, int z) {
		BlockState state = level.getBlockState(owner);
		if (state.isAir() && !layout.insideWedge(x, y - 1, z)) {
			FluidState below = layout.insideWedge(owner.getX(), owner.getY() - 1, owner.getZ())
				? level.getFluidState(owner.below()) : fluidBeside(layout, level, x, y, z);
			if (!below.isEmpty()) {
				return below.createLegacyBlock();
			}
		}
		return turnForMesh(layout, state, layout.faceIndexAt(owner.getX()), layout.faceIndexAt(x));
	}

	/**
	 * 此面在其楔形内 {@code x y z} 旁边的流体，或为空。当所有者面不拥有对角线上的方块时，所有者下方就是该方块：
	 * 它属于此面，正是 {@code x y z} 旁边的那个方块。若在所有者下方读取，它曾是空气，表面下的流体会在每条棱的
	 * 一个面上沿对角线呈台阶状显示侧面。上方没有流体的流体是顶层：它在那里的侧面是棱对面表面的边缘，必须显示。
	 * 四个侧面都要检查，因为在面的角附近，楔形沿另一条轴延伸。它之外的流体也必须是流体：水体的台阶后面还有
	 * 更多水，而沿棱流下、一格厚的瀑布则没有。若读作水，这种瀑布旁的空气会把它的每个侧面都遮住。
	 */
	public static FluidState fluidBeside(SeamLayout layout, BlockGetter level, int x, int y, int z) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int d = 0; d < 4; d++) {
			int dx = d == 0 ? 1 : d == 1 ? -1 : 0;
			int dz = d == 2 ? 1 : d == 3 ? -1 : 0;
			pos.set(x + dx, y, z + dz);
			if (layout.insideWedge(pos.getX(), y, pos.getZ())) {
				FluidState fluid = level.getFluidState(pos);
				if (!fluid.isEmpty() && !level.getFluidState(pos.above()).isEmpty() && !level.getFluidState(pos.offset(dx, 0, dz)).isEmpty()) {
					return fluid;
				}
			}
		}
		return Fluids.EMPTY.defaultFluidState();
	}

	/** 当一个非空气状态转换为空气替身时为 true。 */
	public static boolean unturnable(SeamLayout layout, BlockState state, int fromFace, int toFace) {
		return !state.isAir() && turn(layout, state, fromFace, toFace).isAir();
	}

	private static BlockState compute(SeamLayout layout, BlockState state, int fromFace, int toFace) {
		int[] m = layout.motion(fromFace, toFace);
		BlockState turned = turnProperties(state, m);
		if (turned != null) {
			OctahedralGroup rotation = layout.blockRotation(fromFace, toFace);
			VoxelShape expected = Shapes.rotate(shape(state), rotation);
			if (!Shapes.joinIsNotEmpty(expected, shape(turned), BooleanOp.NOT_SAME)) {
				return turned;
			}
		}
		return state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) ? state : Blocks.AIR.defaultBlockState();
	}

	private static VoxelShape shape(BlockState state) {
		return state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
	}

	private static @Nullable BlockState turnProperties(BlockState state, int[] m) {
		BlockState out = state;
		for (Property<?> property : state.getProperties()) {
			Object value = state.getValue(property);
			Object turned;
			if (value instanceof Direction direction) {
				turned = SeamInteraction.rotate(m, direction);
			} else if (value instanceof Direction.Axis axis) {
				turned = SeamInteraction.rotate(m, Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE)).getAxis();
			} else {
				continue;
			}
			if (!property.getPossibleValues().contains(turned)) {
				return null;
			}
			out = with(out, property, turned);
		}
		// 侧面标志（如藤蔓和蘑菇方块上的）随其侧面移动。若某个已设置的标志没有可移动到的侧面，
		// 则无法旋转。
		BlockState sides = out;
		for (BooleanProperty property : PipeBlock.PROPERTY_BY_DIRECTION.values()) {
			if (state.hasProperty(property)) {
				sides = sides.setValue(property, false);
			}
		}
		for (Map.Entry<Direction, BooleanProperty> side : PipeBlock.PROPERTY_BY_DIRECTION.entrySet()) {
			if (!state.hasProperty(side.getValue()) || !state.getValue(side.getValue())) {
				continue;
			}
			BooleanProperty target = PipeBlock.PROPERTY_BY_DIRECTION.get(SeamInteraction.rotate(m, side.getKey()));
			if (!state.hasProperty(target)) {
				return null;
			}
			sides = sides.setValue(target, true);
		}
		out = sides;
		return out;
	}

	private static <T extends Comparable<T>> BlockState with(BlockState state, Property<T> property, Object value) {
		return state.setValue(property, property.getValueClass().cast(value));
	}
}
