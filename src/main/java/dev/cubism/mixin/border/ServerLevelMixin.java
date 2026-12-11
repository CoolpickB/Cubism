package dev.cubism.mixin.border;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cubism.border.SurfaceBorder;
import dev.cubism.cube.SeamLayout;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.border.WorldBorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The border of a server level is saved data that the level loads on first use, so it learns its cube from the getter. */
@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin {
	@ModifyReturnValue(method = "getWorldBorder", at = @At("RETURN"))
	private WorldBorder cubism$linkBorder(WorldBorder border) {
		((SurfaceBorder.Holder) border).cubism$setLayout(SeamLayout.of((ServerLevel) (Object) this));
		return border;
	}
}
