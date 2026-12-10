package dev.cubism.mixin.navigation;

import dev.cubism.cube.SeamLayout;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.Coordinates;
import net.minecraft.commands.arguments.coordinates.WorldCoordinate;
import net.minecraft.commands.arguments.coordinates.WorldCoordinates;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 命令中的绝对坐标是立方体坐标，与 F3 界面显示的相同。只要有任一分量是绝对的，相对分量
 * 就相对于发送者的立方体坐标，结果再转换为拥有它的那个面的存储坐标。全相对坐标保持在
 * 存储坐标系中，因此 {@code ~ ~1 ~} 仍然表示发送者上方的方块。
 */
@Mixin(WorldCoordinates.class)
public abstract class WorldCoordinatesMixin {
	@Shadow
	@Final
	private WorldCoordinate x;
	@Shadow
	@Final
	private WorldCoordinate y;
	@Shadow
	@Final
	private WorldCoordinate z;

	/** 整数立方体坐标指代一个方块，其中心再偏移半个方块，从而映射到同名的方块。 */
	public BlockPos getBlockPos(CommandSourceStack sender) {
		if (!this.x.isRelative() || !this.y.isRelative() || !this.z.isRelative()) {
			SeamLayout layout = SeamLayout.of(sender.getLevel());
			Vec3 here = layout == null ? null : layout.storageToCube(sender.getPosition());
			if (here != null) {
				return BlockPos.containing(layout.cubeToStorage(
					Mth.floor(this.x.get(Mth.floor(here.x))) + 0.5, Mth.floor(this.y.get(Mth.floor(here.y))) + 0.5, Mth.floor(this.z.get(Mth.floor(here.z))) + 0.5
				));
			}
		}
		return BlockPos.containing(((Coordinates) (Object) this).getPosition(sender));
	}

	@Inject(method = "getPosition", at = @At("HEAD"), cancellable = true)
	private void cubism$cubeCoordinates(CommandSourceStack sender, CallbackInfoReturnable<Vec3> cir) {
		if (this.x.isRelative() && this.y.isRelative() && this.z.isRelative()) {
			return;
		}
		SeamLayout layout = SeamLayout.of(sender.getLevel());
		Vec3 here = layout == null ? null : layout.storageToCube(sender.getPosition());
		if (here != null) {
			cir.setReturnValue(layout.cubeToStorage(this.x.get(here.x), this.y.get(here.y), this.z.get(here.z)));
		}
	}
}
