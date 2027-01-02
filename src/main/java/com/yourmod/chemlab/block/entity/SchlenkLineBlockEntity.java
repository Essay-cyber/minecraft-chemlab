package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;

/**
 * Schlenk 双排管 BlockEntity（无水无氧反应核心装置）：
 * - 上排接真空泵/油泵/冷阱（胶皮管），下排接高纯氩气/氮气钢瓶（厚壁导气管）
 * - 执行“抽真空-充惰气 ×3 次循环置换”后，可为周围 3 格内任意反应烧瓶自动提供 100% 无水无氧惰性保护！
 * - 支持在真空线 / 惰气线模式间一键切换，尾气油鼓泡器可视化冒泡。
 */
public class SchlenkLineBlockEntity extends BlockEntity implements ITubingTarget {
    @Nullable private BlockPos vacuumPumpPos = null;
    @Nullable private BlockPos gasCylinderPos = null;
    private double vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
    private String inertGasSmiles = "";
    private boolean gasFlowing = false;
    private boolean inertMode = true; // true=惰气保护模式, false=抽真空模式
    private int purgeCycles = 0; // 0..3，达到 3 次抽充即无水无氧就绪

    public SchlenkLineBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.SCHLENK_LINE.get(), pos, state);
    }

    public boolean isInertMode() { return inertMode; }
    public int getPurgeCycles() { return purgeCycles; }
    public String getInertGasSmiles() { return inertGasSmiles; }
    public boolean isGasFlowing() { return gasFlowing && GasChemistryHelper.isInertGas(inertGasSmiles); }
    public boolean isVacuumReady() { return vacuumPressurePa < Mixture.ATM_PRESSURE_PA * 0.5; }
    public boolean isAnhydrousReady() { return purgeCycles >= 3 && isGasFlowing(); }

    public static void serverTick(Level level, BlockPos pos, BlockState state, SchlenkLineBlockEntity be) {
        if (level.isClientSide) return;
        if ((level.getGameTime() + pos.asLong()) % 40 != 0) return;
        be.validateTubingLinks();
        if (be.isAnhydrousReady() && be.inertMode) {
            // 为周围 3 格内的反应烧瓶持续提供 Schlenk 无水无氧惰气保护
            BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
            int bx = pos.getX(), by = pos.getY(), bz = pos.getZ();
            for (int dx = -3; dx <= 3; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -3; dz <= 3; dz++) {
                        mpos.set(bx + dx, by + dy, bz + dz);
                        if (!level.isLoaded(mpos)) continue;
                        if (level.getBlockEntity(mpos) instanceof ReactionFlaskBlockEntity flask) {
                            flask.notifyInertGasBlanket(be.inertGasSmiles);
                        }
                    }
                }
            }
        }
    }

    /** 执行一次抽真空-充惰气置换循环 */
    public String performPurgeCycle() {
        validateTubingLinks();
        if (!isVacuumReady()) {
            return "请先用普通胶皮管将 Schlenk 双排管连接到已开机的真空泵/油泵/冷阱！";
        }
        if (!isGasFlowing()) {
            return "请先用厚壁导气管连接并打开高纯氩气 (Ar) 或氮气 (N2) 钢瓶阀门！";
        }
        if (purgeCycles < 3) {
            purgeCycles++;
        }
        inertMode = true;
        sync();
        if (purgeCycles >= 3) {
            return String.format("抽-充置换完成 (3/3)！已切换至 %s 惰性气氛，周围 3 格烧瓶进入无水无氧保护！",
                    "[Ar]".equals(inertGasSmiles) ? "Ar" : "N2");
        }
        return String.format("已完成第 %d/3 次“抽真空 -> 充惰气”置换，请继续操作至 3/3", purgeCycles);
    }

    public void toggleMode() {
        inertMode = !inertMode;
        sync();
    }

    @Override public boolean acceptsVacuumTubing() { return true; }
    @Override public boolean acceptsCoolingWaterTubing() { return false; }
    @Override public boolean acceptsGasTubing() { return true; }

    @Nullable @Override public BlockPos getVacuumPumpPos() { return vacuumPumpPos; }

    @Override
    public void setVacuumPumpPos(@Nullable BlockPos pumpPos) {
        this.vacuumPumpPos = pumpPos != null ? pumpPos.immutable() : null;
        if (this.vacuumPumpPos == null) this.vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
        else if (level != null) this.vacuumPressurePa = ITubingTarget.getVacuumSourcePressurePa(level, this.vacuumPumpPos);
        sync();
    }

    @Nullable @Override public BlockPos getGasCylinderPos() { return gasCylinderPos; }

    @Override
    public void setGasCylinderPos(@Nullable BlockPos cylinderPos) {
        this.gasCylinderPos = cylinderPos != null ? cylinderPos.immutable() : null;
        if (this.gasCylinderPos == null) {
            this.inertGasSmiles = "";
            this.gasFlowing = false;
            this.purgeCycles = 0;
        }
        sync();
    }

    @Override
    public void onGasSupplyUpdated(@Nullable String gasSmiles, boolean flowing) {
        this.inertGasSmiles = gasSmiles != null ? gasSmiles : "";
        this.gasFlowing = flowing && GasChemistryHelper.isInertGas(this.inertGasSmiles);
        if (!this.gasFlowing) this.purgeCycles = Math.min(this.purgeCycles, 2);
        sync();
    }

    @Nullable @Override public BlockPos getCoolingWaterPos() { return null; }
    @Override public void setCoolingWaterPos(@Nullable BlockPos waterPos) {}

    @Override
    public void onVacuumPumpUpdated(double pressurePa) {
        this.vacuumPressurePa = pressurePa;
        sync();
    }

    @Override
    public void validateTubingLinks() {
        if (level == null || level.isClientSide) return;
        boolean changed = false;
        if (vacuumPumpPos != null) {
            if (!ITubingTarget.isWithinRange(worldPosition, vacuumPumpPos)) {
                vacuumPumpPos = null;
                vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
                changed = true;
            } else if (level.isLoaded(vacuumPumpPos)) {
                if (!ITubingTarget.isVacuumSource(level, vacuumPumpPos)) {
                    vacuumPumpPos = null;
                    vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
                    changed = true;
                } else {
                    double p = ITubingTarget.getVacuumSourcePressurePa(level, vacuumPumpPos);
                    if (Math.abs(p - vacuumPressurePa) > 1.0) { vacuumPressurePa = p; changed = true; }
                }
            }
        }
        if (gasCylinderPos != null) {
            if (!ITubingTarget.isWithinGasRange(worldPosition, gasCylinderPos)) {
                gasCylinderPos = null;
                inertGasSmiles = "";
                gasFlowing = false;
                purgeCycles = 0;
                changed = true;
            } else if (level.isLoaded(gasCylinderPos)) {
                if (!(level.getBlockEntity(gasCylinderPos) instanceof GasCylinderBlockEntity cyl)) {
                    gasCylinderPos = null;
                    inertGasSmiles = "";
                    gasFlowing = false;
                    purgeCycles = 0;
                    changed = true;
                } else {
                    boolean f = cyl.isValveOpen() && cyl.hasGas() && GasChemistryHelper.isInertGas(cyl.getGasSmiles());
                    if (f != gasFlowing || !cyl.getGasSmiles().equals(inertGasSmiles)) {
                        inertGasSmiles = cyl.getGasSmiles();
                        gasFlowing = f;
                        changed = true;
                    }
                }
            }
        }
        if (changed) sync();
    }

    @Override
    public int disconnectAllTubing() {
        int count = 0;
        if (vacuumPumpPos != null) {
            ITubingTarget.unlinkFromVacuumSource(level, vacuumPumpPos, worldPosition);
            vacuumPumpPos = null;
            vacuumPressurePa = Mixture.ATM_PRESSURE_PA;
            count++;
        }
        if (count > 0) sync();
        return count;
    }

    /** 单独断开厚壁导气橡胶管（返回断开根数，供挖掘掉落退还厚壁导气管） */
    public int disconnectGasTubing() {
        if (gasCylinderPos != null) {
            if (level != null && level.getBlockEntity(gasCylinderPos) instanceof GasCylinderBlockEntity cyl) {
                cyl.unlinkTarget(worldPosition);
            }
            gasCylinderPos = null;
            inertGasSmiles = "";
            gasFlowing = false;
            purgeCycles = 0;
            sync();
            return 1;
        }
        return 0;
    }

    @Override
    public AABB getRenderBoundingBox() {
        AABB box = new AABB(worldPosition.offset(-1, -1, -1), worldPosition.offset(2, 2, 2));
        if (vacuumPumpPos != null) box = box.minmax(new AABB(vacuumPumpPos).inflate(0.5));
        if (gasCylinderPos != null) box = box.minmax(new AABB(gasCylinderPos).inflate(1.0));
        return box;
    }

    private void sync() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putDouble("VacPa", vacuumPressurePa);
        tag.putString("Gas", inertGasSmiles);
        tag.putBoolean("GasFlow", gasFlowing);
        tag.putBoolean("InertMode", inertMode);
        tag.putInt("Purge", purgeCycles);
        if (vacuumPumpPos != null) tag.putLong("VacPos", vacuumPumpPos.asLong());
        if (gasCylinderPos != null) tag.putLong("GasPos", gasCylinderPos.asLong());
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        vacuumPressurePa = tag.contains("VacPa") ? tag.getDouble("VacPa") : Mixture.ATM_PRESSURE_PA;
        inertGasSmiles = tag.getString("Gas");
        gasFlowing = tag.getBoolean("GasFlow");
        inertMode = !tag.contains("InertMode") || tag.getBoolean("InertMode");
        purgeCycles = tag.getInt("Purge");
        vacuumPumpPos = tag.contains("VacPos") ? BlockPos.of(tag.getLong("VacPos")) : null;
        gasCylinderPos = tag.contains("GasPos") ? BlockPos.of(tag.getLong("GasPos")) : null;
    }

    @Override public CompoundTag getUpdateTag() { return saveWithoutMetadata(); }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
