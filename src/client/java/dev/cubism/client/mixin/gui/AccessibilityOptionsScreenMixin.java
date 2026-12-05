package dev.cubism.client.mixin.gui;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cubism.client.ClientConfig;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.AccessibilityOptionsScreen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Arrays;

/** Adds the saved, client-local face camera options to Accessibility. */
@Mixin(AccessibilityOptionsScreen.class)
public abstract class AccessibilityOptionsScreenMixin extends OptionsSubScreen {
	protected AccessibilityOptionsScreenMixin(Screen parent, Options options, Component title) {
		super(parent, options, title);
	}

	@ModifyReturnValue(method = "options", at = @At("RETURN"))
	private static OptionInstance<?>[] cubism$addCameraOptions(OptionInstance<?>[] options) {
		OptionInstance<Boolean> edgeTilt = OptionInstance.createBoolean(
			"options.cubism.edgeCameraTilt",
			OptionInstance.cachedConstantTooltip(Component.translatable("options.cubism.edgeCameraTilt.tooltip")),
			ClientConfig.edgeCameraTilt(),
			ClientConfig::setEdgeCameraTilt
		);
		OptionInstance<?>[] result = Arrays.copyOf(options, options.length + 1);
		result[options.length] = edgeTilt;
		return result;
	}

	/** A full-width row keeps both the caption and the selected mode visible at ordinary GUI scales. */
	@Inject(method = "addOptions", at = @At("TAIL"))
	private void cubism$addFaceCamera(CallbackInfo ci) {
		this.list.addBig(cubism$faceCameraOption());
	}

	@Unique
	private static OptionInstance<Boolean> cubism$faceCameraOption() {
		return OptionInstance.createBoolean(
			"options.cubism.faceCamera",
			OptionInstance.cachedConstantTooltip(Component.translatable("options.cubism.faceCamera.tooltip")),
			(caption, stabilized) -> Component.translatable("options.cubism.faceCamera." + (stabilized ? "stabilized" : "classic")),
			ClientConfig.stabilizedFaceCamera(),
			ClientConfig::setStabilizedFaceCamera
		);
	}
}
