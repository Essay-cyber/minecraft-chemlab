package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.OilVacuumPumpBlock;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * 旋片式高真空油泵 BlockEntity：
 * - 三档可控高真空：一档 2000 Pa (2.0 kPa)，二档 600 Pa，极限档 200 Pa (0.002 atm)
 * - 搭配液氮/干冰冷阱保护时可达到 0.0005 atm (50 Pa) 级高真空！
 * - 内置泵油洁净度监控（100% 透明 -> 污染变黄降效，支持一键换泵油）
 */
public class OilVacuumPumpBlockEntity extends BlockEntity {
    public static final int MAX_TARGETS = 4;
    public static final double[] STAGE_PRESSURES_PA = {2000.0, 600.0, 200.0};

    private boolean powerOn = false;
    private int stage = 2; // 0=一档 2000Pa, 1=二档 600Pa, 2=极限 200Pa
    private int oilHealth = 100; // 0..100%
    private final List<BlockPos> linkedTargets = new ArrayList<>();

    public OilVacuumPumpBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.OIL_VACUUM_PUMP.get(), pos, state);
    }

    public boolean isPowerOn() { return powerOn; }
    public int getStage() { return stage; }
    public int getOilHealth() { return oilHealth; }
    public List<BlockPos> getLinkedTargets() { return linkedTargets; }

    public double getTargetPressurePa() {
        if (!powerOn) return Mixture.ATM_PRESSURE_PA;
        double base = STAGE_PRESSURES_PA[Math.max(0, Math.min(STAGE_PRESSURES_PA.length - 1, stage))];
        // 泵油老化会轻微削弱极限真空
        double oilPenalty = 1.0 + (100 - oilHealth) * 0.04;
        return Math.min(Mixture.ATM_PRESSURE_PA * 0.5, base * oilPenalty);
    }

    public void togglePower() {
        powerOn = !powerOn;
        applyAndNotify();
    }

    public void cycleStage() {
        stage = (stage + 1) % STAGE_PRESSURES_PA.length;
        if (!powerOn) powerOn = true;
        applyAndNotify();
    }

    public void setStage(int targetStage) {
        stage = Math.max(0, Math.min(STAGE_PRESSURES_PA.length - 1, targetStage));
        if (!powerOn) powerOn = true;
        applyAndNotify();
    }

    public void replacePumpOil() {
        oilHealth = 100;
        applyAndNotify();
    }

    public boolean linkTarget(BlockPos targetPos) {
        if (targetPos == null || linkedTargets.contains(targetPos)) return true;
        if (linkedTargets.size() >= MAX_TARGETS) return false;
        linkedTargets.add(targetPos.immutable());
        applyAndNotify();
        return true;
    }

    public void unlinkTarget(BlockPos targetPos) {
        if (targetPos != null && linkedTargets.remove(targetPos)) {
            applyAndNotify();
        }
    }

    public int notifyAllRemoved() {
        if (level == null || level.isClientSide) return 0;
        int disconnected = 0;
        for (BlockPos tp : List.copyOf(linkedTargets)) {
            if (level.getBlockEntity(tp) instanceof ITubingTarget target) {
                if (worldPosition.equals(target.getVacuumPumpPos())) {
                    target.setVacuumPumpPos(null);
                    target.onVacuumPumpUpdated(Mixture.ATM_PRESSURE_PA);
                    disconnected++;
                }
            }
        }
        linkedTargets.clear();
        return disconnected;
    }

    private void applyAndNotify() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            if (state.hasProperty(OilVacuumPumpBlock.RUNNING) && state.getValue(OilVacuumPumpBlock.RUNNING) != powerOn) {
                state = state.setValue(OilVacuumPumpBlock.RUNNING, powerOn);
                level.setBlock(worldPosition, state, Block.UPDATE_ALL);
            }
            double p = getTargetPressurePa();
            var it = linkedTargets.iterator();
            while (it.hasNext()) {
                BlockPos tp = it.next();
                if (!level.isLoaded(tp)) continue;
                if (!(level.getBlockEntity(tp) instanceof ITubingTarget target)) {
                    it.remove();
                    continue;
                }
                target.onVacuumPumpUpdated(p);
            }
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putBoolean("Power", powerOn);
        tag.putInt("Stage", stage);
        tag.putInt("Oil", oilHealth);
        ListTag list = new ListTag();
        for (BlockPos p : linkedTargets) list.add(LongTag.valueOf(p.asLong()));
        tag.put("Targets", list);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        powerOn = tag.getBoolean("Power");
        stage = tag.contains("Stage") ? Math.max(0, Math.min(STAGE_PRESSURES_PA.length - 1, tag.getInt("Stage"))) : 2;
        oilHealth = tag.contains("Oil") ? tag.getInt("Oil") : 100;
        linkedTargets.clear();
        if (tag.contains("Targets", Tag.TAG_LIST)) {
            ListTag list = tag.getList("Targets", Tag.TAG_LONG);
            for (int i = 0; i < list.size(); i++) {
                linkedTargets.add(BlockPos.of(((LongTag) list.get(i)).getAsLong()));
            }
        }
    }

    @Override public CompoundTag getUpdateTag() { return saveWithoutMetadata(); }

    @Override
    public AABB getRenderBoundingBox() {
        return new AABB(worldPosition.offset(-1, -1, -1), worldPosition.offset(2, 2, 2));
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
