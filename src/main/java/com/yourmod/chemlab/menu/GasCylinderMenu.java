package com.yourmod.chemlab.menu;

import com.yourmod.chemlab.block.entity.GasCylinderBlockEntity;
import com.yourmod.chemlab.registry.ModMenus;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;

public class GasCylinderMenu extends AbstractContainerMenu {
    private final BlockPos blockPos;
    private final Level level;

    public GasCylinderMenu(int containerId, Inventory playerInv, FriendlyByteBuf extraData) {
        this(containerId, playerInv, extraData.readBlockPos());
    }

    public GasCylinderMenu(int containerId, Inventory playerInv, BlockPos pos) {
        super(ModMenus.GAS_CYLINDER.get(), containerId);
        this.blockPos = pos;
        this.level = playerInv.player.level();
    }

    public BlockPos getBlockPos() {
        return blockPos;
    }

    @Nullable
    public GasCylinderBlockEntity getBlockEntity() {
        return level.getBlockEntity(blockPos) instanceof GasCylinderBlockEntity be ? be : null;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return getBlockEntity() != null
                && player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 1.0, blockPos.getZ() + 0.5) <= 64.0;
    }
}
