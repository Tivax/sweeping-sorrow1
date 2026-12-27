package com.sweepingsorrow;

import net.fabricmc.api.ModInitializer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ToolMaterial;
import net.minecraft.world.item.component.ItemLore;

import java.util.List;

public class SweepingSorrowMod implements ModInitializer {
    public static final String MOD_ID = "sweeping_sorrow";

    public static final ResourceKey<Item> ITEM_KEY =
            ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(MOD_ID, "sweeping_sorrow"));

    public static Item SWEEPING_SORROW;
    public static SoundEvent SLASH;

    @Override
    public void onInitialize() {
        Identifier slashId = Identifier.fromNamespaceAndPath(MOD_ID, "slash");
        SLASH = Registry.register(BuiltInRegistries.SOUND_EVENT, slashId, SoundEvent.createVariableRangeEvent(slashId));

        // Same base stats and enchantability as a netherite sword (8 damage, 1.6 attack speed, 2031 durability, enchantability 15).
        Item.Properties props = new Item.Properties()
                .setId(ITEM_KEY)
                .sword(ToolMaterial.NETHERITE, 3.0F, -2.4F)
                .fireResistant()
                .component(DataComponents.LORE, new ItemLore(List.of(
                        Component.literal("Grief Meter: chain critical hits for +5% damage each (max +25%).").withStyle(ChatFormatting.GRAY),
                        Component.literal("A normal hit resets it.").withStyle(ChatFormatting.DARK_GRAY),
                        Component.literal("Sneak + right-click: Sorrow Returned (10s, 25s cooldown).").withStyle(ChatFormatting.WHITE),
                        Component.literal("Damage you take is dealt back to its source.").withStyle(ChatFormatting.DARK_GRAY),
                        Component.literal("Sweeping Edge V is built in.").withStyle(ChatFormatting.GRAY)
                )));

        SWEEPING_SORROW = Registry.register(BuiltInRegistries.ITEM, ITEM_KEY, new SweepingSorrowItem(props));
        Sorrow.register();
    }
}
