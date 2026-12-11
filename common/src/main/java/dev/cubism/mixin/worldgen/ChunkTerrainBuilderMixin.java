package dev.cubism.mixin.worldgen;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.VanillaHeights;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.BlockColumn;
import net.minecraft.world.level.levelgen.ChunkTerrainBuilder;
import net.minecraft.world.level.levelgen.NoiseColumn;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.SurfaceExtensions;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The icebergs of a frozen ocean and the hoodoos of eroded badlands fill the air of a column from a height down to the
 * ground. Where that ground lay outside the wedge, it is cleared after the terrain step, and the part of the shape above
 * the diagonal stood in the sky with no ground under it. They now grow only on ground of their own face, with the layout
 * active for the taper of {@code SurfaceExtensionsMixin}. Their blocks outside the wedge are cleared with the rest.
 */
@Mixin(ChunkTerrainBuilder.class)
public abstract class ChunkTerrainBuilderMixin {
	@Unique
	private @Nullable SeamLayout cubism$layout;

	@Inject(method = "<init>", at = @At("TAIL"))
	private void cubism$findCube(CallbackInfo ci, @Local(argsOnly = true) RandomState randomState) {
		this.cubism$layout = ((VanillaHeights) (Object) randomState.verticalAnchors()).cubism$layout();
	}

	@WrapOperation(
		method = "fillChunk",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/SurfaceExtensions;extendErodedBadlands(Lnet/minecraft/world/level/levelgen/NoiseColumn;II)V")
	)
	private void cubism$hoodoosOnOwnGround(SurfaceExtensions extensions, NoiseColumn column, int x, int z, Operation<Void> original) {
		this.cubism$onOwnGround(x, column.topBlockY(), z, () -> original.call(extensions, column, x, z));
	}

	@WrapOperation(
		method = "fillChunk",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/SurfaceExtensions;extendFrozenOcean(ILnet/minecraft/world/level/biome/Biome;Lnet/minecraft/world/level/chunk/BlockColumn;III)V")
	)
	private void cubism$icebergsOnOwnGround(
		SurfaceExtensions extensions, int minSurface, Biome biome, BlockColumn column, int x, int z, int height, Operation<Void> original
	) {
		this.cubism$onOwnGround(x, height - 1, z, () -> original.call(extensions, minSurface, biome, column, x, z, height));
	}

	@Unique
	private void cubism$onOwnGround(int x, int topY, int z, Runnable extension) {
		SeamLayout layout = this.cubism$layout;
		if (layout == null) {
			extension.run();
			return;
		}
		if (!layout.insideWedge(x, topY, z)) {
			return;
		}
		SeamLayout.withActive(layout, () -> {
			extension.run();
			return null;
		});
	}
}
