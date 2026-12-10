package dev.cubism.client;

/** 可以移入相机所在面区域的粒子。 */
public interface SeamParticle {
	double cubism$x();

	double cubism$z();

	/** 对坐标、上一坐标和速度应用接缝变换。 */
	void cubism$move(int[] motion);
}
