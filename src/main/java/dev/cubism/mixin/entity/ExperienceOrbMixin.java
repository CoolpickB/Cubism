package dev.cubism.mixin.entity;

import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(ExperienceOrb.class)
public abstract class ExperienceOrbMixin extends Entity {
	protected ExperienceOrbMixin(EntityType<?> type, Level level) {
		super(type, level);
	}

	/**
	 * 经验球按越过接缝的距离找到另一个面区域中的玩家，然后向该玩家的存储坐标（在数千个方块之外）牵引。
	 * 牵引力随该距离的平方增长，经验球一刻内移动得太远，以至于它的碰撞检测会加载区块长达数秒。
	 */
	@ModifyVariable(method = "followNearbyPlayer", at = @At(value = "STORE", ordinal = 0))
	private Vec3 cubism$pullAcrossSeam(Vec3 delta) {
		SeamLayout layout = SeamLayout.of(this.level());
		if (layout == null) {
			return delta;
		}
		Vec3 shown = SeamInteraction.intoRegionOf(layout, this.position().add(delta), this.getX(), this.getZ());
		return shown.subtract(this.position());
	}
}
