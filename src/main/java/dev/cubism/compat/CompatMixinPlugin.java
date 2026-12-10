package dev.cubism.compat;

import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * 仅当某个集成的模组已加载时才应用其 mixin，否则它们的目标不存在。每个集成的 mixin 配置的包为
 * {@code dev.cubism.[client.]compat.<mod id>.mixin}，id 即取自该包名。
 * 包名中不能包含连字符，因此其中的下划线代表 id 中的下划线或连字符。
 */
public final class CompatMixinPlugin implements IMixinConfigPlugin {
	private boolean modLoaded;

	@Override
	public void onLoad(String mixinPackage) {
		String mod = mixinPackage.substring(0, mixinPackage.lastIndexOf('.'));
		String id = mod.substring(mod.lastIndexOf('.') + 1);
		this.modLoaded = FabricLoader.getInstance().isModLoaded(id) || FabricLoader.getInstance().isModLoaded(id.replace('_', '-'));
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		return this.modLoaded;
	}

	@Override
	public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

	@Override
	public List<String> getMixins() {
		return null;
	}

	@Override
	public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

	@Override
	public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
