package dev.cubism.mixin.navigation;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.Dynamic2CommandExceptionType;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.cubism.cube.SeamLayout;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.Coordinates;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.ForceLoadCommand;
import net.minecraft.server.level.ColumnPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * {@code /forceload add|remove} with two corners loads the chunks under the area between them in cube coordinates, at
 * the height of the command. The corners arrive as storage columns, and when they lie in two regions vanilla loaded the
 * rectangle of storage between them: up to a whole strip of other regions, or more chunks than it allows. Each corner
 * is read again with its storage height, so it maps back to the cube; the chunks are then gathered
 * along the cube area, as {@link FillCommandMixin} gathers blocks. An area in one region keeps the vanilla code.
 */
@Mixin(ForceLoadCommand.class)
public abstract class ForceLoadCommandMixin {
	@Unique private static final Dynamic2CommandExceptionType TOO_MANY = new Dynamic2CommandExceptionType((max, count) -> Component.translatableEscape("commands.forceload.toobig", max, count));
	@Unique private static final SimpleCommandExceptionType ADD_FAILED = new SimpleCommandExceptionType(Component.translatable("commands.forceload.added.failure"));
	@Unique private static final SimpleCommandExceptionType REMOVE_FAILED = new SimpleCommandExceptionType(Component.translatable("commands.forceload.removed.failure"));
	@Unique private static final int MAX_CHUNKS = 256;
	/** The storage position of each column argument, by its column, until the forceload that reads it. */
	@Unique private static final ThreadLocal<Map<Long, BlockPos>> CORNERS = ThreadLocal.withInitial(HashMap::new);

	// The command lambdas that read two corners, by their names in the unobfuscated jar.
	@WrapOperation(method = {"lambda$register$0", "lambda$register$1", "lambda$register$2", "lambda$register$3"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/commands/arguments/coordinates/ColumnPosArgument;getColumnPos(Lcom/mojang/brigadier/context/CommandContext;Ljava/lang/String;)Lnet/minecraft/server/level/ColumnPos;"))
	private static ColumnPos cubism$keepHeight(CommandContext<CommandSourceStack> context, String name, Operation<ColumnPos> original) {
		ColumnPos column = original.call(context, name);
		BlockPos pos = context.getArgument(name, Coordinates.class).getBlockPos(context.getSource());
		Map<Long, BlockPos> corners = CORNERS.get();
		if (corners.size() > 8) {
			corners.clear();
		}
		corners.put(column.toLong(), pos);
		return column;
	}

	@Inject(method = "changeForceLoad", at = @At("HEAD"), cancellable = true)
	private static void cubism$loadOnCube(CommandSourceStack source, ColumnPos from, ColumnPos to, boolean add, CallbackInfoReturnable<Integer> cir) throws CommandSyntaxException {
		Map<Long, BlockPos> corners = CORNERS.get();
		BlockPos a = corners.remove(from.toLong()), b = corners.remove(to.toLong());
		ServerLevel level = source.getLevel();
		SeamLayout layout = SeamLayout.of(level);
		Vec3 ca = layout == null || a == null ? null : layout.storageToCube(Vec3.atCenterOf(a));
		Vec3 cb = layout == null || b == null ? null : layout.storageToCube(Vec3.atCenterOf(b));
		if (ca == null || cb == null) {
			return;
		}
		int minX = (int) Math.floor(Math.min(ca.x, cb.x)), maxX = (int) Math.floor(Math.max(ca.x, cb.x));
		int minZ = (int) Math.floor(Math.min(ca.z, cb.z)), maxZ = (int) Math.floor(Math.max(ca.z, cb.z));
		double y = ca.y;
		// Chunks of a region are 16 blocks along the cube axes too, so a step of 8 meets every chunk on the way.
		Set<ChunkPos> chunks = new LinkedHashSet<>();
		for (int x = minX; ; x = Math.min(x + 8, maxX)) {
			for (int z = minZ; ; z = Math.min(z + 8, maxZ)) {
				chunks.add(ChunkPos.containing(BlockPos.containing(layout.cubeToStorage(x + 0.5, y, z + 0.5))));
				if (chunks.size() > MAX_CHUNKS) {
					throw TOO_MANY.create(MAX_CHUNKS, (long) ((maxX - minX) / 16 + 1) * ((maxZ - minZ) / 16 + 1));
				}
				if (z == maxZ) {
					break;
				}
			}
			if (x == maxX) {
				break;
			}
		}
		ChunkPos first = ChunkPos.containing(new BlockPos(from.x(), 0, from.z())), last = ChunkPos.containing(new BlockPos(to.x(), 0, to.z()));
		long vanilla = (long) (Math.abs(first.x() - last.x()) + 1) * (Math.abs(first.z() - last.z()) + 1);
		if (chunks.size() == vanilla && chunks.contains(first) && chunks.contains(last)) {
			return;
		}
		int changed = 0;
		for (ChunkPos chunk : chunks) {
			if (level.setChunkForced(chunk.x(), chunk.z(), add)) {
				changed++;
			}
		}
		if (changed == 0) {
			throw (add ? ADD_FAILED : REMOVE_FAILED).create();
		}
		int count = changed;
		// As vanilla, the chunks of the two corners, which /forceload query lists in the same storage numbers.
		source.sendSuccess(() -> Component.translatable(
			add ? "commands.forceload.added.multiple" : "commands.forceload.removed.multiple",
			count, Component.translationArg(level.dimension().identifier()), Component.translationArg(first), Component.translationArg(last)
		), true);
		cir.setReturnValue(count);
	}
}
