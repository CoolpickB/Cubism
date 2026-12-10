package dev.cubism.mixin.item;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.seam.ItemAim;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 桶、船和睡莲用它们自己的射线瞄准。原版根据玩家在世界坐标轴中的角度构建该射线，
 * 因此在另一个面上它会偏离准星。现在该射线跟随玩家在其坐标系中的视角，并像准星一样越过接缝读取。
 */
@Mixin(Item.class)
public abstract class ItemMixin {
	@WrapOperation(method = "getPlayerPOVHitResult", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;calculateViewVector(FF)Lnet/minecraft/world/phys/Vec3;"))
	private static Vec3 cubism$viewInFrame(float xRot, float yRot, Operation<Vec3> original, @Local(argsOnly = true) Player player) {
		return player.getViewVector(1.0F);
	}

	@WrapOperation(method = "getPlayerPOVHitResult", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;getEyePosition()Lnet/minecraft/world/phys/Vec3;"))
	private static Vec3 cubism$shownEye(Player player, Operation<Vec3> original) {
		return ItemAim.eye(player, original.call(player));
	}

	@WrapOperation(method = "getPlayerPOVHitResult", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"))
	private static BlockHitResult cubism$clipAcrossSeams(Level level, ClipContext context, Operation<BlockHitResult> original) {
		SeamLayout layout = SeamLayout.of(level);
		// 另一个面的方块会转到其所有者坐标，其朝向面也处于所有者坐标系中，与准星的处理一致。
		// 物品会把流体或船放在该面旁边，而若放在存储坐标旁边，就会落到错误的方块上。
		return layout == null ? original.call(level, context) : (BlockHitResult) SeamInteraction.toOwner(layout, SeamInteraction.clip(level, layout, context));
	}
}
