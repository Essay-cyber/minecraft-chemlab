package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.GloveboxBlock;
import com.yourmod.chemlab.block.GloveboxPartBlock;
import com.yourmod.chemlab.core.model.GasChemistryHelper;
import com.yourmod.chemlab.core.tubing.ITubingTarget;
import com.yourmod.chemlab.menu.GloveboxMenu;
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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;

/**
 * 5×2×4 无水无氧手套箱核心实体：
 * - 实时模拟箱内 H2O (ppm)、O2 (ppm) 与微正压箱压 (mbar)
 * - 接入高纯 Ar / N2 钢瓶并开启铜柱/分子筛净化循环后，可将 H2O / O2 稳定控制在 < 0.1 ppm
 * - 内部 3×2 操作腔内的全部反应烧瓶自动继承无水无氧保护环境
 */
public class GloveboxBlockEntity extends BlockEntity implements MenuProvider, ITubingTarget {
    public static final double AMBIENT_O2_PPM = 209_000.0;
    public static final double AMBIENT_H2O_PPM = 12_000.0;
    public static final double INERT_READY_THRESHOLD_PPM = 1.0;

    private double o2Ppm = AMBIENT_O2_PPM;
    private double h2oPpm = AMBIENT_H2O_PPM;
    private double boxPressureMbar = 0.0;
    private boolean purifierOn = false;
    private boolean lightOn = true;
    private boolean antechamberPurged = false;
    private int purgeCooldownSec = 0;

    @Nullable
    private BlockPos gasCylinderPos = null;
    private String workingGasSmiles = "";
    private boolean gasFlowing = false;
    private int tickCounter = 0;
    private boolean layoutVerified = false;

    public GloveboxBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.GLOVEBOX.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, GloveboxBlockEntity be) {
        if (level.isClientSide) return;
        // 自动无缝迁移旧存档里高台面版遗留的手套箱从属方块（消除 h=1 隐形 WORK_BENCH 空气墙与 h=0 STAND 阻挡）
        if (!be.layoutVerified) {
            be.layoutVerified = true;
            BlockState above = level.getBlockState(pos.above());
            if (above.getBlock() instanceof GloveboxPartBlock
                    && above.hasProperty(GloveboxPartBlock.ROLE)
                    && above.getValue(GloveboxPartBlock.ROLE) == GloveboxPartBlock.PartRole.WORK_BENCH
                    && state.hasProperty(GloveboxBlock.FACING)) {
                GloveboxBlock.applyMultiblockLayout(level, pos, state.getValue(GloveboxBlock.FACING));
                be.applyTopLighting();
            }
        }
        if (++be.tickCounter < 20) return;
        be.tickCounter = 0;

        be.validateTubingLinks();
        if (be.purgeCooldownSec > 0) be.purgeCooldownSec--;

        boolean dirty = false;
        boolean wasReady = be.isInertReady();
        boolean hasInertGas = be.hasActiveInertSupply();

        if (be.purifierOn && hasInertGas) {
            // 净化循环柱 + 微正压惰性气吹扫：指数级快速去除 H2O / O2 至 < 0.05 ppm
            GasCylinderBlockEntity cyl = be.getConnectedCylinder();
            if (cyl != null && cyl.consumeGas(0.005)) {
                double nextO2 = (be.o2Ppm > 10.0) ? be.o2Ppm * 0.42 : Math.max(0.04, be.o2Ppm * 0.55);
                double nextH2o = (be.h2oPpm > 10.0) ? be.h2oPpm * 0.42 : Math.max(0.04, be.h2oPpm * 0.55);
                if (Math.abs(nextO2 - be.o2Ppm) > 0.002 || Math.abs(nextH2o - be.h2oPpm) > 0.002) {
                    be.o2Ppm = nextO2;
                    be.h2oPpm = nextH2o;
                    dirty = true;
                }
                double targetP = 2.6;
                if (Math.abs(be.boxPressureMbar - targetP) > 0.05) {
                    be.boxPressureMbar += (targetP - be.boxPressureMbar) * 0.4;
                    dirty = true;
                }
            }
        } else {
            // 未开启净化或断气时：箱压归零，微量渗透使 H2O / O2 缓慢回升
            if (be.boxPressureMbar > 0.05) {
                be.boxPressureMbar = Math.max(0.0, be.boxPressureMbar - 0.6);
                dirty = true;
            }
            if (be.o2Ppm < AMBIENT_O2_PPM) {
                be.o2Ppm = Math.min(AMBIENT_O2_PPM, be.o2Ppm + Math.max(0.15, be.o2Ppm * 0.03));
                dirty = true;
            }
            if (be.h2oPpm < AMBIENT_H2O_PPM) {
                be.h2oPpm = Math.min(AMBIENT_H2O_PPM, be.h2oPpm + Math.max(0.12, be.h2oPpm * 0.03));
                dirty = true;
            }
        }

        if (dirty) {
            if (be.isInertReady() != wasReady) {
                be.notifyInnerFlasks();
            }
            be.syncToClient();
        }
    }

    /** 判断本实例是否为长 10×宽 2×高 4 大型双工位手套箱 */
    public boolean isLargeGlovebox() {
        return getBlockState().getBlock() instanceof GloveboxBlock gb && gb.isLargeGlovebox();
    }

    public int getMinU() {
        return getBlockState().getBlock() instanceof GloveboxBlock gb ? gb.getMinU() : -2;
    }

    public int getMaxU() {
        return getBlockState().getBlock() instanceof GloveboxBlock gb ? gb.getMaxU() : 2;
    }

    public int getChamberMaxU() {
        return getBlockState().getBlock() instanceof GloveboxBlock gb ? gb.getChamberMaxU() : 0;
    }

    /** 主动刷新手套箱主操作工作腔内全部烧瓶（标准 3×2 / 大型 8×2，含放于电热套上的烧瓶）的无水无氧保护状态 */
    public void notifyInnerFlasks() {
        if (level == null || level.isClientSide) return;
        BlockState state = getBlockState();
        if (!state.hasProperty(GloveboxBlock.FACING)) return;
        Direction facing = state.getValue(GloveboxBlock.FACING);
        Direction right = facing.getCounterClockWise();
        Direction back = facing.getOpposite();
        int minU = getMinU();
        int maxChamberU = getChamberMaxU();
        for (int u = minU; u <= maxChamberU; u++) {
            for (int d = 0; d <= 1; d++) {
                for (int h = 1; h <= 2; h++) {
                    BlockPos p = worldPosition.relative(right, u).relative(back, d).above(h);
                    if (!level.isLoaded(p)) continue;
                    if (level.getBlockEntity(p) instanceof ReactionFlaskBlockEntity flask) {
                        if (flask.refreshGloveboxEnvironment()) {
                            flask.syncToClient();
                        }
                    }
                }
            }
        }
    }

    /** 钢瓶回调告知当前仍有惰性气供给 */
    public void notifyGasSupplyTick(String smiles, boolean active) {
        this.workingGasSmiles = active && smiles != null ? smiles : "";
        this.gasFlowing = active && GasChemistryHelper.isInertGas(smiles);
    }

    /** PLC 按钮：开关净化循环系统 */
    public void togglePurifier() {
        this.purifierOn = !this.purifierOn;
        syncToClient();
    }

    /** PLC 按钮：一键大流量惰性气洗气置换 (Purge) */
    public boolean triggerFastPurge() {
        GasCylinderBlockEntity cyl = getConnectedCylinder();
        if (cyl == null || !cyl.isActivelySupplying() || !GasChemistryHelper.isInertGas(cyl.getGasSmiles())) {
            return false;
        }
        if (!cyl.consumeGas(1.5)) {
            return false;
        }
        this.o2Ppm = Math.min(this.o2Ppm, 4.5);
        this.h2oPpm = Math.min(this.h2oPpm, 3.8);
        this.boxPressureMbar = 3.2;
        this.purifierOn = true;
        this.purgeCooldownSec = 3;
        syncToClient();
        return true;
    }

    /** PLC 按钮：大过渡舱 3 次抽真空-充气置换循环 */
    public boolean cycleAntechamber() {
        if (!hasActiveInertSupply()) {
            this.antechamberPurged = false;
            syncToClient();
            return false;
        }
        GasCylinderBlockEntity cyl = getConnectedCylinder();
        if (cyl != null && cyl.consumeGas(0.4)) {
            this.antechamberPurged = !this.antechamberPurged;
            syncToClient();
            return true;
        }
        return false;
    }

    /** PLC 按钮：开关主操作腔防爆 LED 照明 */
    public void toggleLight() {
        this.lightOn = !this.lightOn;
        applyTopLighting();
        syncToClient();
    }

    /** PLC 按钮：模拟箱门意外开启（恢复大气环境，便于对比测试） */
    public void ventToAir() {
        this.o2Ppm = AMBIENT_O2_PPM;
        this.h2oPpm = AMBIENT_H2O_PPM;
        this.boxPressureMbar = 0.0;
        this.purifierOn = false;
        this.antechamberPurged = false;
        notifyInnerFlasks();
        syncToClient();
    }

    private void applyTopLighting() {
        if (level == null || level.isClientSide) return;
        BlockState state = getBlockState();
        if (!state.hasProperty(GloveboxBlock.FACING)) return;
        Direction facing = state.getValue(GloveboxBlock.FACING);
        Direction right = facing.getCounterClockWise();
        Direction back = facing.getOpposite();
        int minU = getMinU();
        int maxChamberU = getChamberMaxU();
        for (int u = minU; u <= maxChamberU; u++) {
            for (int d = 0; d <= 1; d++) {
                BlockPos topPos = worldPosition.relative(right, u).relative(back, d).above(3);
                BlockState ts = level.getBlockState(topPos);
                if (ts.getBlock() instanceof GloveboxPartBlock && ts.hasProperty(GloveboxPartBlock.LIT)) {
                    if (ts.getValue(GloveboxPartBlock.LIT) != lightOn) {
                        level.setBlock(topPos, ts.setValue(GloveboxPartBlock.LIT, lightOn), Block.UPDATE_ALL);
                    }
                }
            }
        }
    }

    @Nullable
    public GasCylinderBlockEntity getConnectedCylinder() {
        if (level == null || gasCylinderPos == null || !level.isLoaded(gasCylinderPos)) return null;
        return level.getBlockEntity(gasCylinderPos) instanceof GasCylinderBlockEntity cyl ? cyl : null;
    }

    public boolean hasActiveInertSupply() {
        GasCylinderBlockEntity cyl = getConnectedCylinder();
        if (cyl != null) {
            return cyl.isActivelySupplying() && GasChemistryHelper.isInertGas(cyl.getGasSmiles());
        }
        return gasFlowing && GasChemistryHelper.isInertGas(workingGasSmiles);
    }

    /** 判断箱内是否已达到无水无氧标准（H2O < 1.0 ppm 且 O2 < 1.0 ppm） */
    public boolean isInertReady() {
        return o2Ppm < INERT_READY_THRESHOLD_PPM && h2oPpm < INERT_READY_THRESHOLD_PPM;
    }

    public double getO2Ppm() { return o2Ppm; }
    public double getH2oPpm() { return h2oPpm; }
    public double getBoxPressureMbar() { return boxPressureMbar; }
    public boolean isPurifierOn() { return purifierOn; }
    public boolean isLightOn() { return lightOn; }
    public boolean isAntechamberPurged() { return antechamberPurged; }
    public String getWorkingGasSmiles() { return workingGasSmiles; }
    public boolean hasGasTubing() { return gasCylinderPos != null; }

    // ========= ITubingTarget（仅接受厚壁导气橡胶管） =========
    @Override public boolean acceptsVacuumTubing() { return false; }
    @Override public boolean acceptsCoolingWaterTubing() { return false; }
    @Override public boolean acceptsGasTubing() { return true; }
    @Nullable @Override public BlockPos getVacuumPumpPos() { return null; }
    @Override public void setVacuumPumpPos(@Nullable BlockPos pumpPos) {}
    @Nullable @Override public BlockPos getCoolingWaterPos() { return null; }
    @Override public void setCoolingWaterPos(@Nullable BlockPos waterPos) {}
    @Override public void onVacuumPumpUpdated(double pressurePa) {}

    @Nullable
    @Override
    public BlockPos getGasCylinderPos() {
        return gasCylinderPos;
    }

    @Override
    public void setGasCylinderPos(@Nullable BlockPos cylinderPos) {
        this.gasCylinderPos = cylinderPos != null ? cylinderPos.immutable() : null;
        if (this.gasCylinderPos == null) {
            this.workingGasSmiles = "";
            this.gasFlowing = false;
        }
        syncToClient();
    }

    @Override
    public void onGasSupplyUpdated(@Nullable String gasSmiles, boolean flowing) {
        this.workingGasSmiles = (flowing && gasSmiles != null) ? gasSmiles : "";
        this.gasFlowing = flowing && GasChemistryHelper.isInertGas(gasSmiles);
        syncToClient();
    }

    @Override
    public void validateTubingLinks() {
        if (level == null || level.isClientSide) return;
        if (gasCylinderPos != null) {
            if (!ITubingTarget.isWithinGasRange(worldPosition, gasCylinderPos)) {
                gasCylinderPos = null;
                workingGasSmiles = "";
                gasFlowing = false;
                syncToClient();
            } else if (!level.isLoaded(gasCylinderPos)) {
                return;
            } else if (!(level.getBlockEntity(gasCylinderPos) instanceof GasCylinderBlockEntity)) {
                gasCylinderPos = null;
                workingGasSmiles = "";
                gasFlowing = false;
                syncToClient();
            } else {
                GasCylinderBlockEntity cyl = (GasCylinderBlockEntity) level.getBlockEntity(gasCylinderPos);
                boolean activeInert = cyl != null && cyl.isActivelySupplying()
                        && GasChemistryHelper.isInertGas(cyl.getGasSmiles());
                String nextSmiles = (cyl != null && cyl.hasGas()) ? cyl.getGasSmiles() : "";
                if (activeInert != gasFlowing || !nextSmiles.equals(workingGasSmiles)) {
                    gasFlowing = activeInert;
                    workingGasSmiles = nextSmiles;
                    syncToClient();
                }
            }
        }
    }

    @Override
    public int disconnectAllTubing() {
        if (gasCylinderPos != null) {
            if (level != null && level.getBlockEntity(gasCylinderPos) instanceof GasCylinderBlockEntity cyl) {
                cyl.unlinkTarget(worldPosition);
            }
            gasCylinderPos = null;
            workingGasSmiles = "";
            gasFlowing = false;
            syncToClient();
            return 1;
        }
        return 0;
    }

    public void syncToClient() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @Override
    public AABB getRenderBoundingBox() {
        int r = isLargeGlovebox() ? 7 : 4;
        AABB box = new AABB(worldPosition.offset(-r, -1, -r), worldPosition.offset(r + 1, 5, r + 1));
        if (gasCylinderPos != null) {
            box = box.minmax(new AABB(gasCylinderPos).inflate(1.0));
        }
        return box;
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable(isLargeGlovebox() ? "screen.chemlab.large_glovebox" : "screen.chemlab.glovebox");
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player) {
        return new GloveboxMenu(containerId, playerInventory, worldPosition);
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putDouble("O2Ppm", o2Ppm);
        tag.putDouble("H2oPpm", h2oPpm);
        tag.putDouble("PressureMbar", boxPressureMbar);
        tag.putBoolean("PurifierOn", purifierOn);
        tag.putBoolean("LightOn", lightOn);
        tag.putBoolean("AntechamberPurged", antechamberPurged);
        if (gasCylinderPos != null) tag.putLong("GasCylinderPos", gasCylinderPos.asLong());
        tag.putString("WorkingGas", workingGasSmiles);
        tag.putBoolean("GasFlowing", gasFlowing);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        o2Ppm = tag.contains("O2Ppm") ? tag.getDouble("O2Ppm") : AMBIENT_O2_PPM;
        h2oPpm = tag.contains("H2oPpm") ? tag.getDouble("H2oPpm") : AMBIENT_H2O_PPM;
        boxPressureMbar = tag.getDouble("PressureMbar");
        purifierOn = tag.getBoolean("PurifierOn");
        lightOn = !tag.contains("LightOn") || tag.getBoolean("LightOn");
        antechamberPurged = tag.getBoolean("AntechamberPurged");
        gasCylinderPos = tag.contains("GasCylinderPos") ? BlockPos.of(tag.getLong("GasCylinderPos")) : null;
        workingGasSmiles = tag.getString("WorkingGas");
        gasFlowing = tag.getBoolean("GasFlowing");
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
