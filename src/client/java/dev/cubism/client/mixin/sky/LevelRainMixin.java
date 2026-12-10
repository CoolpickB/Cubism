package dev.cubism.client.mixin.sky;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cubism.client.render.CubeSky;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 当相机位于平流层之上时，天气在其下方。在客户端，雨会在那里淡出，因此太阳、月亮和星星、
 * 天空颜色、雾、雨柱以及声音会一起回到晴朗天气。原版的雷暴等级是降雨等级的一部分，因此它也会淡出。
 * 集成服务端共享这个类。
 */
@Mixin(Level.class)
public abstract class LevelRainMixin {
	@ModifyReturnValue(method = "getRainLevel", at = @At("RETURN"))
	private float cubism$clearOverAir(float rain) {
		if (rain <= 0.0F || !((Level) (Object) this).isClientSide() || !CubeSky.active()) {
			return rain;
		}
		return rain * (1.0F - CubeSky.fogClear());
	}
}
