package dev.cubism.compat.voicechat.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Simple Voice Chat 让说话者范围内的玩家听到声音。另一个面上的玩家存储在数百个方块之外，因此范围检查使用移动到
 * 说话者区域中的听者，与原版声音的做法相同。
 */
@Mixin(targets = "de.maxhenkel.voicechat.voice.server.ServerPlayerManager", remap = false)
public abstract class ServerPlayerManagerMixin {
	@ModifyExpressionValue(method = "getPlayersInRangeInternal", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;position()Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 cubism$listener(Vec3 listener, @Local(argsOnly = true) ServerLevel level, @Local(argsOnly = true) Vec3 speaker) {
		return cubism$intoRegion(listener, level, speaker);
	}

	@ModifyExpressionValue(method = "getPlayersInRangeDirect", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;position()Lnet/minecraft/world/phys/Vec3;"))
	private static Vec3 cubism$listenerDirect(Vec3 listener, @Local(argsOnly = true) ServerLevel level, @Local(argsOnly = true) Vec3 speaker) {
		return cubism$intoRegion(listener, level, speaker);
	}

	@Unique
	private static Vec3 cubism$intoRegion(Vec3 listener, ServerLevel level, Vec3 speaker) {
		SeamLayout layout = SeamLayout.of(level);
		return layout == null ? listener : SeamInteraction.intoRegionOf(layout, listener, speaker.x, speaker.z);
	}
}
