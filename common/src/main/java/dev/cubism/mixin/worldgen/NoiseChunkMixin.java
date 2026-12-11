package dev.cubism.mixin.worldgen;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.cubism.worldgen.ChunkAquifer;
import java.util.function.UnaryOperator;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(NoiseChunk.class)
public abstract class NoiseChunkMixin {
	@ModifyExpressionValue(
		method = "<init>",
		at = {
			@At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/Aquifer$Config;create"),
			@At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/Aquifer;createDisabled")
		}
	)
	private Aquifer cubism$cubeAquifer(Aquifer aquifer) {
		UnaryOperator<Aquifer> wrap = ChunkAquifer.WRAP.get();
		return wrap == null ? aquifer : wrap.apply(aquifer);
	}
}
