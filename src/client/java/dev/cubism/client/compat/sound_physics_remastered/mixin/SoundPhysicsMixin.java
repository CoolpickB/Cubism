package dev.cubism.client.compat.sound_physics_remastered.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.sonicether.soundphysics.SoundPhysics;
import dev.cubism.client.SeamClient;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

/**
 * 当声音移动时，Sound Physics 会从其实例的存储位置重新追踪该声音，而语音
 * 来自说话者的存储位置。另一个面区域的声音会在该区域从相机看去所显示的位置被追踪，
 * 声音引擎也在那里播放它。位于相机所在区域中的位置保持不变。
 */
@Mixin(value = SoundPhysics.class, remap = false)
public abstract class SoundPhysicsMixin {
	@WrapMethod(method = "processSound(IDDDLnet/minecraft/sounds/SoundSource;Lnet/minecraft/resources/Identifier;F)Lnet/minecraft/world/phys/Vec3;")
	private static Vec3 cubism$traceWhereHeard(
		int source, double x, double y, double z, SoundSource category, Identifier sound, float directGainScale, Operation<Vec3> original
	) {
		int[] m = SeamClient.motionToCamera(x, z);
		if (m != null) {
			Vec3 heard = SeamInteraction.move(m, new Vec3(x, y, z));
			x = heard.x;
			y = heard.y;
			z = heard.z;
		}
		return original.call(source, x, y, z, category, sound, directGainScale);
	}
}
