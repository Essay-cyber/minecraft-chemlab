package com.yourmod.chemlab.menu;

import com.yourmod.chemlab.block.entity.RotaryEvaporatorBlockEntity;
import com.yourmod.chemlab.registry.ModMenus;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;

public class RotaryEvaporatorMenu extends AbstractContainerMenu {
    private final BlockPos blockPos;
    private final Level level;

    public RotaryEvaporatorMenu(int id, Inventory inv, FriendlyByteBuf extra) {
        this(id, inv, extra.readBlockPos());
    }

    public RotaryEvaporatorMenu(int id, Inventory inv, BlockPos pos) {
        super(ModMenus.ROTARY_EVAPORATOR.get(), id);
        this.blockPos = pos;
        this.level = inv.player.level();
    }

    public BlockPos getBlockPos() { return blockPos; }

    @Nullable
    public RotaryEvaporatorBlockEntity getBlockEntity() {
        return level.getBlockEntity(blockPos) instanceof RotaryEvaporatorBlockEntity be ? be : null;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return getBlockEntity() != null
                && player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5, blockPos.getZ() + 0.5) <= 64.0;
    }
}
