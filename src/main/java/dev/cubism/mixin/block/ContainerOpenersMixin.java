package dev.cubism.mixin.block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ContainerOpenersCounter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * 箱子每 5 刻统计一次在其存储坐标周围的包围盒内打开它的实体数。另一个面上的玩家存储在另一个区域中，
 * 因此计数会漏掉他们：箱盖一直打开，之后的打开计数也会出错。搜索也会越过每条接缝进行。
 */
@Mixin(ContainerOpenersCounter.class)
public abstract class ContainerOpenersMixin {
	@WrapOperation(
		method = "getEntitiesWithContainerOpen",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;")
	)
	private List<Entity> cubism$playersOnOtherFaces(Level level, @Nullable Entity except, AABB box, Predicate<? super Entity> predicate, Operation<List<Entity>> original) {
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null) {
			return original.call(level, except, box, predicate);
		}
		Vec3 center = box.getCenter();
		return SeamInteraction.acrossSeams(layout, center.x, center.z, box, shown -> original.call(level, except, shown, predicate));
	}
}
