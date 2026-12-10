package dev.cubism.client;

/** {@link CubeFlight} 的客户端跨越带入下一个面区域的玩家状态。 */
public interface TurnableAvatarState {
	/** 对存储的速度和披风位置应用接缝变换，身体绕其中心转动。 */
	void cubism$turn(int[] motion, double halfHeight);
}
