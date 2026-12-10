package dev.cubism.client.compat.voicechat.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.cubism.client.SeamClient;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 另一个面区域的语音在该区域从相机看去所显示的位置播放，就像原版声音在
 * SoundEngineMixin 中那样。存储位置远在数百个方块之外，这会导致语音无声或来自错误的方向。
 */
@Mixin(targets = "de.maxhenkel.voicechat.voice.client.AudioChannel", remap = false)
public abstract class AudioChannelMixin {
	@ModifyExpressionValue(method = "writeToSpeaker", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getEyePosition()Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 cubism$speaker(Vec3 position) {
		return cubism$heardAt(position);
	}

	@ModifyExpressionValue(method = "writeToSpeaker", at = @At(value = "INVOKE", target = "Lde/maxhenkel/voicechat/voice/common/LocationSoundPacket;getLocation()Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 cubism$location(Vec3 position) {
		return cubism$heardAt(position);
	}

	@Unique
	private static Vec3 cubism$heardAt(Vec3 position) {
		int[] m = SeamClient.motionToCamera(position.x, position.z);
		return m == null ? position : SeamInteraction.move(m, position);
	}
}
