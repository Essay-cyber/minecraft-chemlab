package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.block.LabVesselBlock;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 通用有机实验室玻璃容器 BlockEntity（茄形瓶 / 锥形瓶 / 烧杯 / 容量瓶）：
 * 复用 ReactionFlaskBlockEntity 的完整事件驱动化学反应引擎、热源控温、磁力搅拌、
 * 实时 2D 分子 UI 与试剂瓶交互，同时保留各器皿独有的实验特性（振荡、定容、刮料等）。
 */
public class LabVesselBlockEntity extends ReactionFlaskBlockEntity {
    private boolean volumetricMadeUp = false;
    private double volumetricVolumeL = 0.25; // 默认 250 mL 容量瓶

    public LabVesselBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.LAB_VESSEL.get(), pos, state);
    }

    public LabVesselBlock.VesselKind getVesselKind() {
        if (getBlockState().getBlock() instanceof LabVesselBlock b) {
            return b.getKind();
        }
        return LabVesselBlock.VesselKind.BEAKER;
    }

    /** 锥形瓶摇晃振荡或玻璃棒搅拌：立即刷新反应查询并短暂提速混匀 */
    public void manualAgitate() {
        this.queryDirty = true;
        recomputeClientColor();
        syncToClient();
    }

    /** 容量瓶定容至刻度线：自动补齐去离子水至标准体积并计算溶质摩尔浓度 */
    public String makeUpToVolumetricMark() {
        if (mixture.isEmpty()) {
            return "容量瓶内尚无溶质，请先加入待配制试剂";
        }
        double soluteMoles = 0.0;
        for (var e : mixture.getMolesView().entrySet()) {
            if (!"O".equals(e.getKey())) {
                soluteMoles += e.getValue();
            }
        }
        double waterTarget = Math.max(0.5, volumetricVolumeL * 10.0);
        double curWater = mixture.getMoles("O");
        if (curWater < waterTarget) {
            mixture.addSpecies("O", waterTarget - curWater, Mixture.ROOM_TEMP_K);
        }
        this.volumetricMadeUp = true;
        markChemistryDirty();
        double molarity = soluteMoles / volumetricVolumeL;
        return String.format("已定容至 %.0f mL 刻度线：溶质总浓度 %.3f mol/L", volumetricVolumeL * 1000.0, molarity);
    }

    public boolean isVolumetricMadeUp() {
        return volumetricMadeUp;
    }

    @Override
    public Component getDisplayName() {
        return Component.literal(getVesselKind().getNameZh() + " · 实时分析与调试台");
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        tag.putBoolean("VolMadeUp", volumetricMadeUp);
        tag.putDouble("VolL", volumetricVolumeL);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        volumetricMadeUp = tag.getBoolean("VolMadeUp");
        if (tag.contains("VolL")) volumetricVolumeL = Math.max(0.05, tag.getDouble("VolL"));
    }
}
