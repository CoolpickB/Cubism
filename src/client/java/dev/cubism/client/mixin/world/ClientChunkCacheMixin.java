package dev.cubism.client.mixin.world;

import dev.cubism.client.debug.LoadTraceClient;
import dev.cubism.client.SeamChunkCacheAccess;
import dev.cubism.client.SeamChunkStorageAccess;
import dev.cubism.client.SeamClient;
import dev.cubism.client.render.SeamRenderer;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.invoke.MethodHandles;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 保留服务端跨接缝发送的相邻面区块。它们位于原版所存储的玩家周围正方形之外，
 * 因此原版会忽略它们。
 */
@Mixin(ClientChunkCache.class)
public abstract class ClientChunkCacheMixin implements SeamChunkCacheAccess {
	@Shadow @Final ClientLevel level;

	// 区段编译工作线程会在客户端线程添加和移除区块的同时读取区块。以 cubism$key 为键。
	@Unique private final Map<Long, LevelChunk> seamChunks = new ConcurrentHashMap<>();
	// 私有原版存储范围的副本：其中心，以及来自 calculateStorageRange 的半径。
	@Unique private volatile int centerX;
	@Unique private volatile int centerZ;
	@Unique private volatile int storageRadius;

	/**
	 * 打包区块位置的映射键。打包位置的 Long.hashCode 为 x ^ z：64 乘 64 范围内的区块
	 * 共享 64 个哈希值。映射桶会变成树，并且每次查找都使用了反射（#19）。该混合是双射的。
	 */
	@Unique
	private static Long cubism$key(long pos) {
		return it.unimi.dsi.fastutil.HashCommon.mix(pos);
	}

	@Override
	public java.util.Collection<LevelChunk> cubism$seamChunks() {
		return this.seamChunks.values();
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void cubism$initRange(ClientLevel level, int serverChunkRadius, CallbackInfo ci) {
		this.storageRadius = Math.max(2, serverChunkRadius) + 3;
		SeamClient.serverViewRadius = serverChunkRadius;
	}

	/**
	 * 原版为新半径创建新存储，并只复制其内部的区块。其余区块在没有卸载的情况下丢失，因此 Sodium
	 * 仍将其视为已绘制，而每个区块只发送一次的服务端也不会再次发送它们：一条地形带会一直为空，
	 * 直到玩家走得很远。它们会先移到接缝存储中。
	 */
	@Inject(method = "updateViewRadius", at = @At("HEAD"))
	private void cubism$keepChunksOnResize(int viewRange, CallbackInfo ci) {
		this.storageRadius = Math.max(2, viewRange) + 3;
		SeamClient.serverViewRadius = viewRange;
		this.cubism$moveToSeamStore();
	}

	/** 更大的正方形会纳入接缝区块，查找现在会在原版存储中寻找它们。 */
	@Inject(method = "updateViewRadius", at = @At("TAIL"))
	private void cubism$takeSeamChunksOnResize(int viewRange, CallbackInfo ci) {
		this.cubism$moveToVanillaStore();
	}

	/**
	 * 当中心移动时（例如传送或步行穿过区域时），在两个存储之间移动区块。服务端每个区块只发送一次，
	 * 因此留在错误存储中的区块会丢失，直到再次被发送。
	 */
	@Inject(method = "updateViewCenter", at = @At("HEAD"))
	private void cubism$moveChunksOnRecenter(int x, int z, CallbackInfo ci) {
		this.centerX = x;
		this.centerZ = z;
		SeamClient.viewCenterX = x;
		SeamClient.viewCenterZ = z;
		this.cubism$moveToSeamStore();
		this.cubism$moveToVanillaStore();
	}

	@Unique
	private void cubism$moveToSeamStore() {
		if (SeamClient.layout == null) {
			return;
		}
		SeamChunkStorageAccess access = this.cubism$storage();
		for (int index = 0; index < access.cubism$slotCount(); index++) {
			LevelChunk chunk = access.cubism$detachIfSeam(index, this.centerX, this.centerZ, this.storageRadius);
			if (chunk != null) {
				LoadTraceClient.count("chunk.toSeam");
				this.seamChunks.put(cubism$key(chunk.getPos().pack()), chunk);
				SeamRenderer.onChunkMovedToSeam(chunk.getPos());
				SeamRenderer.onChunkLoaded(chunk.getPos());
			}
		}
	}

	@Unique
	private void cubism$moveToVanillaStore() {
		if (SeamClient.layout == null) {
			return;
		}
		SeamChunkStorageAccess access = this.cubism$storage();
		var iterator = this.seamChunks.values().iterator();
		while (iterator.hasNext()) {
			LevelChunk chunk = iterator.next();
			ChunkPos pos = chunk.getPos();
			if (!this.cubism$isSeamChunk(pos.x(), pos.z())) {
				iterator.remove();
				LoadTraceClient.count("chunk.toVanilla");
				SeamRenderer.onChunkMovedToVanilla(pos);
				access.cubism$attach(chunk);
				this.level.onChunkLoaded(pos);
			}
		}
	}

	/**
	 * 存储类是私有的，因此 shadow 和 MixinExtras 处理器都无法指明其类型。这段代码在合并后
	 * 运行于 ClientChunkCache 中，因此其 lookup 拥有私有访问权限。
	 */
	@Unique
	private SeamChunkStorageAccess cubism$storage() {
		try {
			Class<?> type = Class.forName("net.minecraft.client.multiplayer.ClientChunkCache$Storage");
			return (SeamChunkStorageAccess) MethodHandles.lookup().findGetter(ClientChunkCache.class, "storage", type).invoke((ClientChunkCache) (Object) this);
		} catch (Throwable e) {
			throw new IllegalStateException("Could not read the client chunk storage", e);
		}
	}

	@Unique
	private boolean cubism$isSeamChunk(int chunkX, int chunkZ) {
		return SeamClient.isSeamChunk(chunkX, chunkZ, this.centerX, this.centerZ, this.storageRadius);
	}

	@Inject(method = "replaceWithPacketData", at = @At("HEAD"), cancellable = true)
	private void cubism$storeSeamChunk(int chunkX, int chunkZ, ClientboundLevelChunkPacketData data, CallbackInfoReturnable<LevelChunk> cir) {
		if (!this.cubism$isSeamChunk(chunkX, chunkZ)) {
			return;
		}
		ChunkPos pos = new ChunkPos(chunkX, chunkZ);
		LoadTraceClient.count("packet.seamStore");
		LevelChunk chunk = this.seamChunks.get(cubism$key(pos.pack()));
		if (chunk == null) {
			chunk = new LevelChunk(this.level, pos);
			this.seamChunks.put(cubism$key(pos.pack()), chunk);
		}
		chunk.replaceWithPacketData(chunkX, chunkZ, data);
		this.level.onChunkLoaded(pos);
		if (SeamClient.SODIUM) {
			dev.cubism.client.compat.sodium.SodiumLink.blockData(this.level, chunkX, chunkZ);
		}
		SeamRenderer.onChunkLoaded(pos);
		SeamRenderer.markAcrossSeamsDirty(pos);
		cir.setReturnValue(chunk);
	}

	@Inject(method = "replaceWithPacketData", at = @At("RETURN"))
	private void cubism$remeshAcrossSeams(int chunkX, int chunkZ, ClientboundLevelChunkPacketData data, CallbackInfoReturnable<LevelChunk> cir) {
		SeamRenderer.markAcrossSeamsDirty(new ChunkPos(chunkX, chunkZ));
	}

	@Inject(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/LevelChunk;", at = @At("HEAD"), cancellable = true)
	private void cubism$getSeamChunk(int chunkX, int chunkZ, ChunkStatus status, boolean loadOrGenerate, CallbackInfoReturnable<LevelChunk> cir) {
		// 不先判断 seamChunks.isEmpty()：在 ConcurrentHashMap 上它会对计数器求和，开销比这个测试本身更大。
		if (this.cubism$isSeamChunk(chunkX, chunkZ)) {
			LevelChunk chunk = this.seamChunks.get(cubism$key(ChunkPos.pack(chunkX, chunkZ)));
			if (chunk != null) {
				cir.setReturnValue(chunk);
			}
		}
	}

	@Inject(method = "drop", at = @At("HEAD"))
	private void cubism$dropSeamChunk(ChunkPos pos, CallbackInfo ci) {
		LevelChunk chunk = this.seamChunks.remove(cubism$key(pos.pack()));
		LoadTraceClient.count(chunk != null ? "drop.seamStore" : "drop.vanillaStore");
		if (chunk != null) {
			this.level.unload(chunk);
			SeamRenderer.onChunkUnloaded(pos);
		}
	}
}
