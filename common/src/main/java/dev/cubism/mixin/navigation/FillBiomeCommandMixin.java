package dev.cubism.mixin.navigation;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.Dynamic2CommandExceptionType;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.datafixers.util.Either;
import dev.cubism.cube.SeamLayout;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.FillBiomeCommand;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * {@code /fillbiome} sets the biome in the box between its corners in cube coordinates. When the box spans regions,
 * vanilla filled the storage between two positions of different regions. Here the box is split by region, and each
 * part is filled in the storage of its own region, the smallest storage box that holds it. That box can reach past the
 * diagonal into the region's margin, where nothing reads the biome. A box in one region keeps the vanilla code.
 */
@Mixin(FillBiomeCommand.class)
public abstract class FillBiomeCommandMixin {
	@Unique private static final Dynamic2CommandExceptionType TOO_BIG = new Dynamic2CommandExceptionType((max, count) -> Component.translatableEscape("commands.fillbiome.toobig", max, count));
	@Unique private static final SimpleCommandExceptionType NO_CHANGES = new SimpleCommandExceptionType(Component.translatable("commands.fillbiome.no_changes"));

	@Inject(method = "fill(Lnet/minecraft/commands/CommandSourceStack;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Holder$Reference;Ljava/util/function/Predicate;)I", at = @At("HEAD"), cancellable = true)
	private static void cubism$fillOnCube(
		CommandSourceStack source, BlockPos from, BlockPos to, Holder.Reference<Biome> biome, Predicate<Holder<Biome>> filter, CallbackInfoReturnable<Integer> cir
	) throws CommandSyntaxException {
		ServerLevel level = source.getLevel();
		SeamLayout layout = SeamLayout.of(level);
		Vec3 ca = layout == null ? null : layout.storageToCube(Vec3.atCenterOf(from));
		Vec3 cb = layout == null ? null : layout.storageToCube(Vec3.atCenterOf(to));
		if (ca == null || cb == null) {
			return;
		}
		BoundingBox box = BoundingBox.fromCorners(BlockPos.containing(ca), BlockPos.containing(cb));
		long volume = (long) box.getXSpan() * box.getYSpan() * box.getZSpan();
		int max = level.getGameRules().get(GameRules.MAX_BLOCK_MODIFICATIONS);
		if (volume > max) {
			throw TOO_BIG.create(max, volume);
		}
		// Every block, as the part of a region next to a diagonal is not a box: a coarser step leaves out the biome
		// entries between its last row and the diagonal. Each region keeps the storage box of its part.
		Map<Integer, BoundingBox> parts = new HashMap<>();
		for (BlockPos cube : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())) {
			BlockPos storage = BlockPos.containing(layout.cubeToStorage(cube.getX() + 0.5, cube.getY() + 0.5, cube.getZ() + 0.5));
			int region = layout.regionAt(storage.getX(), storage.getZ());
			BoundingBox part = parts.get(region);
			if (part == null) {
				parts.put(region, new BoundingBox(storage));
			} else {
				part.encapsulate(storage);
			}
		}
		if (parts.size() < 2) {
			return;
		}
		int count = 0;
		for (BoundingBox part : parts.values()) {
			Either<Integer, CommandSyntaxException> result = FillBiomeCommand.fill(
				level, new BlockPos(part.minX(), part.minY(), part.minZ()), new BlockPos(part.maxX(), part.maxY(), part.maxZ()), biome, filter, message -> {});
			if (result.right().isPresent()) {
				throw result.right().get();
			}
			count += result.left().get();
		}
		if (count == 0) {
			throw NO_CHANGES.create();
		}
		int set = count;
		// Wrapped, so that CommandSourceStackMixin does not take these cube numbers for storage ones.
		source.sendSuccess(() -> Component.empty().append(Component.translatable("commands.fillbiome.success.count", set, box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ())), true);
		cir.setReturnValue(set);
	}
}
