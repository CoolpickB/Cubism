package dev.cubism.client.mixin.gui;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.client.gui.CustomizeCubismScreen;
import dev.cubism.CubismMod;
import net.minecraft.client.gui.screens.worldselection.PresetEditor;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.Optional;

@Mixin(WorldCreationUiState.class)
public abstract class PresetEditorMixin {
	@Shadow public abstract WorldCreationContext getSettings();

	@Inject(method = "getPresetEditor", at = @At("HEAD"), cancellable = true)
	private void cubism$getCubePresetEditor(CallbackInfoReturnable<PresetEditor> cir) {
		WorldCreationContext ctx = this.getSettings();
		if (ctx != null) {
			Optional<LevelStem> overworld = ctx.selectedDimensions().get(LevelStem.OVERWORLD);
			if (overworld.isPresent() && overworld.get().generator() instanceof NoiseBasedChunkGenerator generator
				&& generator.generatorSettings().is(CubismMod.SEAM_SETTINGS)) {
				cir.setReturnValue(CustomizeCubismScreen::new);
			}
		}
	}

	/**
	 * “重新创建”仅对原版列表中带有编辑器的世界类型保留已保存的维度。立方体的编辑器来自上面的方法，因此若没有
	 * 这个，旧世界的立方体设置会恢复为默认值。
	 */
	@WrapOperation(method = "updatePresetLists", at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"))
	private Object cubism$cubeIsCustomizable(Map<?, ?> editors, Object key, Operation<Object> original) {
		if (key instanceof Optional<?> preset && preset.isPresent() && CubismMod.CUBE_PRESET.equals(preset.get())) {
			return (PresetEditor) CustomizeCubismScreen::new;
		}
		return original.call(editors, key);
	}
}
