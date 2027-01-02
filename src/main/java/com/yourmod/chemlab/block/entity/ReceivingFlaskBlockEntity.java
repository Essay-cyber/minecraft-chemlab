package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.ReceivingFlaskBlock;
import com.yourmod.chemlab.core.chemistry.UnstableSpeciesHelper;
import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.CondenserType;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;

/**
 * 蒸馏接收瓶 BlockEntity：
 * - 装配【蒸馏接收管（牛角管）】后，自动承接相邻（同层或高一层）蒸馏烧瓶蒸出的馏分
 * - 瓶内液面与混合颜色实时同步客户端 3D 渲染
 * - 装配牛角管后支持通过真空支管连接循环水真空泵，将负压同步传导至上游蒸馏烧瓶
 */
public class ReceivingFlaskBlockEntity extends BlockEntity implements ITubingTarget {
    private final Mixture contents = new Mixture();
    private boolean hasAdapter = false;
    private int cachedLiquidColor = 0xDDEEFF;
    @Nullable
    private BlockPos linkedSourcePos = null;
    @Nullable
    private BlockPos vacuumPumpPos = null;
    private double vacuumPressurePa = Mixture.ATM_PRESSURE_PA;

    public ReceivingFlaskBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public ReceivingFlaskBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.RECEIVING_FLASK.get(), pos, state);
    }

    public Mixture getContents() {
        return contents;
    }

    public boolean isEmpty() {
        return contents.isEmpty();
    }

    public boolean hasAdapter() {
        return hasAdapter;
    }

    public int getCachedLiquidColor() {
        return cachedLiquidColor;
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

    public void setHasAdapter(boolean hasAdapter) {
        BlockPos oldSrc = this.linkedSourcePos;
        this.hasAdapter = hasAdapter;
        if (!hasAdapter) {
            this.linkedSourcePos = null;
            if (vacuumPumpPos != null) {
                disconnectAllTubing();
            }
        } else {
            refreshLinkedSource();
        }
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            if (state.hasProperty(ReceivingFlaskBlock.HAS_ADAPTER)
                    && state.getValue(ReceivingFlaskBlock.HAS_ADAPTER) != hasAdapter) {
                level.setBlock(worldPosition, state.setValue(ReceivingFlaskBlock.HAS_ADAPTER, hasAdapter), Block.UPDATE_ALL);
            }
            if (oldSrc != null && level.getBlockEntity(oldSrc) instanceof ReactionFlaskBlockEntity oldFlask) {
                oldFlask.notifyNearbyReceivingFlasks();
            }
            if (linkedSourcePos != null && !linkedSourcePos.equals(oldSrc)
                    && level.getBlockEntity(linkedSourcePos) instanceof ReactionFlaskBlockEntity newFlask) {
                newFlask.notifyNearbyReceivingFlasks();
            }
        }
        syncToClient();
    }

    /** 接收来自上游蒸馏烧瓶的一份冷凝馏分（拦截不可分离不稳定物种） */
    public void receiveDistillate(String smiles, double moles, BlockPos sourcePos) {
        if (smiles == null || smiles.isBlank() || moles <= Mixture.EPSILON_MOLES) return;
        if (!UnstableSpeciesHelper.isDistillationOrTrapAllowed(smiles)) return;
        contents.addSpecies(smiles, moles, Mixture.ROOM_TEMP_K);
        if (sourcePos != null) {
            this.linkedSourcePos = sourcePos.immutable();
            orientToward(sourcePos);
        }
        recomputeLiquidColor();
        syncToClient();
    }

    /** 清空并返回全部馏分的拷贝（用于装入试剂瓶） */
    public Mixture extractAllContents() {
        Mixture copy = new Mixture();
        copy.setTemperatureK(contents.getTemperatureK());
        for (var e : contents.getMolesView().entrySet()) {
            copy.addSpecies(e.getKey(), e.getValue(), contents.getTemperatureK());
        }
        contents.clear();
        recomputeLiquidColor();
        syncToClient();
        return copy;
    }

    /** 自动搜寻 1~2 格（同层或高低一层）蒸馏支臂正对本瓶且唯一匹配的蒸馏烧瓶并建立桥接 */
    @Nullable
    public BlockPos refreshLinkedSource() {
        if (level == null || !hasAdapter) {
            linkedSourcePos = null;
            return null;
        }
        BlockPos found = null;
        int[] dyOrder = {0, 1, -1};
        for (int dist = 1; dist <= 2 && found == null; dist++) {
            for (int dy : dyOrder) {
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
            // 若本接收管已接真空泵，同步将负压传导至上游蒸馏烧瓶
            if (level.getBlockEntity(found) instanceof ReactionFlaskBlockEntity flask && !flask.hasVacuumTubing()) {
                flask.onVacuumPumpUpdated(vacuumPressurePa);
            }
        }
        if (changed) {
            syncToClient();
        }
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
            if (state.hasProperty(ReceivingFlaskBlock.FACING) && state.getValue(ReceivingFlaskBlock.FACING) != dir) {
                level.setBlock(worldPosition, state.setValue(ReceivingFlaskBlock.FACING, dir), Block.UPDATE_ALL);
            }
        }
    }

    public void recomputeLiquidColor() {
        this.cachedLiquidColor = contents.computeBlendedColor(smiles ->
                ChemDatabase.getInstance().getCompound(smiles)
                        .map(CompoundInfo::colorRgb)
                        .orElse(0xDDEEFF)
        );
    }

    public void syncToClient() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    // ==================== ITubingTarget（牛角管真空支管抽真空） ====================

    @Override
    public boolean acceptsVacuumTubing() {
        return hasAdapter;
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
            if (!hasAdapter || !ITubingTarget.isWithinRange(worldPosition, vacuumPumpPos)) {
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
        if (linkedSourcePos != null) {
            box = box.minmax(new AABB(linkedSourcePos).inflate(0.5));
        }
        if (vacuumPumpPos != null) {
            box = box.minmax(new AABB(vacuumPumpPos).inflate(0.5));
        }
        return box;
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.put("Contents", contents.saveToTag());
        tag.putBoolean("HasAdapter", hasAdapter);
        tag.putInt("LiquidColor", cachedLiquidColor);
        tag.putDouble("VacuumPa", vacuumPressurePa);
        if (linkedSourcePos != null) tag.putLong("LinkedSourcePos", linkedSourcePos.asLong());
        if (vacuumPumpPos != null) tag.putLong("VacuumPumpPos", vacuumPumpPos.asLong());
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains("Contents")) {
            contents.loadFromTag(tag.getCompound("Contents"));
        } else {
            contents.clear();
        }
        hasAdapter = tag.getBoolean("HasAdapter");
        cachedLiquidColor = tag.contains("LiquidColor") ? tag.getInt("LiquidColor") : 0xDDEEFF;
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
