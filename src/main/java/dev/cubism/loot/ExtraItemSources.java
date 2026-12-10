package dev.cubism.loot;

import com.mojang.serialization.MapCodec;
import dev.cubism.CubismMod;
import dev.cubism.mixin.loot.AbstractVillagerInvoker;
import dev.cubism.worldgen.CubeSettings;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.item.trading.TradeSet;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;

/**
 * 为有限的立方体提供其结构可能不会生成的物品的交易、赠礼和掉落物。该设置属于主世界的生成器，
 * 因此每个维度都从那里读取它。
 */
public final class ExtraItemSources {
	/** 在开启了该设置的立方体世界中为 true。其他世界保持原版战利品。 */
	public static boolean enabled(ServerLevel level) {
		return CubeSettings.of(level.getServer().overworld().getChunkSource().getGenerator()).extraItemSources();
	}

	/** 如果设置已开启且交易组存在，则将交易组 {@code cubism:<path>} 添加到商人的交易中。 */
	public static void addTradeSet(AbstractVillagerInvoker merchant, ServerLevel level, MerchantOffers offers, String path) {
		if (!enabled(level)) {
			return;
		}
		ResourceKey<TradeSet> key = ResourceKey.create(Registries.TRADE_SET, Identifier.fromNamespaceAndPath(CubismMod.MOD_ID, path));
		if (level.registryAccess().lookupOrThrow(Registries.TRADE_SET).get(key).isPresent()) {
			merchant.cubism$addOffersFromTradeSet(level, offers, key);
		}
	}

	/** 战利品表将其用作条件 {@code cubism:extra_item_sources}。 */
	public record Condition() implements LootItemCondition {
		public static final MapCodec<Condition> CODEC = MapCodec.unit(new Condition());

		@Override
		public MapCodec<Condition> codec() {
			return CODEC;
		}

		@Override
		public boolean test(LootContext context) {
			return enabled(context.getLevel());
		}
	}

	public static void register() {
		Registry.register(BuiltInRegistries.LOOT_CONDITION_TYPE, Identifier.fromNamespaceAndPath(CubismMod.MOD_ID, "extra_item_sources"), Condition.CODEC);
	}

	private ExtraItemSources() {
	}
}
