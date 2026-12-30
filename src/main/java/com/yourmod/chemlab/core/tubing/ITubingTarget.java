package com.yourmod.chemlab.core.tubing;

import com.yourmod.chemlab.block.LabSinkBlock;
import com.yourmod.chemlab.block.entity.OilVacuumPumpBlockEntity;
import com.yourmod.chemlab.block.entity.VacuumPumpBlockEntity;
import com.yourmod.chemlab.block.entity.VacuumTrapBlockEntity;
import com.yourmod.chemlab.core.model.Mixture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

import javax.annotation.Nullable;

/**
 * 实验室胶皮管（真空管路 / 冷凝水管路）通用接口：
 * 圆底烧瓶、三颈烧瓶、布氏漏斗抽滤装置、旋转蒸发仪均实现该接口。
 */
public interface ITubingTarget {
    int MAX_TUBING_RANGE = 8;
    int MAX_TUBING_DIST_SQ = MAX_TUBING_RANGE * MAX_TUBING_RANGE;
    int MAX_GAS_TUBING_RANGE = 12;
    int MAX_GAS_TUBING_DIST_SQ = MAX_GAS_TUBING_RANGE * MAX_GAS_TUBING_RANGE;

    boolean acceptsVacuumTubing();

    boolean acceptsCoolingWaterTubing();

    /** 是否支持连接厚壁导气橡胶管（来自高压气体钢瓶） */
    default boolean acceptsGasTubing() { return false; }

    /** 最大可同时连接的高压气体钢瓶路数（手套箱/Schlenk 为 1，圆底烧瓶 2，三颈烧瓶 3，316L 高压反应釜 4） */
    default int getMaxGasCylinders() { return 1; }

    /** 返回当前所有已相连的高压气体钢瓶位置列表 */
    default java.util.List<BlockPos> getGasCylinderPositions() {
        BlockPos single = getGasCylinderPos();
        return single != null ? java.util.List.of(single) : java.util.List.of();
    }

    /** 新增一路高压气体钢瓶连接（单路设备会覆盖旧连接；多路设备未满则追加） */
    default boolean addGasCylinderPos(BlockPos cylinderPos) {
        if (cylinderPos == null) return false;
        setGasCylinderPos(cylinderPos);
        return true;
    }

    /** 仅移除指定的高压气体钢瓶连接（不影响同一容器上其他相连钢瓶） */
    default boolean removeGasCylinderPos(@Nullable BlockPos cylinderPos) {
        if (cylinderPos == null) return false;
        if (cylinderPos.equals(getGasCylinderPos())) {
            setGasCylinderPos(null);
            return true;
        }
        return false;
    }

    @Nullable
    default BlockPos getGasCylinderPos() { return null; }

    default void setGasCylinderPos(@Nullable BlockPos cylinderPos) {}

    /** 当相连高压气体钢瓶开/关阀或更换气体时回调 */
    default void onGasSupplyUpdated(@Nullable String gasSmiles, boolean flowing) {}

    @Nullable
    BlockPos getVacuumPumpPos();

    void setVacuumPumpPos(@Nullable BlockPos pumpPos);

    @Nullable
    BlockPos getCoolingWaterPos();

    void setCoolingWaterPos(@Nullable BlockPos waterPos);

    /** 当相连真空泵开关或切换档位时回调刷新负压 */
    void onVacuumPumpUpdated(double pressurePa);

    /** 当相连循环水真空泵开关机时回调刷新循环冷却水通流状态 */
    default void onCoolingWaterUpdated(boolean flowing) {}

    /** 校验并刷新真空与冷凝水管路有效性（断开、被拆或超距时自动恢复） */
    void validateTubingLinks();

    /** 断开该仪器上所有胶皮管，返回已断开的根数（用于退还物品） */
    int disconnectAllTubing();

    /** 判断该位置是否可作为冷凝水管路的连接源（实验水槽、原版水源/炼药锅、或循环水式多用真空泵） */
    static boolean isCoolingWaterSource(Level level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof VacuumPumpBlockEntity) return true;
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof LabSinkBlock) return true;
        if (state.is(Blocks.WATER) || state.is(Blocks.WATER_CAULDRON)) return true;
        return state.getFluidState().is(Fluids.WATER) || state.getFluidState().is(Fluids.FLOWING_WATER);
    }

    /** 判断该冷凝水源当前是否实际处于通流状态（循环水真空泵需开机运行才供循环水） */
    static boolean isCoolingWaterFlowing(Level level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof VacuumPumpBlockEntity pump) {
            return pump.isPowerOn();
        }
        return isCoolingWaterSource(level, pos);
    }

    static boolean isVacuumSource(Level level, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        return be instanceof VacuumPumpBlockEntity
                || be instanceof OilVacuumPumpBlockEntity
                || be instanceof VacuumTrapBlockEntity;
    }

    static double getVacuumSourcePressurePa(Level level, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof VacuumPumpBlockEntity pump) return pump.getTargetPressurePa();
        if (be instanceof OilVacuumPumpBlockEntity oilPump) return oilPump.getTargetPressurePa();
        if (be instanceof VacuumTrapBlockEntity trap) return trap.getEffectiveOutputPressurePa();
        return Mixture.ATM_PRESSURE_PA;
    }

    static boolean isVacuumSourceRunning(Level level, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof VacuumPumpBlockEntity pump) return pump.isPowerOn();
        if (be instanceof OilVacuumPumpBlockEntity oilPump) return oilPump.isPowerOn();
        if (be instanceof VacuumTrapBlockEntity trap) return trap.isRunning();
        return false;
    }

    static void linkToVacuumSource(Level level, BlockPos sourcePos, BlockPos targetPos) {
        if (level == null || sourcePos == null || targetPos == null) return;
        BlockEntity be = level.getBlockEntity(sourcePos);
        if (be instanceof VacuumPumpBlockEntity pump) pump.linkTarget(targetPos);
        else if (be instanceof OilVacuumPumpBlockEntity oilPump) oilPump.linkTarget(targetPos);
        else if (be instanceof VacuumTrapBlockEntity trap) trap.linkDownstream(targetPos);
    }

    static void unlinkFromVacuumSource(Level level, BlockPos sourcePos, BlockPos targetPos) {
        if (level == null || sourcePos == null || targetPos == null) return;
        BlockEntity be = level.getBlockEntity(sourcePos);
        if (be instanceof VacuumPumpBlockEntity pump) pump.unlinkTarget(targetPos);
        else if (be instanceof OilVacuumPumpBlockEntity oilPump) oilPump.unlinkTarget(targetPos);
        else if (be instanceof VacuumTrapBlockEntity trap) trap.unlinkDownstream(targetPos);
    }

    static boolean isWithinRange(BlockPos a, BlockPos b) {
        return a != null && b != null && a.distSqr(b) <= MAX_TUBING_DIST_SQ;
    }

    static boolean isWithinGasRange(BlockPos a, BlockPos b) {
        return a != null && b != null && a.distSqr(b) <= MAX_GAS_TUBING_DIST_SQ;
    }
}
