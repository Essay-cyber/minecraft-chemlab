package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.ThreeNeckFlaskBlock;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.CondenserType;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.menu.ThreeNeckFlaskMenu;
import com.yourmod.chemlab.registry.ModBlockEntities;
import com.yourmod.chemlab.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * 三颈圆底烧瓶 BlockEntity（继承圆底烧瓶全部热力学/搅拌/反应/减压蒸馏引擎）：
 * - 左口：支持装配恒压滴液漏斗（可控匀速缓慢滴加试剂防爆冲）或磨口玻璃塞
 * - 中口：支持装配直形/球形/蛇形冷凝管、磨口蒸馏头或玻璃塞
 * - 右口：支持装配磨口玻璃塞或对接相邻循环水真空泵
 */
public class ThreeNeckFlaskBlockEntity extends ReactionFlaskBlockEntity {
    public static final double[] DRIP_RATES_MOL_S = {0.0, 0.02, 0.06, 0.15};
    public static final String[] DRIP_RATE_LABELS = {"停止", "慢滴 0.02/s", "中滴 0.06/s", "快滴 0.15/s"};

    public enum SideAttachment {
        NONE("none", "敞口"),
        STOPPER("stopper", "玻璃塞"),
        DROPPING_FUNNEL("dropping_funnel", "恒压滴液漏斗");

        private final String id;
        private final String nameZh;

        SideAttachment(String id, String nameZh) {
            this.id = id;
            this.nameZh = nameZh;
        }

        public String getId() {
            return id;
        }

        public String getNameZh() {
            return nameZh;
        }

        public boolean isPresent() {
            return this != NONE;
        }

        public ItemStack toItemStack() {
            return switch (this) {
                case STOPPER -> new ItemStack(ModItems.GLASS_STOPPER.get());
                case DROPPING_FUNNEL -> new ItemStack(ModItems.DROPPING_FUNNEL.get());
                case NONE -> ItemStack.EMPTY;
            };
        }

        public static SideAttachment byId(@Nullable String id) {
            if (id == null || id.isBlank()) return NONE;
            String lower = id.toLowerCase(Locale.ROOT);
            for (SideAttachment a : values()) {
                if (a.id.equals(lower)) return a;
            }
            return NONE;
        }
    }

    private SideAttachment leftAttachment = SideAttachment.NONE;
    private SideAttachment rightAttachment = SideAttachment.NONE;

    public ThreeNeckFlaskBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public ThreeNeckFlaskBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.THREE_NECK_FLASK.get(), pos, state);
    }

    @Override
    protected boolean hasSubClassPendingWork() {
        return false;
    }

    @Override
    protected boolean tickSubClass(ServerLevel level, BlockPos pos) {
        return false;
    }

    @Override
    protected boolean hasOpenSidePort() {
        return !leftAttachment.isPresent() || !rightAttachment.isPresent();
    }

    @Override
    public boolean isEffectivelySealed() {
        return sealed || (condenserType.isStopper()
                && leftAttachment.isPresent()
                && rightAttachment.isPresent());
    }

    /** 三颈烧瓶多口设计：最多可同时连接 3 个高压气体钢瓶 */
    @Override
    public int getMaxGasCylinders() {
        return 3;
    }

    @Override
    protected void updateCondenserBlockState() {
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            if (state.hasProperty(ThreeNeckFlaskBlock.CONDENSER)
                    && state.getValue(ThreeNeckFlaskBlock.CONDENSER) != condenserType) {
                level.setBlock(worldPosition, state.setValue(ThreeNeckFlaskBlock.CONDENSER, condenserType), Block.UPDATE_ALL);
            }
        }
    }

    public SideAttachment getLeftAttachment() {
        return leftAttachment;
    }

    public SideAttachment getRightAttachment() {
        return rightAttachment;
    }

    @Override
    public boolean hasDroppingFunnel() {
        return leftAttachment == SideAttachment.DROPPING_FUNNEL || super.hasDroppingFunnel();
    }

    public SideAttachment setLeftAttachment(SideAttachment next) {
        SideAttachment prev = this.leftAttachment;
        this.leftAttachment = next == null ? SideAttachment.NONE : next;
        if (!hasDroppingFunnel()) {
            this.dripRateLevel = 0;
            this.dropperMixture.clear();
        }
        recomputeDropperColor();
        syncToClient();
        return prev;
    }

    public SideAttachment setRightAttachment(SideAttachment next) {
        SideAttachment prev = this.rightAttachment;
        this.rightAttachment = next == null ? SideAttachment.NONE : next;
        syncToClient();
        return prev;
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("screen.chemlab.three_neck_flask");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player) {
        return new ThreeNeckFlaskMenu(containerId, playerInventory, worldPosition);
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putString("LeftAttach", leftAttachment.getId());
        tag.putString("RightAttach", rightAttachment.getId());
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        leftAttachment = SideAttachment.byId(tag.getString("LeftAttach"));
        rightAttachment = SideAttachment.byId(tag.getString("RightAttach"));
    }
}
