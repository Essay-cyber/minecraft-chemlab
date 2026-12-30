package com.yourmod.chemlab.menu;

import com.yourmod.chemlab.block.entity.ThreeNeckFlaskBlockEntity;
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

public class ThreeNeckFlaskMenu extends AbstractContainerMenu {
    private final BlockPos blockPos;
    private final Level level;
    private final ContainerLevelAccess access;

    public ThreeNeckFlaskMenu(int containerId, Inventory playerInv, FriendlyByteBuf extraData) {
        this(containerId, playerInv, extraData.readBlockPos());
    }

    public ThreeNeckFlaskMenu(int containerId, Inventory playerInv, BlockPos blockPos) {
        super(ModMenus.THREE_NECK_FLASK.get(), containerId);
        this.blockPos = blockPos;
        this.level = playerInv.player.level();
        this.access = ContainerLevelAccess.create(this.level, blockPos);
    }

    public BlockPos getBlockPos() {
        return blockPos;
    }

    @Nullable
    public ThreeNeckFlaskBlockEntity getBlockEntity() {
        if (level.getBlockEntity(blockPos) instanceof ThreeNeckFlaskBlockEntity be) {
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
        return stillValid(access, player, ModBlocks.THREE_NECK_FLASK.get());
    }
}
