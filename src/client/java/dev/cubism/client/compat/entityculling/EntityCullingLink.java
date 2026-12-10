package dev.cubism.client.compat.entityculling;

import dev.tr7zw.entityculling.EntityCullingModBase;
import dev.tr7zw.entityculling.access.Cullable;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.entity.Entity;

/** 调用 Entity Culling。仅在安装了 Entity Culling 时才会执行到。 */
public final class EntityCullingLink {
	private EntityCullingLink() {}

	/**
	 * 把接缝渲染器在另一个面上绘制的实体标记为可见。Entity Culling 只在原版提取循环中把实体标记为可见，
	 * 而该循环会跳过这些实体；对于不可见的实体它只执行基础的刻更新，因此其行走动画会冻结。
	 */
	public static void shown(Entity entity) {
		Cullable cullable = (Cullable) entity;
		cullable.setOutOfCamera(false);
		cullable.setCulled(false);
	}

	/** 在不进行 Entity Culling 视野检查的情况下运行 {@code extract}，它在没有视锥体时会跳过该检查。 */
	public static void withoutFrustum(Runnable extract) {
		EntityCullingModBase mod = EntityCullingModBase.instance;
		Frustum frustum = mod.frustum;
		mod.frustum = null;
		try {
			extract.run();
		} finally {
			mod.frustum = frustum;
		}
	}
}
