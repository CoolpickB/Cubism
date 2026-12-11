package dev.cubism.mixin.worldgen;

import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.VanillaHeights;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(VerticalAnchor.Context.class)
public abstract class VerticalAnchorContextMixin implements VanillaHeights {
	@Unique
	private @Nullable SeamLayout cubism$layout;

	@Inject(
		method = "from(Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/world/level/LevelHeightAccessor;)Lnet/minecraft/world/level/levelgen/VerticalAnchor$Context;",
		at = @At("RETURN")
	)
	private static void cubism$findCube(ChunkGenerator generator, LevelHeightAccessor heights, CallbackInfoReturnable<VerticalAnchor.Context> cir) {
		SeamLayout layout = SeamLayout.of(generator);
		// The Nether keeps its storage frame, which is the vanilla one.
		((VanillaHeights) (Object) cir.getReturnValue()).cubism$setLayout(layout != null && !layout.nether ? layout : null);
	}

	@Override
	public @Nullable SeamLayout cubism$layout() {
		return this.cubism$layout;
	}

	@Override
	public void cubism$setLayout(@Nullable SeamLayout layout) {
		this.cubism$layout = layout;
	}
}
