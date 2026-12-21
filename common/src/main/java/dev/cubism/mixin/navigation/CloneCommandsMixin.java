package dev.cubism.mixin.navigation;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.Dynamic2CommandExceptionType;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.tree.CommandNode;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamStates;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.TemplateMirrorArgument;
import net.minecraft.commands.arguments.TemplateRotationArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.CloneCommands;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Clearable;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.pattern.BlockInWorld;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * {@code /clone} reads its corners in cube coordinates, as {@link FillCommandMixin} reads a box. The low corner of the
 * source in cube coordinates always lands on the destination, and the copy swings around it, as a template does around
 * its origin in {@code /place template}. By default the copy keeps its place in the frame of the face it is on, as
 * vanilla copies within one face: copied onto another face, it stands on that face. {@code rotated <rotation> [<mirror>]}
 * at the end then turns it around that face's up, with the words of {@code /place template}. {@code unrotated} keeps
 * its direction on the cube instead, moved along the cube axes. Each block is read from the region that owns it and
 * written to the region that owns its destination, turned to that region's frame. When vanilla's storage copy gives
 * the same result, vanilla copies it.
 */
@Mixin(CloneCommands.class)
public abstract class CloneCommandsMixin {
	@Unique private static final SimpleCommandExceptionType OVERLAP = new SimpleCommandExceptionType(Component.translatable("commands.clone.overlap"));
	@Unique private static final Dynamic2CommandExceptionType TOO_BIG = new Dynamic2CommandExceptionType((max, count) -> Component.translatableEscape("commands.clone.toobig", max, count));
	@Unique private static final SimpleCommandExceptionType FAILED = new SimpleCommandExceptionType(Component.translatable("commands.clone.failed"));

	@Unique
	private record Turn(boolean face, Rotation rotation, Mirror mirror) {}

	@Unique private static final Turn STAND = new Turn(true, Rotation.NONE, Mirror.NONE);
	@Unique private static final ThreadLocal<Turn> TURN = ThreadLocal.withInitial(() -> STAND);

	@Unique
	private record Copied(BlockPos from, BlockPos to, BlockState state, @Nullable CompoundTag data, @Nullable DataComponentMap components) {}

	/** Adds {@code unrotated} and {@code rotated} after every point where a clone command can end. */
	@Inject(method = "register", at = @At("TAIL"))
	private static void cubism$addTurns(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context, CallbackInfo ci) {
		cubism$addTurns(dispatcher.getRoot().getChild("clone"), new HashSet<>());
	}

	@Unique
	private static void cubism$addTurns(CommandNode<CommandSourceStack> node, Set<CommandNode<CommandSourceStack>> seen) {
		if (!seen.add(node)) {
			return;
		}
		for (CommandNode<CommandSourceStack> child : new ArrayList<>(node.getChildren())) {
			cubism$addTurns(child, seen);
		}
		Command<CommandSourceStack> command = node.getCommand();
		if (command != null && node.getRedirect() == null) {
			node.addChild(Commands.literal("unrotated").executes(context -> cubism$run(command, context, new Turn(false, Rotation.NONE, Mirror.NONE))).build());
			node.addChild(Commands.literal("rotated").then(Commands.argument("rotation", TemplateRotationArgument.templateRotation())
				.executes(context -> cubism$run(command, context, new Turn(true, TemplateRotationArgument.getRotation(context, "rotation"), Mirror.NONE)))
				.then(Commands.argument("mirror", TemplateMirrorArgument.templateMirror()).executes(context -> cubism$run(command, context,
					new Turn(true, TemplateRotationArgument.getRotation(context, "rotation"), TemplateMirrorArgument.getMirror(context, "mirror"))))))
				.build());
		}
	}

	@Unique
	private static int cubism$run(Command<CommandSourceStack> command, CommandContext<CommandSourceStack> context, Turn turn) throws CommandSyntaxException {
		TURN.set(turn);
		try {
			return command.run(context);
		} finally {
			TURN.set(STAND);
		}
	}

	@Inject(method = "clone", at = @At("HEAD"), cancellable = true)
	private static void cubism$cloneOnCube(
		CommandSourceStack source, @Coerce Object begin, @Coerce Object end, @Coerce Object destination,
		Predicate<BlockInWorld> filter, @Coerce Enum<?> mode, boolean strict, CallbackInfoReturnable<Integer> cir
	) throws CommandSyntaxException {
		ServerLevel level = ((CloneTargetAccessor) begin).cubism$dimension();
		if (((CloneTargetAccessor) end).cubism$dimension() != level || ((CloneTargetAccessor) destination).cubism$dimension() != level) {
			return;
		}
		SeamLayout layout = SeamLayout.of(level);
		BlockPos a = cubism$cube(layout, ((CloneTargetAccessor) begin).cubism$position());
		BlockPos b = cubism$cube(layout, ((CloneTargetAccessor) end).cubism$position());
		BlockPos d = cubism$cube(layout, ((CloneTargetAccessor) destination).cubism$position());
		if (layout == null || a == null || b == null || d == null) {
			return;
		}
		BoundingBox from = BoundingBox.fromCorners(a, b);
		long count = (long) from.getXSpan() * from.getYSpan() * from.getZSpan();
		int max = level.getGameRules().get(GameRules.MAX_BLOCK_MODIFICATIONS);
		if (count > max) {
			throw TOO_BIG.create(max, count);
		}
		Turn turn = TURN.get();
		int fromFace = cubism$owner(layout, a);
		int toFace = cubism$owner(layout, d);
		BoundingBox to = null;
		for (int i = 0; i < 8; i++) {
			BlockPos corner = new BlockPos((i & 1) == 0 ? from.minX() : from.maxX(), (i & 2) == 0 ? from.minY() : from.maxY(), (i & 4) == 0 ? from.minZ() : from.maxZ());
			BoundingBox target = new BoundingBox(cubism$target(layout, turn, fromFace, toFace, from, d, corner));
			to = to == null ? target : to.encapsulate(target);
		}
		if ("NORMAL".equals(mode.name()) && from.intersects(to)) {
			throw OVERLAP.create();
		}
		// Vanilla moves the low corner of the storage box onto the storage destination, keeping every offset. When each
		// box lies in one region, no state turns, and every block moves by that same offset, that is this copy.
		BlockPos storageBegin = ((CloneTargetAccessor) begin).cubism$position(), storageEnd = ((CloneTargetAccessor) end).cubism$position();
		BlockPos shift = ((CloneTargetAccessor) destination).cubism$position()
			.subtract(new BlockPos(Math.min(storageBegin.getX(), storageEnd.getX()), Math.min(storageBegin.getY(), storageEnd.getY()), Math.min(storageBegin.getZ(), storageEnd.getZ())));
		List<BlockPos[]> pairs = new ArrayList<>();
		boolean vanilla = turn.rotation() == Rotation.NONE && turn.mirror() == Mirror.NONE && (turn.face() || fromFace == toFace);
		for (BlockPos c : BlockPos.betweenClosed(from.minX(), from.minY(), from.minZ(), from.maxX(), from.maxY(), from.maxZ())) {
			BlockPos src = cubism$storage(layout, c);
			BlockPos dst = cubism$storage(layout, cubism$target(layout, turn, fromFace, toFace, from, d, c));
			vanilla &= cubism$region(layout, src) == fromFace && cubism$region(layout, dst) == toFace && dst.subtract(src).equals(shift);
			pairs.add(new BlockPos[] {src, dst});
		}
		if (vanilla) {
			return;
		}
		boolean move = "MOVE".equals(mode.name());
		List<Copied> solid = new ArrayList<>();
		List<Copied> rest = new ArrayList<>();
		for (BlockPos[] pair : pairs) {
			BlockPos src = pair[0], dst = pair[1];
			if (!filter.test(new BlockInWorld(level, src, false))) {
				continue;
			}
			BlockState state = level.getBlockState(src);
			int srcRegion = cubism$region(layout, src), dstRegion = cubism$region(layout, dst);
			// The rotation and the mirror apply in the frame of the destination face, whose storage y is its up.
			state = turn.face()
				? cubism$turn(layout, cubism$turn(layout, state, srcRegion, fromFace).mirror(turn.mirror()).rotate(turn.rotation()), toFace, dstRegion)
				: cubism$turn(layout, state, srcRegion, dstRegion);
			BlockEntity entity = level.getBlockEntity(src);
			CompoundTag data = null;
			DataComponentMap components = null;
			if (entity != null) {
				TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, source.registryAccess());
				entity.saveCustomOnly(output);
				data = output.buildResult();
				components = entity.components();
			}
			Copied copied = new Copied(src, dst, state, data, components);
			(state.isSolidRender() ? solid : rest).add(copied);
		}
		if (solid.isEmpty() && rest.isEmpty()) {
			throw FAILED.create();
		}
		List<Copied> all = new ArrayList<>(solid);
		all.addAll(rest);
		if (move) {
			for (Copied copied : all) {
				if (level.getBlockEntity(copied.from()) instanceof Clearable clearable) {
					clearable.clearContent();
				}
				level.setBlock(copied.from(), Blocks.BARRIER.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
			}
			for (Copied copied : all) {
				level.setBlock(copied.from(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
			}
		}
		// Barriers first, so the blocks placed next do not pop off what they hang on before it is placed.
		for (Copied copied : all) {
			if (level.getBlockEntity(copied.to()) instanceof Clearable clearable) {
				clearable.clearContent();
			}
			level.setBlock(copied.to(), Blocks.BARRIER.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
		}
		for (Copied copied : all) {
			level.setBlock(copied.to(), copied.state(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
			BlockEntity entity = copied.data() == null ? null : level.getBlockEntity(copied.to());
			if (entity != null) {
				entity.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), copied.data()));
				entity.setComponents(copied.components());
				entity.setChanged();
			}
		}
		if (!strict) {
			for (Copied copied : all) {
				level.updateNeighborsAt(copied.to(), copied.state().getBlock(), null);
			}
		}
		int cloned = all.size();
		source.sendSuccess(() -> Component.translatable("commands.clone.success", cloned), true);
		cir.setReturnValue(cloned);
	}

	@Unique
	private static @Nullable BlockPos cubism$cube(@Nullable SeamLayout layout, BlockPos storage) {
		Vec3 cube = layout == null ? null : layout.storageToCube(Vec3.atCenterOf(storage));
		return cube == null ? null : BlockPos.containing(cube);
	}

	@Unique
	private static BlockPos cubism$storage(SeamLayout layout, BlockPos cube) {
		return BlockPos.containing(layout.cubeToStorage(cube.getX() + 0.5, cube.getY() + 0.5, cube.getZ() + 0.5));
	}

	@Unique
	private static int cubism$region(SeamLayout layout, BlockPos storage) {
		return layout.regionAt(storage.getX(), storage.getZ());
	}

	@Unique
	private static int cubism$owner(SeamLayout layout, BlockPos cube) {
		return cubism$region(layout, cubism$storage(layout, cube));
	}

	/** A block that cannot lie in the new frame, such as stairs on their side, keeps its state, so the copy loses no block. */
	@Unique
	private static BlockState cubism$turn(SeamLayout layout, BlockState state, int fromRegion, int toRegion) {
		BlockState turned = SeamStates.turn(layout, state, fromRegion, toRegion);
		return turned.isAir() && !state.isAir() ? state : turned;
	}

	/** Where a block of the box lands, in cube coordinates. */
	@Unique
	private static BlockPos cubism$target(SeamLayout layout, Turn turn, int fromFace, int toFace, BoundingBox from, BlockPos d, BlockPos c) {
		BlockPos offset = c.offset(-from.minX(), -from.minY(), -from.minZ());
		if (!turn.face()) {
			return d.offset(offset);
		}
		// The offset in the frame of the source face: a frame is a rotation, so its transpose turns the cube into it.
		int[] m = layout.rotation(fromFace);
		double lx = m[0] * offset.getX() + m[3] * offset.getY() + m[6] * offset.getZ();
		double ly = m[1] * offset.getX() + m[4] * offset.getY() + m[7] * offset.getZ();
		double lz = m[2] * offset.getX() + m[5] * offset.getY() + m[8] * offset.getZ();
		// Mirror, then rotate around the face's up, as a template is placed: a clockwise turn takes x to z.
		double x = turn.mirror() == Mirror.FRONT_BACK ? -lx : lx, z = turn.mirror() == Mirror.LEFT_RIGHT ? -lz : lz;
		double[] l = switch (turn.rotation()) {
			case CLOCKWISE_90 -> new double[] {-z, ly, x};
			case CLOCKWISE_180 -> new double[] {-x, ly, -z};
			case COUNTERCLOCKWISE_90 -> new double[] {z, ly, -x};
			default -> new double[] {x, ly, z};
		};
		int[] n = layout.rotation(toFace);
		return d.offset(
			(int) Math.round(n[0] * l[0] + n[1] * l[1] + n[2] * l[2]),
			(int) Math.round(n[3] * l[0] + n[4] * l[1] + n[5] * l[2]),
			(int) Math.round(n[6] * l[0] + n[7] * l[1] + n[8] * l[2])
		);
	}
}
