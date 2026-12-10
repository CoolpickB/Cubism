package dev.cubism.fabric.compat.chunky.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cubism.compat.chunky.CubeBorder;
import dev.cubism.cube.SeamLayout;
import net.minecraft.server.level.ServerLevel;
import org.popcraft.chunky.platform.Border;
import org.popcraft.chunky.platform.FabricWorld;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** The border of a cube level is the whole cube, so {@code /chunky worldborder} selects every face. */
@Mixin(value = FabricWorld.class, remap = false)
public abstract class FabricWorldMixin {
	@Shadow
	@Final
	private ServerLevel world;

	@ModifyReturnValue(method = "getWorldBorder", at = @At("RETURN"))
	private Border cubism$cubeBorder(Border border) {
		SeamLayout layout = SeamLayout.of(this.world);
		return layout == null ? border : new CubeBorder(layout);
	}
}
