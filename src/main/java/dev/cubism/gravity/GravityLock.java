package dev.cubism.gravity;

import dev.cubism.CubismMod;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import dev.cubism.cube.SeamLayout;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.SmithingTemplateItem;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.equipment.ArmorMaterial;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;

/**
 * Steadfast 使实体保持在它所站立的面的区域内：它不会越过对角线，因此它的下方始终是该面的下方。
 * 越过对角线后，该区域的碰撞会读取下一个面经过旋转的方块（见 {@code BlockCollisionsMixin}），
 * 因此实体在原版引力下像在墙上一样在那片岩石上行走。
 */
public final class GravityLock {
	public static final Holder<MobEffect> STEADFAST = Registry.registerForHolder(
		BuiltInRegistries.MOB_EFFECT, id("steadfast"), new MobEffect(MobEffectCategory.BENEFICIAL, 0x9A5CC6) {}
	);
	public static final Holder<Potion> STEADFAST_POTION = Registry.registerForHolder(
		BuiltInRegistries.POTION, id("steadfast"), new Potion("steadfast", new MobEffectInstance(STEADFAST, 3600))
	);
	public static final Holder<Potion> LONG_STEADFAST_POTION = Registry.registerForHolder(
		BuiltInRegistries.POTION, id("long_steadfast"), new Potion("steadfast", new MobEffectInstance(STEADFAST, 9600))
	);

	// 钻石的数值，加上下界合金的击退抗性。
	private static final ArmorMaterial HEAVY = new ArmorMaterial(
		33, Map.of(ArmorType.BOOTS, 3), 10, SoundEvents.ARMOR_EQUIP_NETHERITE, 2.0F, 0.1F,
		TagKey.create(Registries.ITEM, id("repairs_heavy_boots")), ResourceKey.create(EquipmentAssets.ROOT_ID, id("heavy_boots"))
	);
	public static final Item HEAVY_BOOTS = Registry.register(
		BuiltInRegistries.ITEM, id("heavy_boots"),
		new Item(new Item.Properties().humanoidArmor(HEAVY, ArmorType.BOOTS).setId(ResourceKey.create(Registries.ITEM, id("heavy_boots"))))
	);
	public static final Item HEAVY_UPGRADE_TEMPLATE = Registry.register(
		BuiltInRegistries.ITEM, id("heavy_upgrade_smithing_template"),
		new SmithingTemplateItem(
			templateText("applies_to"), templateText("ingredients"), templateText("base_slot_description"), templateText("additions_slot_description"),
			List.of(Identifier.withDefaultNamespace("container/slot/boots")), List.of(Identifier.withDefaultNamespace("container/slot/ingot")),
			new Item.Properties().rarity(Rarity.UNCOMMON).setId(ResourceKey.create(Registries.ITEM, id("heavy_upgrade_smithing_template")))
		)
	);

	private static final int BOOTS_TICKS = 200;

	private GravityLock() {}

	public static void register() {
		CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.COMBAT).register(output -> output.insertAfter(Items.TURTLE_HELMET, HEAVY_BOOTS));
		CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.INGREDIENTS).register(output -> output.insertAfter(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE, HEAVY_UPGRADE_TEMPLATE));
	}

	private static Component templateText(String part) {
		MutableComponent text = Component.translatable(Util.makeDescriptionId("item", id("smithing_template.heavy_upgrade." + part)));
		return part.endsWith("slot_description") ? text : text.withStyle(ChatFormatting.BLUE);
	}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(CubismMod.MOD_ID, path);
	}

	/** 实体的下方随其面区域保持不变时为 true。鞘翅飞行会忽略锁定。 */
	public static boolean locked(Entity entity) {
		return entity instanceof LivingEntity living && living.hasEffect(STEADFAST) && !living.isFallFlying();
	}

	/**
	 * 效果等级 1 到 6 强制的面，或 -1。等级按 {@link Direction#from3DDataValue} 的顺序指定面：
	 * down、up、north、south、west、east。因此 {@code /effect give @s cubism:steadfast
	 * 30 2} 会让玩家保持在 up 面上，无论该面在哪里。等级 0 保持实体当前所在的面。
	 */
	public static int forcedFace(Entity entity) {
		if (!locked(entity)) {
			return -1;
		}
		int amplifier = ((LivingEntity) entity).getEffect(STEADFAST).getAmplifier();
		return amplifier < 1 || amplifier > 6 ? -1 : SeamLayout.indexOf(Direction.from3DDataValue(amplifier - 1));
	}

	/**
	 * 被锁定的实体保持其下方的面，没有锁定时为 -1：即被强制的面，否则为它所在的面区域。
	 * 在太空中，它是实体离开进入太空时所在的面；对于在太空中开始的锁定，则是它下方的面。
	 */
	public static int lockFace(SeamLayout layout, Entity entity) {
		if (!locked(entity)) {
			return -1;
		}
		int forced = forcedFace(entity);
		if (forced >= 0) {
			return forced;
		}
		int region = layout.regionAt(Mth.floor(entity.getX()), Mth.floor(entity.getZ()));
		if (region != SeamLayout.SPACE) {
			return region;
		}
		int left = ((GravityEntityAccess) entity).cubism$spaceFace();
		if (left < 0) {
			Vec3 p = layout.cubeOffset(region, entity.getX(), entity.getY(), entity.getZ());
			left = layout.ownerFace(Mth.floor(p.x), Mth.floor(p.y) + layout.centerY, Mth.floor(p.z));
			((GravityEntityAccess) entity).cubism$setSpaceFace(left);
		}
		return left;
	}

	/**
	 * 当世界底部以下的被锁定实体不得掉出世界时为 true。越过对角线后，被锁定的坠落会沿着下一个面的侧面进行，
	 * 而存储在内部基岩的顶部结束，因此坠落会在该面一半的高度处离开存储范围。它会继续坠落，碰撞仍然读取所经过的
	 * 面的方块（见 {@code BlockCollisionsMixin}）。只有在内部基岩立方体，即核心内，虚空才仍然致死。
	 */
	public static boolean fallsOn(Entity entity) {
		SeamLayout layout = locked(entity) ? SeamLayout.of(entity.level()) : null;
		if (layout == null) {
			return false;
		}
		// 取坐标所在的条带，而不是它的区域：在 z 方向上漂移出区域的坠落仍属于同一个面。
		int face = layout.faceIndexAt(Mth.floor(entity.getX()));
		double cx = Math.abs(entity.getX() - layout.offsetX(face) - 0.5);
		double cy = Math.abs(entity.getY() - layout.centerY - 0.5);
		double cz = Math.abs(entity.getZ() - 0.5);
		return Math.max(cx, Math.max(cy, cz)) > layout.innerBedrockRadius;
	}

	/**
	 * 穿着的重靴会像海龟壳给予水下呼吸那样给予该效果：在两端、每刻、持续 10 秒，这样图标显示正常边框且不会闪烁。
	 * 与海龟壳不同，靴子在被脱下的那一刻就会移除其效果。它们的效果没有粒子，而药水或命令效果有粒子，因此正在生效的药水会保留。
	 */
	public static void tickBoots(Player player) {
		if (player.getItemBySlot(EquipmentSlot.FEET).is(HEAVY_BOOTS)) {
			player.addEffect(new MobEffectInstance(STEADFAST, BOOTS_TICKS, 0, false, false, true));
			return;
		}
		MobEffectInstance effect = player.getEffect(STEADFAST);
		if (effect != null && effect.getAmplifier() == 0 && !effect.isVisible() && !effect.isInfiniteDuration()
			&& effect.getDuration() <= BOOTS_TICKS) {
			player.removeEffect(STEADFAST);
		}
	}
}
