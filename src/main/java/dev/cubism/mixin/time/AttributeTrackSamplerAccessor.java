package dev.cubism.mixin.time;

import net.minecraft.core.Holder;
import net.minecraft.util.KeyframeTrackSampler;
import net.minecraft.world.attribute.modifier.AttributeModifier;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.timeline.AttributeTrackSampler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 让立方体时间线层在本地时间而非时钟时间上对轨道进行采样。 */
@Mixin(AttributeTrackSampler.class)
public interface AttributeTrackSamplerAccessor<V, A> {
	@Accessor("clock")
	Holder<WorldClock> cubism$clock();

	@Accessor("modifier")
	AttributeModifier<V, A> cubism$modifier();

	@Accessor("argumentSampler")
	KeyframeTrackSampler<A> cubism$argumentSampler();
}
