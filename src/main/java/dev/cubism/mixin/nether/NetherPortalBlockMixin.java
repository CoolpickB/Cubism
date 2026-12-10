package dev.cubism.mixin.nether;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.border.WorldBorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 原版在主世界和下界之间把存储坐标缩放 8 倍。每个立方体都按自己的间距把各面并排存储，
 * 因此缩放后的存储坐标会落到错误的面上。在两个立方体之间，传送门通向同一个面，
 * 距面中心的距离为一半或两倍。
 */
@Mixin(NetherPortalBlock.class)
public abstract class NetherPortalBlockMixin {
	@WrapOperation(
		method = "getPortalDestination",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/border/WorldBorder;clampToBounds(DDD)Lnet/minecraft/core/BlockPos;")
	)
	private BlockPos cubism$sameFace(
		WorldBorder border, double x, double y, double z, Operation<BlockPos> original,
		@Local(argsOnly = true) ServerLevel currentLevel, @Local(ordinal = 1) ServerLevel newLevel,
		@Local(argsOnly = true) Entity entity
	) {
		SeamLayout from = SeamLayout.of(currentLevel);
		SeamLayout to = SeamLayout.of(newLevel);
		if (from == null || to == null || from.nether == to.nether) {
			return original.call(border, x, y, z);
		}
		BlockPos exit = to.portalExit(from, entity.getX(), entity.getY(), entity.getZ());
		return border.clampToBounds(exit.getX(), exit.getY(), exit.getZ());
	}
}
