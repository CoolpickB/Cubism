package dev.cubism.neoforge.client;

import dev.cubism.client.platform.ClientPlatform;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class NeoForgeClientPlatform implements ClientPlatform {
	@Override
	public boolean canSendToServer(CustomPacketPayload.Type<?> type) {
		return Minecraft.getInstance().getConnection().hasChannel(type);
	}
}
