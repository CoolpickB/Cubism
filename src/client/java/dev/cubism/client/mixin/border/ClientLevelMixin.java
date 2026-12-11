package dev.cubism.client.mixin.border;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cubism.border.SurfaceBorder;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.border.WorldBorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The client learns the cube of a level from the server after it makes the level, so the border reads it at each use. */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
	@ModifyReturnValue(method = "getWorldBorder", at = @At("RETURN"))
	private WorldBorder cubism$linkBorder(WorldBorder border) {
		((SurfaceBorder.Holder) border).cubism$setLayout(SeamLayout.of((ClientLevel) (Object) this));
		return border;
	}
}
