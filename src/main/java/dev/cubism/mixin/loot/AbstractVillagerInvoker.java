package dev.cubism.mixin.loot;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.item.trading.TradeSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** 让 {@link dev.cubism.loot.ExtraItemSources} 向村民或商人的交易中添加交易组。 */
@Mixin(AbstractVillager.class)
public interface AbstractVillagerInvoker {
	@Invoker("addOffersFromTradeSet")
	void cubism$addOffersFromTradeSet(ServerLevel level, MerchantOffers offers, ResourceKey<TradeSet> key);
}
