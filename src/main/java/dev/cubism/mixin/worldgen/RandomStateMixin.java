package dev.cubism.mixin.worldgen;

import dev.cubism.worldgen.FlatDensitySampler;
import dev.cubism.worldgen.SeamDensity;
import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.SeamRandomState;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctionCompiler;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * level 的每个密度采样器都经过 {@link RandomState#getSampler}：地形、含水层、表面规则
 * 和生物群系。在接缝 level 中，这里改为编译该函数的接缝版本。
 */
@Mixin(RandomState.class)
public abstract class RandomStateMixin implements SeamRandomState {
	@Shadow @Final private DensityFunctionCompiler densityFunctionCompiler;

	@Unique private @Nullable SeamDensity seamDensity;
	@Unique private @Nullable SeamLayout seamLayout;
	@Unique private final Map<DensityFunction, DensitySampler> seamSamplers = new ConcurrentHashMap<>();
	@Unique private @Nullable DensityFunction flatTarget;
	@Unique private @Nullable DensitySampler flatSampler;

	@Override
	public void cubism$enableSeams(SeamLayout layout) {
		this.seamDensity = new SeamDensity(layout);
		this.seamLayout = layout;
		this.seamSamplers.clear();
		this.flatTarget = null;
		this.flatSampler = null;
	}

	@Override
	public void cubism$enableFlat(DensityFunction finalDensity) {
		this.flatTarget = finalDensity;
		this.flatSampler = new FlatDensitySampler(this.seamLayout);
	}

	@Inject(method = "getSampler", at = @At("HEAD"), cancellable = true)
	private void cubism$seamSampler(DensityFunction function, CallbackInfoReturnable<DensitySampler> cir) {
		SeamDensity seams = this.seamDensity;
		if (seams != null && function == this.flatTarget) {
			cir.setReturnValue(this.flatSampler);
		} else if (seams != null) {
			cir.setReturnValue(this.seamSamplers.computeIfAbsent(function, f -> this.densityFunctionCompiler.getSampler(seams.rewrite(f))));
		}
	}
}
