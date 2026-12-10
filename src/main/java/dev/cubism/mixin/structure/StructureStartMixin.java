package dev.cubism.mixin.structure;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.cube.SeamLayout;
import dev.cubism.debug.StructureAudit;
import net.minecraft.core.registries.Registries;
import dev.cubism.worldgen.structure.StartClip;
import dev.cubism.worldgen.structure.WholeRooms;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 结构起点在其起始面的平面上布局各部件。它只写入该面的正方形，
 * 越过棱的平面部分由折叠在下一个面上生成的起点副本写入（见
 * {@link dev.cubism.worldgen.structure.FoldedStarts}）。副本的裁剪范围随其一同保存。
 */
@Mixin(StructureStart.class)
public abstract class StructureStartMixin implements StartClip {
	private static final String CLIP_TAG = "CubeworldClip";
	private static final BoundingBox NOTHING = new BoundingBox(1 << 28, 0, 1 << 28, 1 << 28, 0, 1 << 28);

	@Shadow
	@Final
	private ChunkPos chunkPos;

	@Unique
	private @Nullable BoundingBox cubism$clip;

	@Override
	public @Nullable BoundingBox cubism$clip() {
		return this.cubism$clip;
	}

	@Override
	public void cubism$setClip(@Nullable BoundingBox clip) {
		this.cubism$clip = clip;
	}

	@WrapMethod(method = "placeInChunk")
	private void cubism$writeOnlyClip(
		WorldGenLevel level, StructureManager structureManager, ChunkGenerator generator, RandomSource random,
		BoundingBox chunkBB, ChunkPos chunkPos, Operation<Void> original
	) {
		SeamLayout layout = SeamLayout.of(level.getLevel());
		if (layout == null) {
			original.call(level, structureManager, generator, random, chunkBB, chunkPos);
			return;
		}
		BoundingBox clip = this.cubism$clip;
		if (clip == null) {
			int face = layout.faceIndexAt(this.chunkPos.getMiddleBlockX());
			int x = layout.offsetX(face);
			// 下界的洞穴位于其地面之上，在那里楔形延伸到面的正方形之外。在那里，
			// 结束结构的是楔形，而不是正方形。
			int half = layout.nether ? layout.radius + layout.openHeight : layout.radius;
			clip = new BoundingBox(x - half, chunkBB.minY(), -half, x + half, chunkBB.maxY(), half);
		}
		int minX = Math.max(chunkBB.minX(), clip.minX());
		int minZ = Math.max(chunkBB.minZ(), clip.minZ());
		int maxX = Math.min(chunkBB.maxX(), clip.maxX());
		int maxZ = Math.min(chunkBB.maxZ(), clip.maxZ());
		BoundingBox inside = minX > maxX || minZ > maxZ ? NOTHING : new BoundingBox(minX, chunkBB.minY(), minZ, maxX, chunkBB.maxY(), maxZ);
		if (!StructureAudit.ENABLED) {
			original.call(level, structureManager, generator, random, inside, chunkPos);
			return;
		}
		StructureAudit.clip(clip);
		try {
			original.call(level, structureManager, generator, random, inside, chunkPos);
		} finally {
			StructureAudit.clip(null);
		}
	}

	/** 地下结构的房间只由完整包含它的那个面绘制（见 {@link WholeRooms}）。 */
	@WrapOperation(
		method = "placeInChunk",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/structure/StructurePiece;postProcess(Lnet/minecraft/world/level/WorldGenLevel;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/util/RandomSource;Lnet/minecraft/world/level/levelgen/structure/BoundingBox;Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/core/BlockPos;)V")
	)
	private void cubism$wholeRooms(
		StructurePiece piece, WorldGenLevel level, StructureManager structureManager, ChunkGenerator generator, RandomSource random,
		BoundingBox chunkBB, ChunkPos chunkPos, BlockPos reference, Operation<Void> original
	) {
		SeamLayout layout = SeamLayout.of(level.getLevel());
		String audited = null;
		if (StructureAudit.ENABLED && layout != null) {
			audited = String.valueOf(level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getKey(((StructureStart) (Object) this).getStructure()));
			StructureAudit.visit(audited, piece, chunkPos);
		}
		if (layout != null && layout.hingeDepth(piece.getBoundingBox().getCenter().getY()) != 0 && WholeRooms.isRoom(piece)
			&& !WholeRooms.inWedge(layout, piece.getBoundingBox())) {
			if (audited != null) {
				StructureAudit.skipped(audited, piece);
			}
			return;
		}
		if (audited == null) {
			original.call(piece, level, structureManager, generator, random, chunkBB, chunkPos, reference);
			return;
		}
		StructureAudit.begin(audited, piece);
		try {
			original.call(piece, level, structureManager, generator, random, chunkBB, chunkPos, reference);
		} finally {
			StructureAudit.end();
		}
	}

	@ModifyReturnValue(method = "createTag", at = @At("RETURN"))
	private CompoundTag cubism$saveClip(CompoundTag tag) {
		BoundingBox clip = this.cubism$clip;
		if (clip != null) {
			tag.putIntArray(CLIP_TAG, new int[] {clip.minX(), clip.minY(), clip.minZ(), clip.maxX(), clip.maxY(), clip.maxZ()});
		}
		return tag;
	}

	@ModifyReturnValue(method = "loadStaticStart", at = @At("RETURN"))
	private static @Nullable StructureStart cubism$loadClip(
		@Nullable StructureStart start, StructurePieceSerializationContext context, CompoundTag tag, long seed
	) {
		if (start != null) {
			tag.getIntArray(CLIP_TAG).filter(box -> box.length == 6).ifPresent(box ->
				((StartClip) (Object) start).cubism$setClip(new BoundingBox(box[0], box[1], box[2], box[3], box[4], box[5])));
		}
		return start;
	}
}
