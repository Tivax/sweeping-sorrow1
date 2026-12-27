package com.sweepingsorrow.client;

import com.sweepingsorrow.SweepingSorrowMod;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.resources.Identifier;

public class SorrowClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR,
                Identifier.fromNamespaceAndPath(SweepingSorrowMod.MOD_ID, "grief_meter"),
                (graphics, tickCounter) -> GriefHud.render(graphics));
    }
}
