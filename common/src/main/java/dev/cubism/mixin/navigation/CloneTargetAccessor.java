package dev.cubism.mixin.navigation;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The corner or destination of a clone, which vanilla keeps in a record that only its own package sees. */
@Mixin(targets = "net.minecraft.server.commands.CloneCommands$DimensionAndPosition")
public interface CloneTargetAccessor {
	@Accessor("dimension")
	ServerLevel cubism$dimension();

	@Accessor("position")
	BlockPos cubism$position();
}
