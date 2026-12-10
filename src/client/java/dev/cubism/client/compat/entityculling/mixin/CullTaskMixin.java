package dev.cubism.client.compat.entityculling.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.client.SeamClient;
import dev.cubism.client.render.SeamRenderer;
import dev.tr7zw.entityculling.CullTask;
import dev.tr7zw.entityculling.access.Cullable;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Entity Culling 会穿过存储的方块从相机向每个实体和方块实体进行追踪。另一个面区域中的实体存储在远离其
 * 显示位置的地方，因此追踪无法说明它是否被遮挡。这类实体不会被剔除。
 */
@Mixin(value = CullTask.class, remap = false)
public abstract class CullTaskMixin {
	@WrapOperation(method = {"cullEntities", "cullBlockEntities"}, at = @At(value = "INVOKE", target = "Ldev/tr7zw/entityculling/access/Cullable;setCulled(Z)V"))
	private void cubism$keepOtherFaces(Cullable cullable, boolean culled, Operation<Void> original, @Local(argsOnly = true) Vec3 camera) {
		boolean otherFace = culled && SeamClient.layout != null && switch (cullable) {
			case Entity entity -> SeamRenderer.inOtherRegion(entity, camera.x, camera.z);
			case BlockEntity blockEntity -> SeamRenderer.inOtherRegion(blockEntity.getBlockPos().getX() + 0.5, blockEntity.getBlockPos().getZ() + 0.5, camera.x, camera.z);
			default -> false;
		};
		original.call(cullable, culled && !otherFace);
	}
}
