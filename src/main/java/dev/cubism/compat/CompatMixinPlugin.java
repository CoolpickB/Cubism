package dev.cubism.compat;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Applies the mixins of one integration only when its mod is loaded, as their targets do not exist otherwise. The mixin
 * config of each integration has the package {@code dev.cubism.[client.]compat.<mod id>.mixin}, and the id comes from it.
 * A package name cannot hold a hyphen, so an underscore in it stands for an underscore or a hyphen in the id.
 */
public final class CompatMixinPlugin implements IMixinConfigPlugin {

	private boolean isIris1117;
	private boolean isIrisCompat;

	private boolean modLoaded;

	@Override
	public void onLoad(String mixinPackage) {
		String mod = mixinPackage.substring(0, mixinPackage.lastIndexOf('.'));
		String id = mod.substring(mod.lastIndexOf('.') + 1);
		this.modLoaded = FabricLoader.getInstance().isModLoaded(id) || FabricLoader.getInstance().isModLoaded(id.replace('_', '-'));
		this.isIrisCompat = id.equals("iris");

		Optional<ModContainer> iris = FabricLoader.getInstance().getModContainer("iris");
		if (iris.isPresent()) {
			Version version = iris.get().getMetadata().getVersion();
			String friendly = version.getFriendlyString();
			try {
				this.isIris1117 = version.compareTo(Version.parse("1.11.7")) == 0 || friendly.startsWith("1.11.7");
			} catch (VersionParsingException e) {
				this.isIris1117 = friendly.startsWith("1.11.7");
			}
		}
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		if (!this.modLoaded) {
			return false;
		}

		// 1.12+ binds its loose uniforms in GlShaderBindings; 1.11.7 sets them up in ExtendedShader (see getMixins).
		// renderShadowPass only exists since 1.12; 1.11.7 gets IrisShadowRenderer1117Mixin instead (see getMixins).
		if (mixinClassName.endsWith(".IrisShaderBindingsMixin") || mixinClassName.endsWith(".IrisShadowRendererMixin")) {
			return !this.isIris1117;
		}

		return true;
	}

	@Override
	public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

	@Override
	public List<String> getMixins() {
		// Not in the JSON: Mixin loads every listed class before asking shouldApplyMixin, and this one only exists in
		// the jar built for Iris 1.11.7.
		return this.isIrisCompat && this.modLoaded && this.isIris1117 ? List.of("IrisExtendedShaderMixin", "IrisShadowRenderer1117Mixin") : null;
	}

	@Override
	public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

	@Override
	public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}