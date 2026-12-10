package dev.cubism.client.mixin.world;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.client.SeamClient;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 其他面区域的声音在该区域从相机看去的显示位置播放。存储位置在数百个方块之外，听不到。
 * 会移动的声音（例如矿车）每刻都会重新移动。
 */
@Mixin(SoundEngine.class)
public abstract class SoundEngineMixin {
	@Shadow @Final private Map<SoundInstance, ChannelAccess.ChannelHandle> instanceToChannel;
	@Unique private int cubism$cameraFace = -1;

	@ModifyExpressionValue(method = "play", at = @At(value = "NEW", target = "(DDD)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 cubism$playAcrossSeam(Vec3 position, @Local(argsOnly = true) SoundInstance instance) {
		return cubism$heardAt(position, instance);
	}

	@ModifyExpressionValue(method = "tickInGameSound", at = @At(value = "NEW", target = "(DDD)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 cubism$tickAcrossSeam(Vec3 position, @Local TickableSoundInstance instance) {
		return cubism$heardAt(position, instance);
	}

	/**
	 * 不执行刻的声音（例如唱片机）在开始时只放置一次。当相机跨入另一个面区域时，
	 * 旧的放置位置在数百个方块之外，因此每个声音都会重新放置。
	 */
	@Inject(method = "updateSource", at = @At("TAIL"))
	private void cubism$replaceOnCrossing(Camera camera, CallbackInfo ci) {
		SeamLayout layout = SeamClient.layout;
		int face = layout == null || !camera.isInitialized() ? -1 : layout.regionOfX(Mth.floor(camera.position().x));
		if (face == this.cubism$cameraFace) {
			return;
		}
		this.cubism$cameraFace = face;
		this.instanceToChannel.forEach((instance, handle) -> {
			Vec3 position = cubism$heardAt(new Vec3(instance.getX(), instance.getY(), instance.getZ()), instance);
			handle.execute(channel -> channel.setSelfPosition(position));
		});
	}

	@Unique
	private static Vec3 cubism$heardAt(Vec3 position, SoundInstance instance) {
		// 相对声音相对于听者放置，而不是在某个区域中。
		int[] m = instance.isRelative() ? null : SeamClient.motionToCamera(position.x, position.z);
		return m == null ? position : SeamInteraction.move(m, position);
	}
}
