package dev.cubism.mixin.block;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.seam.SeamContact;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.GrassBlock;
import net.minecraft.world.level.block.MushroomBlock;
import net.minecraft.world.level.block.SpreadingSnowyBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 草方块、菌丝和小型蘑菇会扩散到附近的随机位置，然后检测该位置上方或下方的方块。
 * 在草方块上使用骨粉也会以相同方式游走来放置草和花。
 * 越过楔形后，该位置读取下一个面的方块，但上方和下方在那个面上是横向的，
 * 因此草会扩散到被覆盖的泥土上，而跳过裸露的泥土。该位置会变为下一个面上的位置，
 * 在那里检测和新方块都使用该面自己的上方。
 */
@Mixin({SpreadingSnowyBlock.class, MushroomBlock.class, GrassBlock.class})
public abstract class RandomSpreadMixin {
	@ModifyExpressionValue(method = {"randomTick", "performBonemeal"}, require = 1, allow = 2, at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;offset(III)Lnet/minecraft/core/BlockPos;"))
	private BlockPos cubism$spreadAcross(BlockPos target, @Local(argsOnly = true) ServerLevel level) {
		return SeamContact.real(level, target);
	}
}
