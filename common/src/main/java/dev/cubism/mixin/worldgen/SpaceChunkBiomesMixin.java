package dev.cubism.mixin.worldgen;

import dev.cubism.cube.SeamLayout;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatusTasks;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import net.minecraft.server.level.GenerationChunkHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The empty chunks of {@code SpaceChunksMixin} take the void biome without sampling the climate. */
@Mixin(ChunkStatusTasks.class)
public abstract class SpaceChunkBiomesMixin {
	/** The biomes of the next chunks are made from these noise biomes, so an empty chunk still needs them. */
	@Inject(method = "generateNoiseBiomes", at = @At("HEAD"), cancellable = true)
	private static void cubism$voidNoiseInEmptyChunks(
		WorldGenContext context, ChunkStep step, StaticCache2D<GenerationChunkHolder> chunks, ChunkAccess chunk,
		CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir
	) {
		ServerLevel level = context.level();
		if (cubism$empty(level, chunk)) {
			Holder<Biome> nothing = cubism$void(level);
			((ProtoChunk) chunk).fillNoiseBiomesFromNoise(level.palettedContainerFactory(), (x, y, z) -> nothing);
			cir.setReturnValue(CompletableFuture.completedFuture(chunk));
		}
	}

	@Inject(method = "upscaleBiomes", at = @At("HEAD"), cancellable = true)
	private static void cubism$voidInEmptyChunks(
		WorldGenContext context, ChunkStep step, StaticCache2D<GenerationChunkHolder> chunks, ChunkAccess chunk,
		CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir
	) {
		ServerLevel level = context.level();
		if (cubism$empty(level, chunk)) {
			Holder<Biome> nothing = cubism$void(level);
			chunk.fillBiomes((x, y, z) -> nothing);
			cir.setReturnValue(CompletableFuture.completedFuture(chunk));
		}
	}

	@Unique
	private static boolean cubism$empty(ServerLevel level, ChunkAccess chunk) {
		SeamLayout layout = SeamLayout.of(level.getChunkSource().getGenerator());
		return layout != null && layout.emptyChunk(chunk.getPos());
	}

	@Unique
	private static Holder<Biome> cubism$void(ServerLevel level) {
		return level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.THE_VOID);
	}
}
