package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.VacuumPumpBlock;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.menu.VacuumPumpMenu;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.Tag;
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

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 循环水式多用真空泵 BlockEntity（SHZ-D III 型，零 Tick 事件驱动）：
 * - 通过实验室胶皮管与圆底/三颈烧瓶、布氏漏斗抽滤装置、旋转蒸发仪连接，提供多档可控负压
 * - 配合克劳修斯-克拉佩龙方程显著降低溶剂与有机物沸点，驱动低温减压蒸馏、减压抽滤与旋转蒸发
 */
public class VacuumPumpBlockEntity extends BlockEntity implements MenuProvider {
    public static final double[] LEVEL_PRESSURES_PA = {
            40_000.0, // 0: 轻度减压 (40 kPa, -0.061 MPa)
            15_000.0, // 1: 中度减压 (15 kPa, -0.086 MPa)
            5_000.0,  // 2: 标准水泵真空 (5 kPa, -0.096 MPa)
            2_500.0   // 3: 极限循环水真空 (2.5 kPa, -0.099 MPa)
    };
    public static final String[] LEVEL_LABELS = {
            "轻度 40 kPa",
            "中度 15 kPa",
            "标准 5.0 kPa",
            "极限 2.5 kPa"
    };

    private boolean powerOn = false;
    private int vacuumLevel = 2;
    private final Set<BlockPos> linkedTargets = new LinkedHashSet<>();
    private final Set<BlockPos> linkedCoolingTargets = new LinkedHashSet<>();

    public VacuumPumpBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public VacuumPumpBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.VACUUM_PUMP.get(), pos, state);
    }

    public boolean isPowerOn() {
        return powerOn;
    }

    public int getVacuumLevel() {
        return vacuumLevel;
    }

    public double getTargetPressurePa() {
        if (!powerOn) return Mixture.ATM_PRESSURE_PA;
        int lv = Math.max(0, Math.min(vacuumLevel, LEVEL_PRESSURES_PA.length - 1));
        return LEVEL_PRESSURES_PA[lv];
    }

    public double getGaugeMpa() {
        // 真空表读数：负表压 (P - P_atm) / 1e6
        return (getTargetPressurePa() - Mixture.ATM_PRESSURE_PA) / 1_000_000.0;
    }

    public void setPowerOn(boolean powerOn) {
        this.powerOn = powerOn;
        applyAndPushToNeighbors();
    }

    public void setVacuumLevel(int level) {
        this.vacuumLevel = Math.max(0, Math.min(level, LEVEL_PRESSURES_PA.length - 1));
        if (!this.powerOn) this.powerOn = true;
        applyAndPushToNeighbors();
    }

    public void linkTarget(BlockPos targetPos) {
        if (targetPos != null && linkedTargets.add(targetPos.immutable())) {
            setChanged();
            syncToClient();
        }
    }

    public void unlinkTarget(BlockPos targetPos) {
        if (targetPos != null && linkedTargets.remove(targetPos)) {
            setChanged();
            syncToClient();
        }
    }

    public List<BlockPos> getLinkedTargets() {
        return new ArrayList<>(linkedTargets);
    }

    public int getLinkedTargetCount() {
        return linkedTargets.size();
    }

    public void linkCoolingTarget(BlockPos targetPos) {
        if (targetPos != null && linkedCoolingTargets.add(targetPos.immutable())) {
            setChanged();
            syncToClient();
        }
    }

    public void unlinkCoolingTarget(BlockPos targetPos) {
        if (targetPos != null && linkedCoolingTargets.remove(targetPos)) {
            setChanged();
            syncToClient();
        }
    }

    public int getLinkedCoolingTargetCount() {
        return linkedCoolingTargets.size();
    }

    public void pushToLinkedTargets() {
        if (level == null || level.isClientSide) return;
        double pressure = getTargetPressurePa();
        boolean pruned = false;
        var it = linkedTargets.iterator();
        while (it.hasNext()) {
            BlockPos targetPos = it.next();
            if (!ITubingTarget.isWithinRange(worldPosition, targetPos)) {
                it.remove();
                pruned = true;
                continue;
            }
            if (!level.isLoaded(targetPos)) continue;
            if (!(level.getBlockEntity(targetPos) instanceof ITubingTarget target)
                    || !worldPosition.equals(target.getVacuumPumpPos())) {
                it.remove();
                pruned = true;
                continue;
            }
            target.onVacuumPumpUpdated(pressure);
        }
        var cit = linkedCoolingTargets.iterator();
        while (cit.hasNext()) {
            BlockPos targetPos = cit.next();
            if (!ITubingTarget.isWithinRange(worldPosition, targetPos)) {
                cit.remove();
                pruned = true;
                continue;
            }
            if (!level.isLoaded(targetPos)) continue;
            if (!(level.getBlockEntity(targetPos) instanceof ITubingTarget target)
                    || !worldPosition.equals(target.getCoolingWaterPos())) {
                cit.remove();
                pruned = true;
                continue;
            }
            target.onCoolingWaterUpdated(powerOn);
        }
        if (pruned) {
            setChanged();
            syncToClient();
        }
    }

    public int releaseLinkedTargetsOnRemove() {
        if (level == null || level.isClientSide) return 0;
        int disconnected = 0;
        for (BlockPos targetPos : new ArrayList<>(linkedTargets)) {
            if (level.getBlockEntity(targetPos) instanceof ITubingTarget target
                    && worldPosition.equals(target.getVacuumPumpPos())) {
                target.setVacuumPumpPos(null);
                target.onVacuumPumpUpdated(Mixture.ATM_PRESSURE_PA);
                disconnected++;
            }
        }
        linkedTargets.clear();
        for (BlockPos targetPos : new ArrayList<>(linkedCoolingTargets)) {
            if (level.getBlockEntity(targetPos) instanceof ITubingTarget target
                    && worldPosition.equals(target.getCoolingWaterPos())) {
                target.setCoolingWaterPos(null);
                target.onCoolingWaterUpdated(false);
                disconnected++;
            }
        }
        linkedCoolingTargets.clear();
        return disconnected;
    }

    private void syncToClient() {
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }

    private void applyAndPushToNeighbors() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            if (state.hasProperty(VacuumPumpBlock.RUNNING)
                    && state.getValue(VacuumPumpBlock.RUNNING) != powerOn) {
                state = state.setValue(VacuumPumpBlock.RUNNING, powerOn);
                level.setBlock(worldPosition, state, Block.UPDATE_ALL);
            }
            pushToLinkedTargets();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("screen.chemlab.vacuum_pump");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player) {
        return new VacuumPumpMenu(containerId, playerInventory, worldPosition);
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putBoolean("PowerOn", powerOn);
        tag.putInt("VacuumLevel", vacuumLevel);
        ListTag list = new ListTag();
        for (BlockPos p : linkedTargets) {
            list.add(LongTag.valueOf(p.asLong()));
        }
        tag.put("LinkedTargets", list);
        ListTag coolList = new ListTag();
        for (BlockPos p : linkedCoolingTargets) {
            coolList.add(LongTag.valueOf(p.asLong()));
        }
        tag.put("LinkedCoolingTargets", coolList);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        powerOn = tag.getBoolean("PowerOn");
        vacuumLevel = tag.contains("VacuumLevel") ? tag.getInt("VacuumLevel") : 2;
        linkedTargets.clear();
        if (tag.contains("LinkedTargets", Tag.TAG_LIST)) {
            ListTag list = tag.getList("LinkedTargets", Tag.TAG_LONG);
            for (int i = 0; i < list.size(); i++) {
                linkedTargets.add(BlockPos.of(((LongTag) list.get(i)).getAsLong()));
            }
        }
        linkedCoolingTargets.clear();
        if (tag.contains("LinkedCoolingTargets", Tag.TAG_LIST)) {
            ListTag coolList = tag.getList("LinkedCoolingTargets", Tag.TAG_LONG);
            for (int i = 0; i < coolList.size(); i++) {
                linkedCoolingTargets.add(BlockPos.of(((LongTag) coolList.get(i)).getAsLong()));
            }
        }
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
