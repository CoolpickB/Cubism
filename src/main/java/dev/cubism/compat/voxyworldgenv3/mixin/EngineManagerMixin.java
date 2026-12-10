package dev.cubism.compat.voxyworldgenv3.mixin;

import com.ethan.voxyworldgenv3.config.EngineMode;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.cubism.compat.voxyworldgenv3.CubeScan;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 在立方体世界中，Voxygen 使用其票据引擎，它通过服务端加载区块：预生成的立方体从存档中读取，而默认的管线引擎
 * 会重新生成每个区块。在太空中，它围绕玩家下方的面扫描，而不是围绕玩家存储位置所在的空白空间。
 */
@Mixin(targets = "com.ethan.voxyworldgenv3.engine.EngineManager", remap = false)
public abstract class EngineManagerMixin {
	@Redirect(method = "collectTargets", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;chunkPosition()Lnet/minecraft/world/level/ChunkPos;"))
	private ChunkPos cubism$scanCenter(ServerPlayer player) {
		return CubeScan.center(player);
	}

	@ModifyExpressionValue(method = {"needsRebuild", "buildEngine"}, at = @At(value = "FIELD", target = "Lcom/ethan/voxyworldgenv3/config/ConfigData;engine:Lcom/ethan/voxyworldgenv3/config/EngineMode;"))
	private EngineMode cubism$ticketsInCube(EngineMode mode) {
		return CubeScan.cubeServer() ? EngineMode.TICKET : mode;
	}
}
