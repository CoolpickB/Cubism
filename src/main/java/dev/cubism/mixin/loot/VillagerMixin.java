package dev.cubism.mixin.loot;

import dev.cubism.CubismMod;
import dev.cubism.loot.ExtraItemSources;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.trading.TradeSet;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerData;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在启用了额外物品来源的世界中，村民会在其等级的原版交易组之后添加交易组 {@code cubism:<profession>/level_<level>}。
 * 其他交易保持原版概率。2 级盔甲匠在每个世界中都会添加沉重升级模板，因为重靴没有其他配方。
 */
@Mixin(Villager.class)
public abstract class VillagerMixin {
	private static final ResourceKey<TradeSet> HEAVY_UPGRADE_TRADE = ResourceKey.create(
		Registries.TRADE_SET, Identifier.fromNamespaceAndPath(CubismMod.MOD_ID, "armorer/heavy_upgrade_smithing_template")
	);

	@Inject(method = "updateTrades", at = @At("TAIL"))
	private void cubism$addExtraItemTrades(ServerLevel level, CallbackInfo ci) {
		Villager self = (Villager) (Object) this;
		VillagerData data = self.getVillagerData();
		data.profession().unwrapKey().ifPresent(profession -> ExtraItemSources.addTradeSet(
			(AbstractVillagerInvoker) self, level, self.getOffers(), profession.identifier().getPath() + "/level_" + data.level()
		));
		if (data.level() == 2 && data.profession().is(VillagerProfession.ARMORER)) {
			((AbstractVillagerInvoker) self).cubism$addOffersFromTradeSet(level, self.getOffers(), HEAVY_UPGRADE_TRADE);
		}
	}
}
