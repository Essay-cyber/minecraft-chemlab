package com.yourmod.chemlab.menu;

import com.yourmod.chemlab.registry.ModMenus;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * 实验室通用储物容器菜单（自适应 1 / 2 / 3 行，支持 Shift 快速转移物品）
 */
public class LabStorageMenu extends AbstractContainerMenu {
    private final Container container;
    private final int rows;

    public static LabStorageMenu fromNetwork(int containerId, Inventory playerInv, FriendlyByteBuf extraData) {
        int r = Math.max(1, Math.min(3, extraData.readInt()));
        return new LabStorageMenu(containerId, playerInv, new SimpleContainer(r * 9), r);
    }

    public LabStorageMenu(int containerId, Inventory playerInv, Container container, int rows) {
        super(ModMenus.LAB_STORAGE.get(), containerId);
        this.rows = Math.max(1, Math.min(3, rows));
        this.container = container;
        checkContainerSize(container, this.rows * 9);
        container.startOpen(playerInv.player);

        // 容器槽位
        for (int row = 0; row < this.rows; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(container, col + row * 9, 8 + col * 18, 22 + row * 18));
            }
        }

        // 玩家背包槽位
        int invTop = 22 + this.rows * 18 + 14;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(playerInv, col + row * 9 + 9, 8 + col * 18, invTop + row * 18));
            }
        }

        // 快捷栏槽位
        int hotbarTop = invTop + 58;
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(playerInv, col, 8 + col * 18, hotbarTop));
        }
    }

    public int getRows() {
        return rows;
    }

    @Override
    public boolean stillValid(Player player) {
        return container.stillValid(player);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        ItemStack result = ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (slot != null && slot.hasItem()) {
            ItemStack stack = slot.getItem();
            result = stack.copy();
            int containerSlots = rows * 9;
            if (index < containerSlots) {
                if (!moveItemStackTo(stack, containerSlots, slots.size(), true)) {
                    return ItemStack.EMPTY;
                }
            } else if (!moveItemStackTo(stack, 0, containerSlots, false)) {
                return ItemStack.EMPTY;
            }
            if (stack.isEmpty()) {
                slot.setByPlayer(ItemStack.EMPTY);
            } else {
                slot.setChanged();
            }
        }
        return result;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        container.stopOpen(player);
    }
}
