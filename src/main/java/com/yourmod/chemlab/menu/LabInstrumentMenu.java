package com.yourmod.chemlab.menu;

import com.yourmod.chemlab.registry.ModMenus;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.network.NetworkHooks;

import javax.annotation.Nullable;

/**
 * 实验室通用仪器控制与调试菜单：
 * 统一承载所有温控设备、分离纯化装置、真空/气路与分析表征仪器的 UI 界面（同时兼容有/无 BlockEntity 的仪器方块）。
 */
public class LabInstrumentMenu extends AbstractContainerMenu {
    private final BlockPos pos;
    private final Level level;
    private final Block initialBlock;

    public LabInstrumentMenu(int containerId, Inventory playerInv, FriendlyByteBuf extraData) {
        this(containerId, playerInv, extraData.readBlockPos());
    }

    public LabInstrumentMenu(int containerId, Inventory playerInv, BlockPos pos) {
        super(ModMenus.LAB_INSTRUMENT.get(), containerId);
        this.pos = pos.immutable();
        this.level = playerInv.player.level();
        this.initialBlock = this.level.getBlockState(this.pos).getBlock();
    }

    public static void open(ServerPlayer player, BlockPos pos) {
        if (player == null || pos == null) return;
        Component title = player.level().getBlockState(pos).getBlock().getName();
        NetworkHooks.openScreen(player, new SimpleMenuProvider(
                (id, inv, p) -> new LabInstrumentMenu(id, inv, pos),
                title
        ), pos);
    }

    public BlockPos getBlockPos() {
        return pos;
    }

    public Level getLevel() {
        return level;
    }

    public Block getBlock() {
        return level.getBlockState(pos).getBlock();
    }

    @Nullable
    public BlockEntity getBlockEntity() {
        return level.getBlockEntity(pos);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        if (!level.isLoaded(pos)) return false;
        Block cur = level.getBlockState(pos).getBlock();
        if (cur != initialBlock) return false;
        double maxDistSqr = (cur instanceof com.yourmod.chemlab.block.LargeFumeHoodBlock
                || cur instanceof com.yourmod.chemlab.block.NmrSpectrometerBlock) ? 169.0 : 64.0;
        return player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= maxDistSqr;
    }
}
