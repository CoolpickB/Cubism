package dev.cubism.client.mixin.navigation;

import dev.cubism.client.ClientConfig;
import dev.cubism.client.SeamClient;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Minecraft;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.components.debug.DebugEntryPosition;
import net.minecraft.client.gui.components.debug.DebugFact;
import net.minecraft.client.gui.components.debug.DebugGroup;
import net.minecraft.client.gui.components.debug.DebugGroups;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.function.Consumer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * On the cube the position lines show cube coordinates: 0 0 0 is the block at the center of the cube, and X, Y and Z
 * are the same axes on every face. The storage position follows on its own line when the client option showStorageLine is on.
 */
@Mixin(DebugEntryPosition.class)
public abstract class DebugEntryPositionMixin {
	@WrapOperation(method = "display", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/debug/DebugScreenDisplayer;addFactToGroup(Lnet/minecraft/client/gui/components/debug/DebugGroup;Ljava/lang/String;Ljava/util/function/Consumer;)V"))
	private void cubism$cubeCoordinates(
		DebugScreenDisplayer displayer, DebugGroup group, String name, Consumer<DebugFact> fact, Operation<Void> original
	) {
		SeamLayout layout = SeamClient.layout;
		Entity camera = Minecraft.getInstance().getCameraEntity();
		int face = layout == null || camera == null ? -1 : SeamInteraction.regionFace(layout, camera.getX(), camera.getZ());
		if (face < 0) {
			original.call(displayer, group, name, fact);
			return;
		}
		int[] m = layout.rotation(face);
		BlockPos feet = camera.blockPosition();
		switch (name) {
			case "XYZ" -> {
				// The center of the cube is the center of a block, so positions turn about it and floor to the block position.
				double x = camera.getX() - layout.offsetX(face) - 0.5;
				double y = camera.getY() - layout.centerY - 0.5;
				double z = camera.getZ() - 0.5;
				original.call(displayer, group, name, (Consumer<DebugFact>) line -> line
					.formattedValue("%.3f", m[0] * x + m[1] * y + m[2] * z + 0.5).text(" / ")
					.formattedValue("%.5f", m[3] * x + m[4] * y + m[5] * z + 0.5).text(" / ")
					.formattedValue("%.3f", m[6] * x + m[7] * y + m[8] * z + 0.5));
			}
			case "Block" -> {
				int[] block = new int[3];
				layout.toCube(face, feet.getX(), feet.getY(), feet.getZ(), block);
				original.call(displayer, group, name, (Consumer<DebugFact>) line -> line
					.value(block[0]).text(" ").value(block[1] - layout.centerY).text(" ").value(block[2]));
				if (ClientConfig.showStorageLine) {
					original.call(displayer, group, "Storage", (Consumer<DebugFact>) line -> line
						.formattedValue("%.3f / %.5f / %.3f", camera.getX(), camera.getY(), camera.getZ())
						.text(" (block ").value(feet.getX()).text(" ").value(feet.getY()).text(" ").value(feet.getZ()).text(")"));
				}
			}
			case "Facing" -> {
				Direction facing = camera.getDirection();
				Direction cubeFacing = Direction.getApproximateNearest(
					m[0] * facing.getStepX() + m[2] * facing.getStepZ(),
					m[3] * facing.getStepX() + m[5] * facing.getStepZ(),
					m[6] * facing.getStepX() + m[8] * facing.getStepZ()
				);
				original.call(displayer, group, name, (Consumer<DebugFact>) line -> line
					.value(cubeFacing.toString())
					.text(" (")
					.value("Towards " + (cubeFacing.getAxisDirection() == Direction.AxisDirection.POSITIVE ? "positive " : "negative ")
						+ cubeFacing.getAxis().getName().toUpperCase(Locale.ROOT))
					.text(") (")
					.formattedValue("%.1f", Mth.wrapDegrees(camera.getYRot()))
					.text(" / ")
					.formattedValue("%.1f", Mth.wrapDegrees(camera.getXRot()))
					.text(")"));
			}
			default -> original.call(displayer, group, name, fact);
		}
	}

	@org.spongepowered.asm.mixin.Unique private static long cubism$holesTime;
	@org.spongepowered.asm.mixin.Unique private static String @Nullable [] cubism$holesLines;

	@Inject(method = "display", at = @At("TAIL"))
	private void cubism$showCubeFace(
		DebugScreenDisplayer displayer, @Nullable Level level, @Nullable LevelChunk clientChunk, @Nullable LevelChunk serverChunk, CallbackInfo ci
	) {
		SeamLayout layout = SeamClient.layout;
		Entity camera = Minecraft.getInstance().getCameraEntity();
		if (layout == null || camera == null) {
			return;
		}
		int face = SeamInteraction.regionFace(layout, camera.getX(), camera.getZ());
		// Past the diagonal of its region, as under Steadfast, the camera is over the face that owns its position.
		int owner = face < 0 ? -1 : layout.crossingFace(camera.getX(), camera.getY(), camera.getZ(), 0.0);
		face = owner < 0 ? face : owner;
		String faceName = face < 0 ? "none" : face == SeamLayout.SPACE ? "space" : SeamLayout.FACES[face].name();
		displayer.addFactToGroup(DebugGroups.POSITION, "Cube face", fact -> fact.value(faceName));
		// In single player the level here is the one of the server, which holds other chunks than the client.
		if (ClientConfig.showStorageLine && Minecraft.getInstance().level instanceof net.minecraft.client.multiplayer.ClientLevel clientLevel) {
			// Both lines walk every chunk near the camera: each frame, that was 13% of the render thread (#19).
			long now = net.minecraft.util.Util.getMillis();
			if (now - cubism$holesTime >= 500 || cubism$holesLines == null) {
				cubism$holesTime = now;
				cubism$holesLines = new String[] {cubism$holes(layout, clientLevel, camera), cubism$seamHoles(layout, clientLevel, camera)};
			}
			displayer.addToGroup(DebugGroups.POSITION, cubism$holesLines[0]);
			displayer.addToGroup(DebugGroups.POSITION, cubism$holesLines[1]);
		}
	}

	/**
	 * The chunks inside the view distance of the camera that the client lacks, and with Sodium those it has but does not
	 * draw, nearest first. The outer ring is left out: its own outer neighbors are never sent, so Sodium never draws it.
	 */
	@org.spongepowered.asm.mixin.Unique
	private static String cubism$holes(SeamLayout layout, net.minecraft.client.multiplayer.ClientLevel level, Entity camera) {
		int cx = camera.getBlockX() >> 4;
		int cz = camera.getBlockZ() >> 4;
		StringBuilder missing = new StringBuilder();
		StringBuilder waiting = new StringBuilder();
		int missingCount = 0;
		int waitingCount = 0;
		for (int ring = 0; ring < SeamClient.serverViewRadius; ring++) {
			for (int x = cx - ring; x <= cx + ring; x++) {
				for (int z = cz - ring; z <= cz + ring; z++) {
					if (Math.max(Math.abs(x - cx), Math.abs(z - cz)) != ring || !layout.inRegion(x * 16 + 8, z * 16 + 8)) {
						continue;
					}
					if (level.getChunkSource().getChunk(x, z, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false) == null) {
						if (missingCount++ < 4) {
							missing.append(' ').append(x).append(',').append(z);
						}
					} else if (SeamClient.SODIUM && !dev.cubism.client.compat.sodium.SodiumLink.isReady(level, x, z)) {
						if (waitingCount++ < 4) {
							waiting.append(' ').append(x).append(',').append(z).append(cubism$neighborsLoaded(layout, level, x, z) ? "*" : "");
						}
					}
				}
			}
		}
		return "Chunks missing: " + missingCount + missing + " | not drawn: " + waitingCount + waiting;
	}

	/**
	 * True when the client has a chunk and all its neighbors in their regions, so Sodium lacks only a flag for one of
	 * them. Shown as * after a chunk that is not drawn: then the data arrived, and Sodium lost track of it.
	 */
	@org.spongepowered.asm.mixin.Unique
	private static boolean cubism$neighborsLoaded(SeamLayout layout, net.minecraft.client.multiplayer.ClientLevel level, int chunkX, int chunkZ) {
		for (int x = chunkX - 1; x <= chunkX + 1; x++) {
			for (int z = chunkZ - 1; z <= chunkZ + 1; z++) {
				if (layout.inRegion(x * 16 + 8, z * 16 + 8)
					&& level.getChunkSource().getChunk(x, z, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false) == null) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * The same for the whole set of neighbor-face chunks that the server sends, out to the full view distance. Each
	 * chunk shows as the face it is on and its distance from the camera in chunks, so a gap far off can be placed.
	 */
	@org.spongepowered.asm.mixin.Unique
	private static String cubism$seamHoles(SeamLayout layout, net.minecraft.client.multiplayer.ClientLevel level, Entity camera) {
		it.unimi.dsi.fastutil.longs.LongOpenHashSet chunks = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
		// The server sends one chunk past the view distance, see ChunkMapMixin.
		layout.collectNeighborChunks(camera.getBlockX(), camera.getBlockY(), camera.getBlockZ(), SeamClient.serverViewRadius + 1, chunks);
		int cameraFace = layout.regionOfX(camera.getBlockX());
		int[] missing = new int[SeamLayout.SPACE + 1];
		int[] waiting = new int[SeamLayout.SPACE + 1];
		int[] far = new int[SeamLayout.SPACE + 1];
		int[] nearDistance = new int[SeamLayout.SPACE + 1];
		java.util.Arrays.fill(nearDistance, Integer.MAX_VALUE);
		String[] near = new String[SeamLayout.SPACE + 1];
		int[] cube = new int[3];
		int[] seen = new int[3];
		layout.toCube(cameraFace, camera.getBlockX(), camera.getBlockY(), camera.getBlockZ(), cube);
		for (long packed : chunks) {
			int x = net.minecraft.world.level.ChunkPos.getX(packed);
			int z = net.minecraft.world.level.ChunkPos.getZ(packed);
			int face = layout.regionOfX(x * 16 + 8);
			if (face == cameraFace) {
				continue;
			}
			boolean absent = level.getChunkSource().getChunk(x, z, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false) == null;
			boolean notReady = !absent && SeamClient.SODIUM && !dev.cubism.client.compat.sodium.SodiumLink.isReady(level, x, z);
			if (absent || notReady) {
				layout.toStorage(face, cube[0], cube[1], cube[2], seen);
				int distance = (int) Math.sqrt(Math.pow((x * 16 + 8 - seen[0]) / 16.0, 2) + Math.pow((z * 16 + 8 - seen[2]) / 16.0, 2));
				// The outer ring is never drawn, see cubism$holes.
				if (distance >= SeamClient.serverViewRadius) {
					continue;
				}
				(absent ? missing : waiting)[face]++;
				far[face] = Math.max(far[face], distance);
				if (distance < nearDistance[face]) {
					nearDistance[face] = distance;
					near[face] = x + "," + z + (absent ? "" : cubism$neighborsLoaded(layout, level, x, z) ? "*" : "");
				}
			}
		}
		StringBuilder line = new StringBuilder("Seam chunks ").append(chunks.size()).append(':');
		for (int face = 0; face <= SeamLayout.SPACE; face++) {
			if (missing[face] + waiting[face] > 0) {
				line.append(' ').append(face == SeamLayout.SPACE ? "SPACE" : SeamLayout.FACES[face].name()).append(" missing ").append(missing[face])
					.append(" not drawn ").append(waiting[face]).append(" (").append(nearDistance[face]).append(" to ").append(far[face])
					.append(", nearest ").append(near[face]).append(')');
			}
		}
		return line.toString();
	}
}
