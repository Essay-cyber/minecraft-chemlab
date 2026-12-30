package com.yourmod.chemlab.menu;

import com.yourmod.chemlab.block.entity.HeatingMantleBlockEntity;
import com.yourmod.chemlab.registry.ModBlocks;
import com.yourmod.chemlab.registry.ModMenus;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;

public class HeatingMantleMenu extends AbstractContainerMenu {
    private final BlockPos blockPos;
    private final Level level;
    private final ContainerLevelAccess access;

    public HeatingMantleMenu(int containerId, Inventory playerInv, FriendlyByteBuf extraData) {
        this(containerId, playerInv, extraData.readBlockPos());
    }

    public HeatingMantleMenu(int containerId, Inventory playerInv, BlockPos blockPos) {
        super(ModMenus.HEATING_MANTLE.get(), containerId);
        this.blockPos = blockPos;
        this.level = playerInv.player.level();
        this.access = ContainerLevelAccess.create(this.level, blockPos);
    }

    public BlockPos getBlockPos() {
        return blockPos;
    }

    @Nullable
    public HeatingMantleBlockEntity getBlockEntity() {
        if (level.getBlockEntity(blockPos) instanceof HeatingMantleBlockEntity be) {
            return be;
        }
        return null;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(access, player, ModBlocks.HEATING_MANTLE.get());
    }
}
