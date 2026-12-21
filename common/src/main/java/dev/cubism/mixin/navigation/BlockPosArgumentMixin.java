package dev.cubism.mixin.navigation;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.cube.SeamLayout;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A block a few steps up in space is stored far from the sender, in the space region, where nobody may have loaded the
 * chunk. A command there loads the chunk instead of failing as not loaded.
 */
@Mixin(BlockPosArgument.class)
public abstract class BlockPosArgumentMixin {
	@WrapOperation(method = "getLoadedBlockPos(Lcom/mojang/brigadier/context/CommandContext;Lnet/minecraft/server/level/ServerLevel;Ljava/lang/String;)Lnet/minecraft/core/BlockPos;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;hasChunkAt(Lnet/minecraft/core/BlockPos;)Z"), require = 0)
	private static boolean cubism$loadSpace(ServerLevel level, BlockPos pos, Operation<Boolean> original) {
		return original.call(level, pos) || cubism$loadSpaceChunk(level, pos);
	}

	// NeoForge moves the check into an overload that takes any level, so each loader has only one of the two calls.
	@WrapOperation(method = "getLoadedBlockPos(Lcom/mojang/brigadier/context/CommandContext;Lnet/minecraft/world/level/Level;Ljava/lang/String;)Lnet/minecraft/core/BlockPos;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;hasChunkAt(Lnet/minecraft/core/BlockPos;)Z"), require = 0)
	private static boolean cubism$loadSpaceNeo(Level level, BlockPos pos, Operation<Boolean> original) {
		return original.call(level, pos) || cubism$loadSpaceChunk(level, pos);
	}

	private static boolean cubism$loadSpaceChunk(Level level, BlockPos pos) {
		SeamLayout layout = SeamLayout.of(level);
		int region = layout == null ? -1 : layout.regionAt(pos.getX(), pos.getZ());
		if (region != SeamLayout.SPACE) {
			return false;
		}
		level.getChunk(Mth.floor(pos.getX() / 16.0), Mth.floor(pos.getZ() / 16.0));
		return true;
	}
}
