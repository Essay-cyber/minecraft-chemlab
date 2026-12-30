package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.ReagentRackBlock;
import com.yourmod.chemlab.menu.LabStorageMenu;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 实验室家具通用零开销储物 BlockEntity：
 * - 实验台抽屉 (9 格 / 1 行)
 * - 桌面双层试剂架 (18 格 / 2 行，放有物品时自动切换可见试剂瓶外观)
 * - 玻璃门试剂柜 (27 格 / 3 行)
 */
public class LabStorageBlockEntity extends RandomizableContainerBlockEntity {
    private final int rows;
    private final String translationKey;
    private NonNullList<ItemStack> items;

    public LabStorageBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, int rows, String translationKey) {
        super(type, pos, state);
        this.rows = Math.max(1, Math.min(3, rows));
        this.translationKey = translationKey;
        this.items = NonNullList.withSize(this.rows * 9, ItemStack.EMPTY);
    }

    public static LabStorageBlockEntity createBench(BlockPos pos, BlockState state) {
        return new LabStorageBlockEntity(ModBlockEntities.LAB_BENCH.get(), pos, state, 1, "screen.chemlab.lab_bench");
    }

    public static LabStorageBlockEntity createRack(BlockPos pos, BlockState state) {
        return new LabStorageBlockEntity(ModBlockEntities.REAGENT_RACK.get(), pos, state, 2, "screen.chemlab.reagent_rack");
    }

    public static LabStorageBlockEntity createCabinet(BlockPos pos, BlockState state) {
        return new LabStorageBlockEntity(ModBlockEntities.REAGENT_CABINET.get(), pos, state, 3, "screen.chemlab.reagent_cabinet");
    }

    public int getRows() {
        return rows;
    }

    @Override
    public int getContainerSize() {
        return rows * 9;
    }

    @Override
    protected NonNullList<ItemStack> getItems() {
        return items;
    }

    @Override
    protected void setItems(NonNullList<ItemStack> items) {
        this.items = items;
        updateHasItemsState();
    }

    @Override
    public void setChanged() {
        super.setChanged();
        updateHasItemsState();
    }

    private void updateHasItemsState() {
        if (level == null || level.isClientSide) return;
        BlockState state = getBlockState();
        if (!state.hasProperty(ReagentRackBlock.HAS_ITEMS)) return;
        boolean hasAny = false;
        for (ItemStack s : items) {
            if (!s.isEmpty()) {
                hasAny = true;
                break;
            }
        }
        if (state.getValue(ReagentRackBlock.HAS_ITEMS) != hasAny) {
            level.setBlock(worldPosition, state.setValue(ReagentRackBlock.HAS_ITEMS, hasAny), Block.UPDATE_ALL);
        }
    }

    @Override
    protected Component getDefaultName() {
        return Component.translatable(translationKey);
    }

    @Override
    protected AbstractContainerMenu createMenu(int containerId, Inventory playerInv) {
        return new LabStorageMenu(containerId, playerInv, this, rows);
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        if (!trySaveLootTable(tag)) {
            ContainerHelper.saveAllItems(tag, items);
        }
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        items = NonNullList.withSize(getContainerSize(), ItemStack.EMPTY);
        if (!tryLoadLootTable(tag)) {
            ContainerHelper.loadAllItems(tag, items);
        }
    }
}
