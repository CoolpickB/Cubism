package dev.cubism;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Starts the registries of the game once, as the game does when it starts, so that tests can use classes such as
 * {@code Level} and {@code LevelStem}. No mod loader runs, so the mixins of the mod do not apply: tests cover the
 * mod's own code.
 */
public final class GameBootstrap implements BeforeAllCallback {
	@Override
	public void beforeAll(ExtensionContext context) {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}
}
