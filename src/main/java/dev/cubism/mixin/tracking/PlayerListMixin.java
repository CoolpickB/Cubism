package dev.cubism.mixin.tracking;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.debug.LoadTrace;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 声音、方块事件和 level 事件会到达范围内的玩家。玩家能跨接缝看到，因此范围检查
 * 使用移入事件所在区域后的玩家位置。数据包保留存储的位置，由客户端将其移到
 * 显示的位置。
 */
@Mixin(PlayerList.class)
public abstract class PlayerListMixin {
	@Inject(method = "placeNewPlayer", at = @At("TAIL"))
	private void cubism$traceJoin(CallbackInfo ci, @Local(argsOnly = true) ServerPlayer player) {
		LoadTrace.event("server: player joined at " + player.blockPosition());
	}

	@WrapOperation(method = "broadcast", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;getX()D"))
	private double cubism$listenerX(ServerPlayer player, Operation<Double> original, @Local(argsOnly = true, ordinal = 0) double x, @Local(argsOnly = true, ordinal = 2) double z) {
		return cubism$listener(player, x, z).x;
	}

	@WrapOperation(method = "broadcast", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;getY()D"))
	private double cubism$listenerY(ServerPlayer player, Operation<Double> original, @Local(argsOnly = true, ordinal = 0) double x, @Local(argsOnly = true, ordinal = 2) double z) {
		return cubism$listener(player, x, z).y;
	}

	@WrapOperation(method = "broadcast", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;getZ()D"))
	private double cubism$listenerZ(ServerPlayer player, Operation<Double> original, @Local(argsOnly = true, ordinal = 0) double x, @Local(argsOnly = true, ordinal = 2) double z) {
		return cubism$listener(player, x, z).z;
	}

	@Unique
	private static Vec3 cubism$listener(ServerPlayer player, double x, double z) {
		SeamLayout layout = SeamLayout.of(player.level());
		return layout == null ? player.position() : SeamInteraction.intoRegionOf(layout, player.position(), x, z);
	}
}
