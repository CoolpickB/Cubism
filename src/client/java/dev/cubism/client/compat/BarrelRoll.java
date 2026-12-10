package dev.cubism.client.compat;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.entity.Entity;

/**
 * 通过 Do a Barrel Roll 模组为每个实体添加的接口读取其翻滚角。当它让玩家翻滚时，其相机没有需要保持的水平面，
 * 因此视角不会在棱上倾斜，鼠标也按它自己的方式转动视线。跨越会保留翻滚角，因此机翼与新面保持水平，
 * 就像之前与上一个面保持水平一样。若随面一起转动，翻滚会让滑翔相对新面倾斜，而该模组的倾斜转向会让它
 * 不停绕圈。相机会像每次跨越时一样平滑屏幕上方的变化。
 */
public final class BarrelRoll {
	private static final MethodHandle IS_ROLLING;
	private static final MethodHandle GET_ROLL;

	static {
		MethodHandle isRolling = null;
		MethodHandle getRoll = null;
		if (FabricLoader.getInstance().isModLoaded("do_a_barrel_roll")) {
			try {
				Class<?> api = Class.forName("nl.enjarai.doabarrelroll.api.RollEntity");
				MethodHandles.Lookup lookup = MethodHandles.publicLookup();
				isRolling = lookup.findVirtual(api, "doABarrelRoll$isRolling", MethodType.methodType(boolean.class));
				getRoll = lookup.findVirtual(api, "doABarrelRoll$getRoll", MethodType.methodType(float.class));
			} catch (ReflectiveOperationException e) {
				isRolling = null;
			}
		}
		IS_ROLLING = isRolling;
		GET_ROLL = getRoll;
	}

	private BarrelRoll() {}

	public static boolean rolling(Entity entity) {
		try {
			return IS_ROLLING != null && (boolean) IS_ROLLING.invoke(entity);
		} catch (Throwable e) {
			return false;
		}
	}

	/** 翻滚角，单位为度。相机绕视线按其相反数翻滚。 */
	public static float roll(Entity entity) {
		try {
			return (float) GET_ROLL.invoke(entity);
		} catch (Throwable e) {
			return 0.0F;
		}
	}
}
