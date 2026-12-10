package dev.cubism.client.mixin.render;

import dev.cubism.client.SeamClient;
import dev.cubism.client.SeamParticle;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleGroup;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.Queue;

/**
 * 其他面区域的粒子（例如在接缝另一侧破坏方块产生的粒子）从该区域在相机中显示的位置开始。
 * 跟随实体的粒子（例如玩家拾取的物品）仍使用实体的存储位置。粒子保存在相机所在区域的坐标系中，
 * 因此当相机移到另一个区域时，所有粒子随之移动。否则长时间存在的烟雾（如营火的烟）
 * 会停留在旧区域的坐标系中并显示在天空中。
 */
@Mixin(ParticleEngine.class)
public abstract class ParticleEngineMixin {
	@Shadow @Final private Map<ParticleRenderType, ParticleGroup<?>> particles;
	@Shadow @Final private Queue<Particle> particlesToAdd;

	@Unique private int cubism$cameraFace = -1;

	@Inject(method = "tick", at = @At("HEAD"))
	private void cubism$followCameraRegion(CallbackInfo ci) {
		SeamLayout layout = SeamClient.layout;
		Vec3 camera = Minecraft.getInstance().gameRenderer.mainCamera().position();
		int face = layout == null || !layout.inRegion(Mth.floor(camera.x), Mth.floor(camera.z)) ? -1 : layout.faceIndexAt(Mth.floor(camera.x));
		int old = this.cubism$cameraFace;
		this.cubism$cameraFace = face;
		if (face == old || face == -1 || old == -1) {
			return;
		}
		for (ParticleGroup<?> group : this.particles.values()) {
			((ParticleGroupAccessor) group).cubism$particles().forEach(ParticleEngineMixin::cubism$toCamera);
		}
		this.particlesToAdd.forEach(ParticleEngineMixin::cubism$toCamera);
	}

	@Unique
	private static void cubism$toCamera(Particle particle) {
		SeamParticle seamParticle = (SeamParticle) particle;
		int[] m = SeamClient.motionToCamera(seamParticle.cubism$x(), seamParticle.cubism$z());
		if (m != null) {
			seamParticle.cubism$move(m);
		}
	}

	@Inject(method = "add", at = @At("HEAD"))
	private void cubism$showAcrossSeam(Particle particle, CallbackInfo ci) {
		SeamParticle seamParticle = (SeamParticle) particle;
		int[] m = SeamClient.motionToCamera(seamParticle.cubism$x(), seamParticle.cubism$z());
		if (m != null) {
			seamParticle.cubism$move(m);
		}
	}
}
