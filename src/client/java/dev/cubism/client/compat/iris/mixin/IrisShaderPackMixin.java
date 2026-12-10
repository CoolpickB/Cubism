package dev.cubism.client.compat.iris.mixin;

import dev.cubism.client.render.PlanetView;
import java.nio.file.Path;
import net.irisshaders.iris.shaderpack.ShaderPack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在光影包的每个程序中将行星的柱绑定为 {@code cubism_planetTex}。Iris 每次绑定某个命名空间的纹理时
 * 都会重新查找它，因此 PlanetView 注册的纹理即使在光影包加载之后才出现也能生效。
 */
@Mixin(value = ShaderPack.class, remap = false)
public abstract class IrisShaderPackMixin {
	@Inject(method = "readProperties", at = @At("RETURN"), cancellable = true)
	private static void cubism$planetTexture(Path root, String name, CallbackInfoReturnable<String> cir) {
		String properties = cir.getReturnValue();
		if (properties != null && name.equals("shaders.properties")) {
			cir.setReturnValue(properties + "\ncustomTexture.cubism_planetTex=" + PlanetView.TEXTURE + "\n");
		}
	}
}
