package com.sweepingsorrow;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** Sneak + right-click: Sorrow Returned. */
public class SweepingSorrowItem extends Item {
    private static final int COOLDOWN_TICKS = 20 * 25; // 25 seconds

    public SweepingSorrowItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (!player.isShiftKeyDown()) return InteractionResult.PASS;
        if (level instanceof ServerLevel serverLevel && player instanceof ServerPlayer sp) {
            Sorrow.activateReflect(serverLevel, sp);
            ItemStack stack = player.getItemInHand(hand);
            player.getCooldowns().addCooldown(stack, COOLDOWN_TICKS);
        }
        return InteractionResult.SUCCESS;
    }
}
