package dev.cubism.client;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** {@code config/cubism-client.properties} 中的客户端选项。首次启动时会以默认值写入该文件。 */
public final class ClientConfig {
	private static final String SHOW_STORAGE_LINE = "showStorageLine";
	private static final String EDGE_CAMERA_TILT = "edgeCameraTilt";
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("cubism-client.properties");
	private static final Properties PROPERTIES = read();

	/** 视角框架倾斜时，是否把玩家的视线、行走偏航角和所在面写入 logs/cubism-look.log。 */
	public static final boolean traceLook = Boolean.parseBoolean(PROPERTIES.getProperty("traceLook", "false"));

	/** 是否注册 /cubelight 和 /cubevoxy。它们仅在调试本模组时有用。 */
	public static final boolean debugCommands = FabricLoader.getInstance().isDevelopmentEnvironment()
		|| Boolean.parseBoolean(PROPERTIES.getProperty("debugCommands", "false"));

	/** 每次加载世界时是否把时间线写入 logs/cubism-load-<time>.log，参见 LoadTrace。 */
	public static final boolean traceLoads = Boolean.parseBoolean(PROPERTIES.getProperty("traceLoads", "false"));

	/**
	 * 调试用，通过 {@code /cubevoxy hide} 设置：Voxy 在哪里隐藏其细节层级。0 为不隐藏，1 为隐藏在 Sodium 绘制的
	 * 区段之后（仅 Voxy），2 为还隐藏在 Sodium 将要构建的区块之后。
	 */
	public static int voxyHide = 2;

	/** 调试用，通过 {@code /cubevoxy only} 设置：Voxy 唯一绘制的面，-1 表示所有面。 */
	public static int voxyOnly = -1;

	/** F3 是否显示存储坐标那一行，它仅在调试本模组时有用。 */
	public static final boolean showStorageLine = Boolean.parseBoolean(PROPERTIES.getProperty(SHOW_STORAGE_LINE, "false"));

	/**
	 * 地面上的相机是否随地面越过圆角棱而转动。关闭时，相机在面上保持竖直并在接缝处转动，
	 * 适合会因倾斜而感到不适的玩家。在“辅助功能”选项中设置。
	 */
	private static boolean edgeCameraTilt = Boolean.parseBoolean(PROPERTIES.getProperty(EDGE_CAMERA_TILT, "true"));

	private ClientConfig() {
	}

	public static boolean edgeCameraTilt() {
		return edgeCameraTilt;
	}

	public static void setEdgeCameraTilt(boolean value) {
		edgeCameraTilt = value;
		PROPERTIES.setProperty(EDGE_CAMERA_TILT, Boolean.toString(value));
		store(PROPERTIES);
	}

	private static Properties read() {
		Properties properties = new Properties();
		if (Files.exists(FILE)) {
			try (Reader reader = Files.newBufferedReader(FILE)) {
				properties.load(reader);
			} catch (IOException e) {
				return properties;
			}
		}
		if (properties.getProperty(SHOW_STORAGE_LINE) == null) {
			properties.setProperty(SHOW_STORAGE_LINE, "false");
			store(properties);
		}
		return properties;
	}

	private static void store(Properties properties) {
		try (Writer writer = Files.newBufferedWriter(FILE)) {
			properties.store(writer, "Cubism client options. showStorageLine: show the storage position on the F3 screen. edgeCameraTilt: true or false.");
		} catch (IOException ignored) {
			// 文件无法写入时，内存中的值仍然生效。
		}
	}
}
