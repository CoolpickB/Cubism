package dev.cubism.client.gui;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import net.fabricmc.loader.api.FabricLoader;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 玩家保存的预设，位于 {@code config/cubism-presets.json}，以及预设的分享代码：即写成一行的相同 JSON，
 * 预设界面像显示超平坦预设代码那样显示它。
 */
final class PresetStore {
	private static final Logger LOGGER = LogUtils.getLogger();
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("cubism-presets.json");
	private static final Codec<List<CustomizeCubismScreen.Preset>> LIST_CODEC = CustomizeCubismScreen.Preset.CODEC.listOf();

	private PresetStore() {
	}

	static List<CustomizeCubismScreen.Preset> load() {
		if (!Files.exists(FILE)) {
			return new ArrayList<>();
		}
		try {
			JsonElement json = JsonParser.parseString(Files.readString(FILE, StandardCharsets.UTF_8));
			return new ArrayList<>(LIST_CODEC.parse(JsonOps.INSTANCE, json).resultOrPartial(LOGGER::warn).orElse(List.of()));
		} catch (IOException | RuntimeException e) {
			LOGGER.warn("Could not read {}", FILE, e);
			return new ArrayList<>();
		}
	}

	static void save(List<CustomizeCubismScreen.Preset> presets) {
		try {
			JsonElement json = LIST_CODEC.encodeStart(JsonOps.INSTANCE, presets).getOrThrow();
			Files.writeString(FILE, new GsonBuilder().setPrettyPrinting().create().toJson(json), StandardCharsets.UTF_8);
		} catch (IOException | RuntimeException e) {
			LOGGER.warn("Could not write {}", FILE, e);
		}
	}

	static String code(CustomizeCubismScreen.Preset preset) {
		return CustomizeCubismScreen.Preset.CODEC.encodeStart(JsonOps.INSTANCE, preset).getOrThrow().toString();
	}

	/** 分享代码对应的预设；文本不是分享代码时为 null。 */
	static CustomizeCubismScreen.@Nullable Preset parse(String code) {
		try {
			return CustomizeCubismScreen.Preset.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(code)).result().orElse(null);
		} catch (RuntimeException e) {
			return null;
		}
	}
}
