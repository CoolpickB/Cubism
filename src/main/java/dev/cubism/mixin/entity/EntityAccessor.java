package dev.cubism.mixin.entity;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 设置位置字段，而不执行 {@link Entity#setPos} 中的区段和区块更新。 */
@Mixin(Entity.class)
public interface EntityAccessor {
	@Accessor("position")
	void cubism$setPositionField(Vec3 position);

	@Accessor("bb")
	void cubism$setBoundingBoxField(AABB bb);

	@Accessor("deltaMovement")
	void cubism$setDeltaMovementField(Vec3 deltaMovement);
}
