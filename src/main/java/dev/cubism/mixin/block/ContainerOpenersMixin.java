package dev.cubism.mixin.block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.cube.SeamLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ContainerOpenersCounter;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Every 5 ticks a chest counts the entities that have it open, in a box around its stored position. A player on
 * another face is stored in another region, so the count missed them: the lid stayed open and the count went wrong
 * for later opens. Players with the container open count wherever they are stored. Their menu closes when they go
 * out of reach, as in vanilla.
 */
@Mixin(ContainerOpenersCounter.class)
public abstract class ContainerOpenersMixin {
	@WrapOperation(
		method = "getEntitiesWithContainerOpen",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;")
	)
	private List<Entity> cubism$playersOnOtherFaces(Level level, @Nullable Entity except, AABB box, Predicate<? super Entity> predicate, Operation<List<Entity>> original) {
		List<Entity> found = original.call(level, except, box, predicate);
		if (SeamLayout.of(level) == null) {
			return found;
		}
		List<Entity> all = new ArrayList<>(found);
		for (Player player : level.players()) {
			if (!all.contains(player) && predicate.test(player)) {
				all.add(player);
			}
		}
		return all;
	}
}
