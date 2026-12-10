package dev.cubism.gravity;

import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public interface GravityEntityAccess {
	/**
	 * 接缝世界中越过棱的引力，以单位向量表示；适用原版引力的地方为 null。每刻调用一次：
	 * 它还会记下坠落开始时所在的面。
	 */
	@Nullable Vec3 cubism$edgePull();

	/** 实体离开进入太空时所在的面，或 -1。太空中的 Steadfast 锁定会保持该面的下方。 */
	int cubism$spaceFace();

	void cubism$setSpaceFace(int face);
}
