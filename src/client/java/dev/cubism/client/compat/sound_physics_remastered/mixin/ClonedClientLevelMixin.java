package dev.cubism.client.compat.sound_physics_remastered.mixin;

import com.sonicether.soundphysics.world.ClonedClientLevel;
import com.sonicether.soundphysics.world.ClonedLevelChunk;
import dev.cubism.client.compat.sound_physics_remastered.SoundSeams;
import dev.cubism.cube.SeamLayout;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.HashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Sound Physics 在主线程之外读取的关卡副本。它复制玩家周围的一个正方形范围的区块，
 * 而相邻面的区块在存储中位于别处，因此也会一并复制。参见 {@link SoundSeams}。
 */
@Mixin(value = ClonedClientLevel.class, remap = false)
public abstract class ClonedClientLevelMixin {
	@Shadow @Final private HashMap<ChunkPos, ClonedLevelChunk> clonedLevelChunks;

	@Unique private @Nullable SeamLayout cubism$layout;

	@Inject(method = "<init>", at = @At("TAIL"))
	private void cubism$copyNeighborFaces(ClientLevel level, BlockPos origin, long tick, int range, CallbackInfo ci) {
		SeamLayout layout = SeamLayout.of(level);
		this.cubism$layout = layout;
		if (layout == null) {
			return;
		}
		LongOpenHashSet neighbors = new LongOpenHashSet();
		layout.collectNeighborChunks(origin.getX(), origin.getY(), origin.getZ(), range, neighbors);
		for (LongIterator iterator = neighbors.iterator(); iterator.hasNext(); ) {
			ChunkPos pos = ChunkPos.unpack(iterator.nextLong());
			if (this.clonedLevelChunks.containsKey(pos)) {
				continue;
			}
			LevelChunk chunk = level.getChunkSource().getChunk(pos.x(), pos.z(), false);
			if (chunk != null) {
				this.clonedLevelChunks.put(pos, new ClonedLevelChunk(level, pos, chunk.getSections()));
			}
		}
	}

	@Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
	private void cubism$ownerState(BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
		BlockPos owner = this.cubism$layout == null ? null : SoundSeams.owner(this.cubism$layout, pos);
		if (owner != null && (!this.cubism$layout.inSpace(pos.getX(), pos.getZ()) || this.cubism$stored(pos).isAir())) {
			cir.setReturnValue(this.cubism$stored(owner));
		}
	}

	@Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
	private void cubism$ownerFluid(BlockPos pos, CallbackInfoReturnable<FluidState> cir) {
		BlockPos owner = this.cubism$layout == null ? null : SoundSeams.owner(this.cubism$layout, pos);
		if (owner != null && (!this.cubism$layout.inSpace(pos.getX(), pos.getZ()) || this.cubism$stored(pos).isAir())) {
			cir.setReturnValue(this.cubism$stored(owner).getFluidState());
		}
	}

	/** 存储坐标处被复制的方块，不查找所有者。 */
	@Unique
	private BlockState cubism$stored(BlockPos pos) {
		ClonedClientLevel self = (ClonedClientLevel) (Object) this;
		ClonedLevelChunk chunk = self.isOutsideBuildHeight(pos) ? null : this.clonedLevelChunks.get(ChunkPos.containing(pos));
		return chunk == null ? Blocks.VOID_AIR.defaultBlockState() : chunk.getBlockState(pos);
	}
}
