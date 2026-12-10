package dev.cubism.mixin.loot;

import dev.cubism.loot.ExtraItemSources;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 启用了额外物品来源的世界中的流浪商人会出售回响碎片，并从其专属交易组中多提供一项普通交易和一项稀有交易。 */
@Mixin(WanderingTrader.class)
public abstract class WanderingTraderMixin {
	@Inject(method = "updateTrades", at = @At("TAIL"))
	private void cubism$addExtraItemTrades(ServerLevel level, CallbackInfo ci) {
		WanderingTrader self = (WanderingTrader) (Object) this;
		ExtraItemSources.addTradeSet((AbstractVillagerInvoker) self, level, self.getOffers(), "wandering_trader/common");
		ExtraItemSources.addTradeSet((AbstractVillagerInvoker) self, level, self.getOffers(), "wandering_trader/uncommon");
		ExtraItemSources.addTradeSet((AbstractVillagerInvoker) self, level, self.getOffers(), "wandering_trader/echo_shard");
	}
}
