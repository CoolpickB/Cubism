package dev.cubism.client.compat.iris;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import org.jspecify.annotations.Nullable;

/**
 * Iris swaps the render lists and the uniform buffer of the manager that Sodium holds into a shadow set while it renders
 * shadows. The managers of the other faces need the same swap, or the shadow pass would overwrite their lists.
 * Only load this class when Iris is present.
 */
public final class IrisLink {
	private IrisLink() {}

	private static final IrisCompat NOOP = new IrisCompat() {
		@Override
		public @Nullable GpuTextureView skyColor() { return null; }

		@Override
		public boolean shadowsActive() { return false; }

		@Override
		public void setShadowScope(RenderSectionManager[] managers, UniformBufferManager[] uniforms, boolean shadow) {}
	};
	private static final IrisCompat instance = select();

	private static IrisCompat select() {
		return FabricLoader.getInstance()
				.getModContainer("iris")
				.map(container -> {
					Version version = container.getMetadata().getVersion();
					String friendly = version.getFriendlyString();
					boolean is1117;
					try {
						is1117 = version.compareTo(Version.parse("1.11.7")) == 0 || friendly.startsWith("1.11.7");
					} catch (VersionParsingException ignored) {
						is1117 = friendly.startsWith("1.11.7");
					}
					return loadCompat(is1117
							? "dev.cubism.client.compat.iris.Iris1117Compat"
							: "dev.cubism.client.compat.iris.Iris1123Compat");
				})
				.orElse(NOOP);
	}

	private static IrisCompat loadCompat(String className) {
		try {
			Class<?> clazz = Class.forName(className);
			return (IrisCompat) clazz.getDeclaredConstructor().newInstance();
		} catch (ReflectiveOperationException | LinkageError e) {
			org.slf4j.LoggerFactory.getLogger("cubism").error("Cubism: cannot load the Iris bridge {}", className, e);
			return NOOP;
		}
	}

	/**
	 * The color buffer that the sky program of the pack writes, or null when no pack draws the world. Iris 1.12 draws a
	 * pipeline in the world only with a program of the pack, which can neither place nor shade the planet, so the planet
	 * draws into this buffer in a pass of its own with its own program.
	 */
	public static @Nullable GpuTextureView skyColor() {
		return instance.skyColor();
	}

	public static boolean shadowsActive() {
		return instance.shadowsActive();
	}

	/** Both calls of Iris do nothing when the manager is already in the wanted state. */
	public static void setShadowScope(RenderSectionManager[] managers, UniformBufferManager[] uniforms, boolean shadow) {
		instance.setShadowScope(managers, uniforms, shadow);
	}
}