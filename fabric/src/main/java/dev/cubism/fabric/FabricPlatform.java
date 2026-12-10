package dev.cubism.fabric;

import dev.cubism.CubismMod;
import dev.cubism.platform.Platform;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.VersionParsingException;

import java.nio.file.Path;

public final class FabricPlatform implements Platform {
	@Override
	public boolean isModLoaded(String id) {
		return FabricLoader.getInstance().isModLoaded(id);
	}

	@Override
	public boolean isModVersionBelow(String id, String version) {
		return FabricLoader.getInstance().getModContainer(id).map(mod -> {
			try {
				return mod.getMetadata().getVersion().compareTo(SemanticVersion.parse(version)) < 0;
			} catch (VersionParsingException e) {
				throw new IllegalStateException(e);
			}
		}).orElse(false);
	}

	@Override
	public Path gameDir() {
		return FabricLoader.getInstance().getGameDir();
	}

	@Override
	public Path configDir() {
		return FabricLoader.getInstance().getConfigDir();
	}

	@Override
	public boolean isDevelopmentEnvironment() {
		return FabricLoader.getInstance().isDevelopmentEnvironment();
	}

	@Override
	public String modVersion() {
		return FabricLoader.getInstance().getModContainer(CubismMod.MOD_ID).orElseThrow().getMetadata().getVersion().getFriendlyString();
	}
}
