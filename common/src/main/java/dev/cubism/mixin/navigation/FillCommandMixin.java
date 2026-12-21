package dev.cubism.mixin.navigation;

import com.google.common.collect.Iterators;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.cube.SeamLayout;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.blocks.BlockInput;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.server.commands.FillCommand;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * {@code /fill} fills the box between its corners in cube coordinates, and stores each block in the region that owns
 * it. The corners are storage positions of the regions that own them, and the box between two regions in storage is
 * no box on the cube: across an edge or into a stack it filled blocks that nothing shows, or failed as too large.
 */
@Mixin(FillCommand.class)
public abstract class FillCommandMixin {
	/** The last box made in cube coordinates on this thread: {@code fillBlocks} gets it right after it is made. */
	@Unique private static final ThreadLocal<@Nullable BoundingBox> CUBE_BOX = new ThreadLocal<>();

	@WrapOperation(
		method = {"lambda$wrapWithMode$0", "lambda$wrapWithMode$1", "lambda$wrapWithMode$2", "lambda$wrapWithMode$3", "lambda$wrapWithMode$4", "lambda$register$4", "lambda$register$9"},
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/structure/BoundingBox;fromCorners(Lnet/minecraft/core/Vec3i;Lnet/minecraft/core/Vec3i;)Lnet/minecraft/world/level/levelgen/structure/BoundingBox;"),
		require = 7
	)
	private static BoundingBox cubism$cubeBox(Vec3i from, Vec3i to, Operation<BoundingBox> original, @Local(argsOnly = true) com.mojang.brigadier.context.CommandContext<CommandSourceStack> context) {
		SeamLayout layout = SeamLayout.of(context.getSource().getLevel());
		Vec3 a = layout == null ? null : layout.storageToCube(Vec3.atCenterOf(from));
		Vec3 b = layout == null ? null : layout.storageToCube(Vec3.atCenterOf(to));
		if (a == null || b == null) {
			CUBE_BOX.remove();
			return original.call(from, to);
		}
		BoundingBox box = BoundingBox.fromCorners(BlockPos.containing(a), BlockPos.containing(b));
		CUBE_BOX.set(box);
		return box;
	}

	@WrapOperation(method = "fillBlocks", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;betweenClosed(IIIIII)Ljava/lang/Iterable;"))
	private static Iterable<BlockPos> cubism$storeByOwner(
		int minX, int minY, int minZ, int maxX, int maxY, int maxZ, Operation<Iterable<BlockPos>> original,
		@Local(argsOnly = true) CommandSourceStack source, @Local(argsOnly = true) BoundingBox box
	) {
		SeamLayout layout = SeamLayout.of(source.getLevel());
		if (layout == null || box != CUBE_BOX.get()) {
			return original.call(minX, minY, minZ, maxX, maxY, maxZ);
		}
		return () -> Iterators.transform(BlockPos.betweenClosed(minX, minY, minZ, maxX, maxY, maxZ).iterator(),
			c -> BlockPos.containing(layout.cubeToStorage(c.getX() + 0.5, c.getY() + 0.5, c.getZ() + 0.5)));
	}

	/** The hollow and outline modes find the sides of the box by position, so they get the cube position. */
	@WrapOperation(method = "fillBlocks", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/commands/FillCommand$Filter;filter(Lnet/minecraft/world/level/levelgen/structure/BoundingBox;Lnet/minecraft/core/BlockPos;Lnet/minecraft/commands/arguments/blocks/BlockInput;Lnet/minecraft/server/level/ServerLevel;)Lnet/minecraft/commands/arguments/blocks/BlockInput;"))
	private static BlockInput cubism$filterInCube(FillCommand.Filter filter, BoundingBox box, BlockPos pos, BlockInput input, ServerLevel level, Operation<BlockInput> original) {
		SeamLayout layout = box == CUBE_BOX.get() ? SeamLayout.of(level) : null;
		Vec3 cube = layout == null ? null : layout.storageToCube(Vec3.atCenterOf(pos));
		return original.call(filter, box, cube == null ? pos : BlockPos.containing(cube), input, level);
	}
}
