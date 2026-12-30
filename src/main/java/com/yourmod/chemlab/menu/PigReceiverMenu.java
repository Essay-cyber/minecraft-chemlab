package com.yourmod.chemlab.menu;

import com.yourmod.chemlab.block.entity.PigReceiverBlockEntity;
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

/**
 * 三口猪头真空分馏接收器菜单
 */
public class PigReceiverMenu extends AbstractContainerMenu {
    private final BlockPos blockPos;
    private final Level level;
    private final ContainerLevelAccess access;

    public PigReceiverMenu(int containerId, Inventory playerInv, FriendlyByteBuf extraData) {
        this(containerId, playerInv, extraData.readBlockPos());
    }

    public PigReceiverMenu(int containerId, Inventory playerInv, BlockPos pos) {
        super(ModMenus.PIG_RECEIVER.get(), containerId);
        this.blockPos = pos;
        this.level = playerInv.player.level();
        this.access = ContainerLevelAccess.create(this.level, pos);
    }

    public BlockPos getBlockPos() {
        return blockPos;
    }

    @Nullable
    public PigReceiverBlockEntity getBlockEntity() {
        if (level.getBlockEntity(blockPos) instanceof PigReceiverBlockEntity be) {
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
        return stillValid(access, player, ModBlocks.PIG_RECEIVER.get());
    }
}
