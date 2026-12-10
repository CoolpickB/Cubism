package dev.cubism.mixin.mob;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.FlyingPathNavigation;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.ai.navigation.WallClimberNavigation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 通往越过接缝的实体的路径会通向该实体显示的位置，即越过生物自身楔形的对角线之外。
 * 生物在途中越过接缝，其下一条路径从目标所在区域开始。{@code createPath(Entity, int)} 的每个重写
 * 都会自行读取目标位置。
 */
@Mixin({PathNavigation.class, GroundPathNavigation.class, FlyingPathNavigation.class, WallClimberNavigation.class})
public abstract class PathNavigationMixin {
	@ModifyExpressionValue(
		method = "createPath(Lnet/minecraft/world/entity/Entity;I)Lnet/minecraft/world/level/pathfinder/Path;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;blockPosition()Lnet/minecraft/core/BlockPos;")
	)
	private BlockPos cubism$targetAcrossSeam(BlockPos pos, @Local(argsOnly = true) Entity target) {
		Mob mob = ((PathNavigationAccessor) this).cubism$getMob();
		SeamLayout layout = SeamLayout.of(mob.level());
		return layout == null ? pos : BlockPos.containing(SeamInteraction.intoRegionOf(layout, target.position(), mob.getX(), mob.getZ()));
	}
}
