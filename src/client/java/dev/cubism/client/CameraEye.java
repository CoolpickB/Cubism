package dev.cubism.client;

import net.minecraft.world.phys.Vec3;

/** The first-person eye before third-person camera offsets, shared by rendering and both interaction rays. */
public interface CameraEye {
	Vec3 cubism$eyePosition(float partialTicks);
}
