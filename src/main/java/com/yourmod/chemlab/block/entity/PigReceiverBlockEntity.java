package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.PigReceiverBlock;
import com.yourmod.chemlab.core.chemistry.UnstableSpeciesHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.menu.PigReceiverMenu;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;

/**
 * 三口真空分馏接收器（猪头接收器 / Cow Receiver）BlockEntity：
 * - 内置 3 个独立圆底分馏接收瓶（#1 前馏分 / #2 主馏分 / #3 高沸点尾馏分）
 * - 支持全程【不断真空】一键旋转切换接收瓶，完美实现减压分馏分段收集
 * - 实现 ITubingTarget，可直接接入循环水真空泵或减压冷阱，并将负压自动传导至上游蒸馏烧瓶
 */
public class PigReceiverBlockEntity extends BlockEntity implements MenuProvider, ITubingTarget {
    public static final int SLOT_COUNT = 3;
    public static final String[] SLOT_NAMES = {"#1 前馏分瓶", "#2 主馏分瓶", "#3 尾馏分瓶"};

    private final Mixture[] flasks = {new Mixture(), new Mixture(), new Mixture()};
    private final int[] cachedColors = {0xDDEEFF, 0xDDEEFF, 0xDDEEFF};
    private int activeSlot = 0;

    @Nullable
    private BlockPos linkedSourcePos = null;
    @Nullable
    private BlockPos vacuumPumpPos = null;
    private double vacuumPressurePa = Mixture.ATM_PRESSURE_PA;

    public PigReceiverBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public PigReceiverBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.PIG_RECEIVER.get(), pos, state);
    }

    public int getActiveSlot() {
        return activeSlot;
    }

    public Mixture getSlotMixture(int slot) {
        int idx = Math.max(0, Math.min(SLOT_COUNT - 1, slot));
        return flasks[idx];
    }

    public int getSlotColor(int slot) {
        int idx = Math.max(0, Math.min(SLOT_COUNT - 1, slot));
        return cachedColors[idx];
    }

    @Nullable
    public BlockPos getLinkedSourcePos() {
        return linkedSourcePos;
    }

    public double getVacuumPressurePa() {
        return vacuumPressurePa;
    }

    public boolean isUnderVacuum() {
        return vacuumPressurePa < Mixture.ATM_PRESSURE_PA - 1000.0;
    }

    public boolean hasVacuumTubing() {
        return vacuumPumpPos != null;
    }

    /** 不断真空旋转切换当前承接馏分的接收瓶（0 / 1 / 2） */
    public void setActiveSlot(int slot) {
        int next = Math.floorMod(slot, SLOT_COUNT);
        if (this.activeSlot != next) {
            this.activeSlot = next;
            syncToClient();
        }
    }

    public void cycleActiveSlot() {
        setActiveSlot((activeSlot + 1) % SLOT_COUNT);
    }

    /** 接收来自上游蒸馏烧瓶的冷凝馏分，自动滴入当前激活的接收瓶（拦截不可分离不稳定物种） */
    public void receiveDistillate(String smiles, double moles, BlockPos sourcePos) {
        if (smiles == null || smiles.isBlank() || moles <= Mixture.EPSILON_MOLES) return;
        if (!UnstableSpeciesHelper.isDistillationOrTrapAllowed(smiles)) return;
        flasks[activeSlot].addSpecies(smiles, moles, Mixture.ROOM_TEMP_K);
        if (sourcePos != null) {
            this.linkedSourcePos = sourcePos.immutable();
            orientToward(sourcePos);
        }
        recomputeColors();
        syncToClient();
    }

    /** 提取指定槽位接收瓶的全部馏分 */
    public Mixture extractSlot(int slot) {
        int idx = Math.max(0, Math.min(SLOT_COUNT - 1, slot));
        Mixture src = flasks[idx];
        Mixture copy = new Mixture();
        for (var e : src.getMolesView().entrySet()) {
            copy.addSpecies(e.getKey(), e.getValue(), Mixture.ROOM_TEMP_K);
        }
        src.clear();
        recomputeColors();
        syncToClient();
        return copy;
    }

    public void clearSlot(int slot) {
        int idx = Math.max(0, Math.min(SLOT_COUNT - 1, slot));
        if (!flasks[idx].isEmpty()) {
            flasks[idx].clear();
            recomputeColors();
            syncToClient();
        }
    }

    /** 自动搜寻相邻 1~2 格（同层 / 高一层 / 低一层）的蒸馏烧瓶 */
    @Nullable
    public BlockPos refreshLinkedSource() {
        if (level == null) return null;
        BlockPos found = null;
        for (int dist = 1; dist <= 2 && found == null; dist++) {
            for (int dy : new int[]{0, 1, -1}) {
                for (Direction dir : Direction.Plane.HORIZONTAL) {
                    BlockPos p = worldPosition.relative(dir, dist).above(dy);
                    if (level.getBlockEntity(p) instanceof ReactionFlaskBlockEntity flask
                            && flask.canConnectDistillationReceiverAt(worldPosition)
                            && flask.isPrimaryDistillationReceiver(worldPosition)) {
                        found = p.immutable();
                        break;
                    }
                }
                if (found != null) break;
            }
        }
        boolean changed = (found == null ? linkedSourcePos != null : !found.equals(linkedSourcePos));
        this.linkedSourcePos = found;
        if (found != null) {
            orientToward(found);
            if (level.getBlockEntity(found) instanceof ReactionFlaskBlockEntity flask && !flask.hasVacuumTubing()) {
                flask.onVacuumPumpUpdated(vacuumPressurePa);
            }
        }
        if (changed) syncToClient();
        return found;
    }

    private void orientToward(BlockPos targetPos) {
        if (level == null || level.isClientSide) return;
        int dx = targetPos.getX() - worldPosition.getX();
        int dz = targetPos.getZ() - worldPosition.getZ();
        Direction dir = null;
        if (Math.abs(dx) >= Math.abs(dz) && dx != 0) {
            dir = dx > 0 ? Direction.EAST : Direction.WEST;
        } else if (dz != 0) {
            dir = dz > 0 ? Direction.SOUTH : Direction.NORTH;
        }
        if (dir != null) {
            BlockState state = getBlockState();
            if (state.hasProperty(PigReceiverBlock.FACING) && state.getValue(PigReceiverBlock.FACING) != dir) {
                level.setBlock(worldPosition, state.setValue(PigReceiverBlock.FACING, dir), Block.UPDATE_ALL);
            }
        }
    }

    public void recomputeColors() {
        for (int i = 0; i < SLOT_COUNT; i++) {
            cachedColors[i] = flasks[i].computeBlendedColor(smiles ->
                    ChemDatabase.getInstance().getCompound(smiles)
                            .map(CompoundInfo::colorRgb)
                            .orElse(0xDDEEFF)
            );
        }
    }

    public void syncToClient() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    // ==================== ITubingTarget ====================

    @Override
    public boolean acceptsVacuumTubing() {
        return true;
    }

    @Override
    public boolean acceptsCoolingWaterTubing() {
        return false;
    }

    @Nullable
    @Override
    public BlockPos getVacuumPumpPos() {
        return vacuumPumpPos;
    }

    @Override
    public void setVacuumPumpPos(@Nullable BlockPos pumpPos) {
        this.vacuumPumpPos = pumpPos != null ? pumpPos.immutable() : null;
        if (this.vacuumPumpPos == null) {
            onVacuumPumpUpdated(Mixture.ATM_PRESSURE_PA);
        }
        syncToClient();
    }

    @Nullable
    @Override
    public BlockPos getCoolingWaterPos() {
        return null;
    }

    @Override
    public void setCoolingWaterPos(@Nullable BlockPos waterPos) {
    }

    @Override
    public void onVacuumPumpUpdated(double pressurePa) {
        double clamped = Math.max(50.0, Math.min(pressurePa, Mixture.ATM_PRESSURE_PA));
        this.vacuumPressurePa = clamped;
        if (level != null && !level.isClientSide) {
            BlockPos src = linkedSourcePos != null ? linkedSourcePos : refreshLinkedSource();
            if (src != null && level.getBlockEntity(src) instanceof ReactionFlaskBlockEntity flask && !flask.hasVacuumTubing()) {
                flask.onVacuumPumpUpdated(clamped);
            }
        }
        syncToClient();
    }

    @Override
    public void validateTubingLinks() {
        if (level == null || level.isClientSide) return;
        if (vacuumPumpPos != null) {
            if (!ITubingTarget.isWithinRange(worldPosition, vacuumPumpPos)) {
                vacuumPumpPos = null;
                onVacuumPumpUpdated(Mixture.ATM_PRESSURE_PA);
            } else if (level.isLoaded(vacuumPumpPos)) {
                if (!ITubingTarget.isVacuumSource(level, vacuumPumpPos)) {
                    vacuumPumpPos = null;
                    onVacuumPumpUpdated(Mixture.ATM_PRESSURE_PA);
                } else {
                    onVacuumPumpUpdated(ITubingTarget.getVacuumSourcePressurePa(level, vacuumPumpPos));
                }
            }
        }
        refreshLinkedSource();
    }

    @Override
    public int disconnectAllTubing() {
        int count = 0;
        if (vacuumPumpPos != null) {
            ITubingTarget.unlinkFromVacuumSource(level, vacuumPumpPos, worldPosition);
            vacuumPumpPos = null;
            onVacuumPumpUpdated(Mixture.ATM_PRESSURE_PA);
            count++;
        }
        if (count > 0) syncToClient();
        return count;
    }

    @Override
    public AABB getRenderBoundingBox() {
        AABB box = new AABB(worldPosition.offset(-2, -1, -2), worldPosition.offset(3, 3, 3));
        if (linkedSourcePos != null) box = box.minmax(new AABB(linkedSourcePos).inflate(0.5));
        if (vacuumPumpPos != null) box = box.minmax(new AABB(vacuumPumpPos).inflate(0.5));
        return box;
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("screen.chemlab.pig_receiver");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player) {
        return new PigReceiverMenu(containerId, playerInventory, worldPosition);
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putInt("ActiveSlot", activeSlot);
        for (int i = 0; i < SLOT_COUNT; i++) {
            tag.put("Flask" + i, flasks[i].saveToTag());
            tag.putInt("Color" + i, cachedColors[i]);
        }
        tag.putDouble("VacuumPa", vacuumPressurePa);
        if (linkedSourcePos != null) tag.putLong("LinkedSourcePos", linkedSourcePos.asLong());
        if (vacuumPumpPos != null) tag.putLong("VacuumPumpPos", vacuumPumpPos.asLong());
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        activeSlot = Math.max(0, Math.min(SLOT_COUNT - 1, tag.getInt("ActiveSlot")));
        for (int i = 0; i < SLOT_COUNT; i++) {
            if (tag.contains("Flask" + i)) flasks[i].loadFromTag(tag.getCompound("Flask" + i));
            else flasks[i].clear();
            cachedColors[i] = tag.contains("Color" + i) ? tag.getInt("Color" + i) : 0xDDEEFF;
        }
        vacuumPressurePa = tag.contains("VacuumPa") ? tag.getDouble("VacuumPa") : Mixture.ATM_PRESSURE_PA;
        linkedSourcePos = tag.contains("LinkedSourcePos") ? BlockPos.of(tag.getLong("LinkedSourcePos")) : null;
        vacuumPumpPos = tag.contains("VacuumPumpPos") ? BlockPos.of(tag.getLong("VacuumPumpPos")) : null;
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
