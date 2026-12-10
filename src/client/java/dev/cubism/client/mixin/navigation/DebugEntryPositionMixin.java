package dev.cubism.client.mixin.navigation;

import dev.cubism.client.ClientConfig;
import dev.cubism.client.SeamClient;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.debug.DebugEntryPosition;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在立方体上，位置行显示立方体坐标：0 0 0 为立方体中心的方块，X、Y、Z 在每个面上都是相同的轴。
 * 当客户端选项 showStorageLine 开启时，存储坐标单独显示在下一行。
 */
@Mixin(DebugEntryPosition.class)
public abstract class DebugEntryPositionMixin {
	@ModifyArg(method = "display", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/debug/DebugScreenDisplayer;addToGroup(Lnet/minecraft/resources/Identifier;Ljava/util/Collection;)V"), index = 1)
	private Collection<String> cubism$cubeCoordinates(Collection<String> lines) {
		SeamLayout layout = SeamClient.layout;
		Entity camera = Minecraft.getInstance().getCameraEntity();
		if (layout == null || camera == null) {
			return lines;
		}
		int face = SeamInteraction.regionFace(layout, camera.getX(), camera.getZ());
		if (face < 0) {
			return lines;
		}
		int[] m = layout.rotation(face);
		// 立方体的中心是一个方块的中心，因此位置绕它旋转，并向下取整到方块位置。
		double x = camera.getX() - layout.offsetX(face) - 0.5;
		double y = camera.getY() - layout.centerY - 0.5;
		double z = camera.getZ() - 0.5;
		BlockPos feet = camera.blockPosition();
		int[] block = new int[3];
		layout.toCube(face, feet.getX(), feet.getY(), feet.getZ(), block);
		Direction facing = camera.getDirection();
		Direction cubeFacing = Direction.getApproximateNearest(
			m[0] * facing.getStepX() + m[2] * facing.getStepZ(),
			m[3] * facing.getStepX() + m[5] * facing.getStepZ(),
			m[6] * facing.getStepX() + m[8] * facing.getStepZ()
		);
		List<String> replaced = new ArrayList<>(lines);
		replaced.set(0, String.format(Locale.ROOT, "XYZ: %.3f / %.5f / %.3f",
			m[0] * x + m[1] * y + m[2] * z + 0.5, m[3] * x + m[4] * y + m[5] * z + 0.5, m[6] * x + m[7] * y + m[8] * z + 0.5));
		replaced.set(1, String.format(Locale.ROOT, "Block: %d %d %d", block[0], block[1] - layout.centerY, block[2]));
		replaced.set(3, String.format(Locale.ROOT, "Facing: %s (Towards %s %s) (%.1f / %.1f)", cubeFacing,
			cubeFacing.getAxisDirection() == Direction.AxisDirection.POSITIVE ? "positive" : "negative",
			cubeFacing.getAxis().getName().toUpperCase(Locale.ROOT), Mth.wrapDegrees(camera.getYRot()), Mth.wrapDegrees(camera.getXRot())));
		if (ClientConfig.showStorageLine) {
			replaced.add(2, String.format(Locale.ROOT, "Storage: %.3f / %.5f / %.3f (block %d %d %d)",
				camera.getX(), camera.getY(), camera.getZ(), feet.getX(), feet.getY(), feet.getZ()));
		}
		return replaced;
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
		// 越过其区域的对角线后（如在 Steadfast 下），镜头位于拥有其位置的面上方。
		int owner = face < 0 ? -1 : layout.crossingFace(camera.getX(), camera.getY(), camera.getZ(), 0.0);
		face = owner < 0 ? face : owner;
		displayer.addToGroup(DebugEntryPosition.GROUP, "Cube face: " + (face < 0 ? "none" : face == SeamLayout.SPACE ? "space" : SeamLayout.FACES[face].name()));
		// 在单人游戏中，这里的世界是服务器的世界，它持有的区块与客户端不同。
		if (ClientConfig.showStorageLine && Minecraft.getInstance().level instanceof net.minecraft.client.multiplayer.ClientLevel clientLevel) {
			// 两行都会遍历镜头附近的每个区块：每帧要占渲染线程的 13%（#19）。
			long now = net.minecraft.util.Util.getMillis();
			if (now - cubism$holesTime >= 500 || cubism$holesLines == null) {
				cubism$holesTime = now;
				cubism$holesLines = new String[] {cubism$holes(layout, clientLevel, camera), cubism$seamHoles(layout, clientLevel, camera)};
			}
			displayer.addToGroup(DebugEntryPosition.GROUP, cubism$holesLines[0]);
			displayer.addToGroup(DebugEntryPosition.GROUP, cubism$holesLines[1]);
		}
	}

	/**
	 * 镜头视距内客户端缺少的区块，以及使用 Sodium 时客户端已有但未绘制的区块，由近到远排列。最外圈被排除：
	 * 它自身的外侧邻居从不会被发送，因此 Sodium 从不绘制它。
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
	 * 当客户端拥有某区块及其区域中所有邻居区块时为真，此时 Sodium 只是缺少其中某个的标志。显示为未绘制区块后的 *：
	 * 此时数据已经到达，是 Sodium 丢失了对它的跟踪。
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
	 * 对服务器发送的全部相邻面区块做同样的处理，一直到完整视距。每个区块显示为其所在的面及其与镜头的距离（以区块计），
	 * 以便定位远处的空缺。
	 */
	@org.spongepowered.asm.mixin.Unique
	private static String cubism$seamHoles(SeamLayout layout, net.minecraft.client.multiplayer.ClientLevel level, Entity camera) {
		it.unimi.dsi.fastutil.longs.LongOpenHashSet chunks = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
		// 服务器会多发送视距之外的一个区块，参见 ChunkMapMixin。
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
				// 最外圈从不绘制，参见 cubism$holes。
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
